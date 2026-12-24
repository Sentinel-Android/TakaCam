// ============================================================================
// FrameServer.cpp — Implementation of the shared memory reader
// ============================================================================
#include "FrameServer.h"
#include <cstddef>

static const UINT32 SHARED_MAGIC = 0x50434D32;
static const UINT32 SHARED_VERSION = 2;
static const DWORD MAX_FRAME_SIZE = 3840 * 2160 * 3 / 2;
static const DWORD TOTAL_MEM_SIZE =
    static_cast<DWORD>(offsetof(SharedMemHeader, data)) + MAX_FRAME_SIZE;

FrameServer::FrameServer()
    : _hMapFile(nullptr)
    , _hMutex(nullptr)
    , _header(nullptr)
    , _lastIndex(0)
{
}

FrameServer::~FrameServer()
{
    if (_header)
        UnmapViewOfFile(_header);
    if (_hMapFile)
        CloseHandle(_hMapFile);
    if (_hMutex)
        CloseHandle(_hMutex);
}

HRESULT FrameServer::Initialize()
{
    // Create a security descriptor with a NULL DACL to allow full access.
    // This is necessary because this DLL runs in Session 0 (LOCAL SERVICE), 
    // and the companion script runs in the interactive user session.
    SECURITY_DESCRIPTOR sd;
    if (!InitializeSecurityDescriptor(&sd, SECURITY_DESCRIPTOR_REVISION))
        return HRESULT_FROM_WIN32(GetLastError());

    if (!SetSecurityDescriptorDacl(&sd, TRUE, NULL, FALSE))
        return HRESULT_FROM_WIN32(GetLastError());

    SECURITY_ATTRIBUTES sa;
    sa.nLength              = sizeof(sa);
    sa.lpSecurityDescriptor = &sd;
    sa.bInheritHandle       = FALSE;

    // Create the global file mapping object
    _hMapFile = CreateFileMappingW(
        INVALID_HANDLE_VALUE,   // Backed by the system paging file
        &sa,
        PAGE_READWRITE,
        0,
        TOTAL_MEM_SIZE,
        SHARED_MEM_NAME         // L"Global\\PhoneCamLink_SharedMem"
    );

    if (!_hMapFile)
        return HRESULT_FROM_WIN32(GetLastError());

    // Map the view into our process address space
    _header = (SharedMemHeader*)MapViewOfFile(
        _hMapFile, 
        FILE_MAP_READ | FILE_MAP_WRITE, 
        0, 
        0, 
        0
    );

    if (!_header)
        return HRESULT_FROM_WIN32(GetLastError());

    // Zero-initialize and set up default metadata so the companion script 
    // knows the dimensions we expect.
    ZeroMemory(_header, sizeof(SharedMemHeader));
    _header->magic     = SHARED_MAGIC;
    _header->version   = SHARED_VERSION;
    _header->width     = 1920;
    _header->height    = 1080;
    _header->stride    = 1920;
    _header->frameSize = 1920 * 1080 * 3 / 2;
    _header->fps       = 30;

    // Create the cross-process mutex (non-fatal if this fails, we can run lockless)
    _hMutex = CreateMutexW(&sa, FALSE, MUTEX_NAME);

    return S_OK;
}

HRESULT FrameServer::GetLatestFrame(BYTE** data, DWORD* length, UINT64* frameIndex)
{
    if (!_header || !data || !length || !frameIndex)
        return E_FAIL;

    bool locked = false;
    if (_hMutex) {
        DWORD wait = WaitForSingleObject(_hMutex, 20);
        locked = wait == WAIT_OBJECT_0 || wait == WAIT_ABANDONED;
        if (!locked) return HRESULT_FROM_WIN32(ERROR_BUSY);
    }

    // If the frame index hasn't changed, there is no new frame
    if (_header->frameIndex == _lastIndex)
    {
        if (locked) ReleaseMutex(_hMutex);
        return E_PENDING;
    }

    const UINT32 width = _header->width;
    const UINT32 height = _header->height;
    const DWORD expectedSize = width * height * 3 / 2;
    if (_header->magic != SHARED_MAGIC || _header->version != SHARED_VERSION ||
        width == 0 || height == 0 || width > 3840 || height > 3840 ||
        (width & 1) != 0 || (height & 1) != 0 || _header->stride != width ||
        expectedSize > MAX_FRAME_SIZE || _header->frameSize != expectedSize) {
        if (locked) ReleaseMutex(_hMutex);
        return E_INVALIDARG;
    }

    // Copy while holding the cross-process mutex so a writer cannot tear a frame.
    _frameCopy.assign(_header->data, _header->data + expectedSize);
    *data       = _frameCopy.data();
    *length     = expectedSize;
    *frameIndex = _header->frameIndex;
    _lastIndex  = _header->frameIndex;

    if (locked) ReleaseMutex(_hMutex);
    return S_OK;
}

UINT32 FrameServer::GetWidth()  const { return _header ? _header->width  : 0; }
UINT32 FrameServer::GetHeight() const { return _header ? _header->height : 0; }
UINT32 FrameServer::GetFps() const { return _header ? _header->fps : 0; }
