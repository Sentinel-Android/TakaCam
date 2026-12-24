#ifndef WIN32_LEAN_AND_MEAN
#define WIN32_LEAN_AND_MEAN
#endif
#include <windows.h>
#include <shellapi.h>
#include <mfapi.h>
#include <mfidl.h>
#include <mfvirtualcamera.h>
#include <wrl/client.h>

using Microsoft::WRL::ComPtr;

namespace {
constexpr wchar_t kSourceClsid[] =
    L"{8A3E6F2A-7C41-4E95-A9B8-12D4F6C0735E}";

DWORD ParentPidFromCommandLine() {
  int argc = 0;
  wchar_t** argv = CommandLineToArgvW(GetCommandLineW(), &argc);
  DWORD pid = 0;
  if (argv) {
    for (int i = 1; i + 1 < argc; ++i) {
      if (wcscmp(argv[i], L"--parent") == 0) {
        pid = static_cast<DWORD>(wcstoul(argv[i + 1], nullptr, 10));
        break;
      }
    }
    LocalFree(argv);
  }
  return pid;
}
}  // namespace

int APIENTRY wWinMain(HINSTANCE, HINSTANCE, wchar_t*, int) {
  HANDLE singleton = CreateMutexW(nullptr, TRUE,
                                  L"Local\\PhoneCamLink_VirtualCameraHost");
  if (!singleton || GetLastError() == ERROR_ALREADY_EXISTS) {
    if (singleton) CloseHandle(singleton);
    return 0;
  }

  HRESULT hr = CoInitializeEx(nullptr, COINIT_MULTITHREADED);
  if (FAILED(hr)) {
    CloseHandle(singleton);
    return 10;
  }

  hr = MFStartup(MF_VERSION);
  if (FAILED(hr)) {
    CoUninitialize();
    CloseHandle(singleton);
    return 11;
  }

  BOOL supported = FALSE;
  hr = MFIsVirtualCameraTypeSupported(MFVirtualCameraType_SoftwareCameraSource,
                                      &supported);
  if (FAILED(hr) || !supported) {
    MFShutdown();
    CoUninitialize();
    CloseHandle(singleton);
    return 12;
  }

  ComPtr<IMFVirtualCamera> camera;
  hr = MFCreateVirtualCamera(
      MFVirtualCameraType_SoftwareCameraSource,
      MFVirtualCameraLifetime_Session,
      MFVirtualCameraAccess_CurrentUser,
      L"PhoneCam Link",
      kSourceClsid,
      nullptr,
      0,
      &camera);
  if (SUCCEEDED(hr)) hr = camera->Start(nullptr);

  if (SUCCEEDED(hr)) {
    DWORD parentPid = ParentPidFromCommandLine();
    HANDLE parent = parentPid
                        ? OpenProcess(SYNCHRONIZE, FALSE, parentPid)
                        : nullptr;
    if (parent) {
      WaitForSingleObject(parent, INFINITE);
      CloseHandle(parent);
    } else {
      Sleep(3000);
    }
    camera->Stop();
    camera->Shutdown();
  }

  camera.Reset();
  MFShutdown();
  CoUninitialize();
  ReleaseMutex(singleton);
  CloseHandle(singleton);
  return SUCCEEDED(hr) ? 0 : 13;
}
