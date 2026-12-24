// ============================================================================
// MediaStream.cpp — Implementation of the video stream
// ============================================================================
#include "MediaStream.h"
#include "MediaSource.h"
#include <mfapi.h>
#include <mferror.h>
#include <algorithm>
#include <array>
#include <cmath>
#include <cstdint>
#include <utility>

#pragma comment(lib, "mfplat.lib")
#pragma comment(lib, "mf.lib")

VirtualCamMediaStream::VirtualCamMediaStream()
    : _active(false),
      _lastFrameIndex(0),
      _lastWidth(1920),
      _lastHeight(1080),
      _outputWidth(1920),
      _outputHeight(1080),
      _outputFps(30) {}
VirtualCamMediaStream::~VirtualCamMediaStream() {}

HRESULT VirtualCamMediaStream::RuntimeClassInitialize(VirtualCamMediaSource* pSource)
{
    _source = pSource;

    HRESULT hr = MFCreateEventQueue(&_eventQueue);
    if (FAILED(hr)) return hr;

    struct Mode { UINT32 width; UINT32 height; UINT32 fps; };
    std::vector<Mode> modes;
    modes.push_back({1920, 1080, 30});
    constexpr std::array<std::pair<UINT32, UINT32>, 6> sizes = {{
        {1280, 720}, {1920, 1080}, {3840, 2160},
        {720, 1280}, {1080, 1920}, {2160, 3840},
    }};
    constexpr std::array<UINT32, 4> frameRates = {24, 30, 60, 120};
    for (const auto& size : sizes) {
        for (UINT32 fps : frameRates) {
            if (size.first == 1920 && size.second == 1080 && fps == 30) continue;
            modes.push_back({size.first, size.second, fps});
        }
    }

    std::vector<Microsoft::WRL::ComPtr<IMFMediaType>> mediaTypes;
    std::vector<IMFMediaType*> rawTypes;
    for (const Mode& mode : modes) {
        Microsoft::WRL::ComPtr<IMFMediaType> mediaType;
        hr = CreateMediaType(mode.width, mode.height, mode.fps, &mediaType);
        if (FAILED(hr)) return hr;
        rawTypes.push_back(mediaType.Get());
        mediaTypes.push_back(std::move(mediaType));
    }
    hr = MFCreateStreamDescriptor(
        0, static_cast<DWORD>(rawTypes.size()), rawTypes.data(), &_streamDescriptor);
    if (FAILED(hr)) return hr;

    // Must be set to prevent MF_E_ATTRIBUTENOTFOUND
    hr = SetCurrentMediaTypeOnHandler();
    if (FAILED(hr)) return hr;

    // Initialize the shared memory frame reader
    _frameServer = std::make_unique<FrameServer>();
    _frameServer->Initialize(); // Non-fatal if the companion script isn't running yet

    // A valid limited-range black NV12 frame while waiting for the phone.
    _lastFrame.assign(1920 * 1080 * 3 / 2, 128);
    std::fill(_lastFrame.begin(), _lastFrame.begin() + 1920 * 1080, 16);

    return S_OK;
}

HRESULT VirtualCamMediaStream::CreateMediaType(
    UINT32 width, UINT32 height, UINT32 fps, IMFMediaType** ppMediaType)
{
    if (!ppMediaType) return E_POINTER;
    const UINT32 sampleSize = width * height * 3 / 2;

    Microsoft::WRL::ComPtr<IMFMediaType> mediaType;
    HRESULT hr = MFCreateMediaType(&mediaType);
    if (FAILED(hr)) return hr;

    hr = mediaType->SetGUID(MF_MT_MAJOR_TYPE, MFMediaType_Video);
    if (FAILED(hr)) return hr;
    hr = mediaType->SetGUID(MF_MT_SUBTYPE, MFVideoFormat_NV12);
    if (FAILED(hr)) return hr;
    hr = MFSetAttributeSize(mediaType.Get(), MF_MT_FRAME_SIZE, width, height);
    if (FAILED(hr)) return hr;
    hr = MFSetAttributeRatio(mediaType.Get(), MF_MT_FRAME_RATE, fps, 1);
    if (FAILED(hr)) return hr;
    hr = MFSetAttributeRatio(mediaType.Get(), MF_MT_PIXEL_ASPECT_RATIO, 1, 1);
    if (FAILED(hr)) return hr;
    
    hr = mediaType->SetUINT32(MF_MT_INTERLACE_MODE, MFVideoInterlace_Progressive);
    if (FAILED(hr)) return hr;
    hr = mediaType->SetUINT32(MF_MT_ALL_SAMPLES_INDEPENDENT, TRUE);
    if (FAILED(hr)) return hr;
    hr = mediaType->SetUINT32(MF_MT_FIXED_SIZE_SAMPLES, TRUE);
    if (FAILED(hr)) return hr;
    hr = mediaType->SetUINT32(MF_MT_SAMPLE_SIZE, sampleSize);
    if (FAILED(hr)) return hr;
    hr = mediaType->SetUINT32(MF_MT_DEFAULT_STRIDE, width);
    if (FAILED(hr)) return hr;
    hr = mediaType->SetUINT32(MF_MT_VIDEO_NOMINAL_RANGE, MFNominalRange_Normal);
    if (FAILED(hr)) return hr;
    hr = mediaType->SetUINT32(MF_MT_VIDEO_PRIMARIES, MFVideoPrimaries_BT709);
    if (FAILED(hr)) return hr;
    hr = mediaType->SetUINT32(MF_MT_YUV_MATRIX, MFVideoTransferMatrix_BT709);
    if (FAILED(hr)) return hr;
    hr = mediaType->SetUINT32(MF_MT_TRANSFER_FUNCTION, MFVideoTransFunc_709);
    if (FAILED(hr)) return hr;

    *ppMediaType = mediaType.Detach();
    return S_OK;
}

void VirtualCamMediaStream::UpdateCurrentFormat()
{
    Microsoft::WRL::ComPtr<IMFMediaTypeHandler> handler;
    Microsoft::WRL::ComPtr<IMFMediaType> type;
    if (FAILED(_streamDescriptor->GetMediaTypeHandler(&handler)) ||
        FAILED(handler->GetCurrentMediaType(&type))) return;
    UINT32 width = 0;
    UINT32 height = 0;
    UINT32 numerator = 0;
    UINT32 denominator = 0;
    if (SUCCEEDED(MFGetAttributeSize(type.Get(), MF_MT_FRAME_SIZE, &width, &height)) &&
        width > 0 && height > 0) {
        _outputWidth = width;
        _outputHeight = height;
    }
    if (SUCCEEDED(MFGetAttributeRatio(
            type.Get(), MF_MT_FRAME_RATE, &numerator, &denominator)) &&
        denominator > 0 && numerator > 0) {
        _outputFps = std::max<UINT32>(1, numerator / denominator);
    }
}

void VirtualCamMediaStream::ScaleNv12(
    const BYTE* source, UINT32 sourceWidth, UINT32 sourceHeight,
    BYTE* destination, UINT32 destinationWidth, UINT32 destinationHeight)
{
    const size_t destinationPixels =
        static_cast<size_t>(destinationWidth) * destinationHeight;
    std::fill(destination, destination + destinationPixels, 16);
    std::fill(destination + destinationPixels,
              destination + destinationPixels * 3 / 2, 128);
    if (!source || sourceWidth == 0 || sourceHeight == 0) return;

    const double scale = std::min(
        static_cast<double>(destinationWidth) / sourceWidth,
        static_cast<double>(destinationHeight) / sourceHeight);
    UINT32 scaledWidth = static_cast<UINT32>(sourceWidth * scale) & ~1u;
    UINT32 scaledHeight = static_cast<UINT32>(sourceHeight * scale) & ~1u;
    scaledWidth = std::max<UINT32>(2, std::min(scaledWidth, destinationWidth));
    scaledHeight = std::max<UINT32>(2, std::min(scaledHeight, destinationHeight));
    const UINT32 offsetX = ((destinationWidth - scaledWidth) / 2) & ~1u;
    const UINT32 offsetY = ((destinationHeight - scaledHeight) / 2) & ~1u;

    for (UINT32 y = 0; y < scaledHeight; ++y) {
        const UINT32 sourceY = std::min(
            sourceHeight - 1,
            static_cast<UINT32>(static_cast<uint64_t>(y) * sourceHeight / scaledHeight));
        BYTE* destinationRow =
            destination + static_cast<size_t>(offsetY + y) * destinationWidth + offsetX;
        const BYTE* sourceRow = source + static_cast<size_t>(sourceY) * sourceWidth;
        for (UINT32 x = 0; x < scaledWidth; ++x) {
            const UINT32 sourceX = std::min(
                sourceWidth - 1,
                static_cast<UINT32>(static_cast<uint64_t>(x) * sourceWidth / scaledWidth));
            destinationRow[x] = sourceRow[sourceX];
        }
    }

    const BYTE* sourceUv = source + static_cast<size_t>(sourceWidth) * sourceHeight;
    BYTE* destinationUv = destination + destinationPixels;
    for (UINT32 y = 0; y < scaledHeight / 2; ++y) {
        const UINT32 sourceY = std::min(
            sourceHeight / 2 - 1,
            static_cast<UINT32>(static_cast<uint64_t>(y) * sourceHeight / scaledHeight));
        BYTE* destinationRow = destinationUv +
            static_cast<size_t>(offsetY / 2 + y) * destinationWidth + offsetX;
        const BYTE* sourceRow = sourceUv + static_cast<size_t>(sourceY) * sourceWidth;
        for (UINT32 x = 0; x < scaledWidth; x += 2) {
            const UINT32 sourceX = std::min(
                sourceWidth - 2,
                (static_cast<UINT32>(static_cast<uint64_t>(x) * sourceWidth /
                                     scaledWidth)) & ~1u);
            destinationRow[x] = sourceRow[sourceX];
            destinationRow[x + 1] = sourceRow[sourceX + 1];
        }
    }
}

HRESULT VirtualCamMediaStream::SetCurrentMediaTypeOnHandler()
{
    Microsoft::WRL::ComPtr<IMFMediaTypeHandler> handler;
    HRESULT hr = _streamDescriptor->GetMediaTypeHandler(&handler);
    if (FAILED(hr)) return hr;

    Microsoft::WRL::ComPtr<IMFMediaType> mediaType;
    hr = handler->GetMediaTypeByIndex(0, &mediaType);
    if (FAILED(hr)) return hr;

    return handler->SetCurrentMediaType(mediaType.Get());
}

void VirtualCamMediaStream::SetActive(bool active)
{
    _active = active;
}

HRESULT VirtualCamMediaStream::FireStreamStarted(const PROPVARIANT* pvarStartPosition)
{
    // Important: MEStreamStarted must be fired AFTER the source fires MENewStream
    return _eventQueue->QueueEventParamVar(MEStreamStarted, GUID_NULL, S_OK, pvarStartPosition);
}

STDMETHODIMP VirtualCamMediaStream::GetMediaSource(IMFMediaSource** ppMediaSource)
{
    return _source.CopyTo(ppMediaSource);
}

STDMETHODIMP VirtualCamMediaStream::GetStreamDescriptor(IMFStreamDescriptor** ppStreamDescriptor)
{
    if (!ppStreamDescriptor) return E_POINTER;
    *ppStreamDescriptor = _streamDescriptor.Get();
    if (_streamDescriptor) _streamDescriptor->AddRef();
    return S_OK;
}

STDMETHODIMP VirtualCamMediaStream::RequestSample(IUnknown* pToken)
{
    if (!_active)
        return MF_E_MEDIA_SOURCE_WRONGSTATE;

    BYTE*  srcData   = nullptr;
    DWORD  srcLength = 0;
    UINT64 frameIdx  = 0;

    HRESULT hr = _frameServer->GetLatestFrame(&srcData, &srcLength, &frameIdx);

    if (SUCCEEDED(hr) && srcData && srcLength > 0)
    {
        // Cache the newly retrieved frame
        _lastFrame.assign(srcData, srcData + srcLength);
        _lastFrameIndex = frameIdx;
        _lastWidth = _frameServer->GetWidth();
        _lastHeight = _frameServer->GetHeight();
    }

    if (_lastFrame.empty()) return E_UNEXPECTED;
    UpdateCurrentFormat();
    const DWORD frameLen = _outputWidth * _outputHeight * 3 / 2;

    Microsoft::WRL::ComPtr<IMFSample> sample;
    hr = MFCreateSample(&sample);
    if (FAILED(hr)) return hr;

    Microsoft::WRL::ComPtr<IMFMediaBuffer> buffer;
    hr = MFCreateMemoryBuffer(frameLen, &buffer);
    if (FAILED(hr)) return hr;

    BYTE* dst = nullptr;
    hr = buffer->Lock(&dst, nullptr, nullptr);
    if (FAILED(hr)) return hr;
    
    if (_lastWidth == _outputWidth && _lastHeight == _outputHeight &&
        _lastFrame.size() == frameLen) {
        memcpy(dst, _lastFrame.data(), frameLen);
    } else {
        ScaleNv12(_lastFrame.data(), _lastWidth, _lastHeight, dst,
                  _outputWidth, _outputHeight);
    }
    
    buffer->Unlock();
    buffer->SetCurrentLength(frameLen);

    sample->AddBuffer(buffer.Get());
    sample->SetSampleTime(MFGetSystemTime());
    sample->SetSampleDuration(10000000LL / std::max<UINT32>(1, _outputFps));

    if (pToken)
        sample->SetUnknown(MFSampleExtension_Token, pToken);

    _eventQueue->QueueEventParamUnk(MEMediaSample, GUID_NULL, S_OK, sample.Get());
    return S_OK;
}

void VirtualCamMediaStream::QueueBlankSample(IUnknown* pToken)
{
    Microsoft::WRL::ComPtr<IMFSample> sample;
    if (SUCCEEDED(MFCreateSample(&sample)))
    {
        if (pToken)
            sample->SetUnknown(MFSampleExtension_Token, pToken);
        _eventQueue->QueueEventParamUnk(MEMediaSample, GUID_NULL, S_OK, sample.Get());
    }
}

void VirtualCamMediaStream::Shutdown()
{
    _eventQueue->Shutdown();
}

STDMETHODIMP VirtualCamMediaStream::GetEvent(DWORD dwFlags, IMFMediaEvent** ppEvent)
{
    return _eventQueue->GetEvent(dwFlags, ppEvent);
}

STDMETHODIMP VirtualCamMediaStream::BeginGetEvent(IMFAsyncCallback* pCallback, IUnknown* punkState)
{
    return _eventQueue->BeginGetEvent(pCallback, punkState);
}

STDMETHODIMP VirtualCamMediaStream::EndGetEvent(IMFAsyncResult* pResult, IMFMediaEvent** ppEvent)
{
    return _eventQueue->EndGetEvent(pResult, ppEvent);
}

STDMETHODIMP VirtualCamMediaStream::QueueEvent(MediaEventType met, REFGUID guidExtendedType, HRESULT hrStatus, const PROPVARIANT* pvValue)
{
    return _eventQueue->QueueEventParamVar(met, guidExtendedType, hrStatus, pvValue);
}
