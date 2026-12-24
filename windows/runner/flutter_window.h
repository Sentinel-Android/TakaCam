#ifndef RUNNER_FLUTTER_WINDOW_H_
#define RUNNER_FLUTTER_WINDOW_H_

#include <winsock2.h>
#include <flutter/dart_project.h>
#include <flutter/flutter_view_controller.h>
#include <flutter/method_channel.h>
#include <flutter/standard_method_codec.h>

#include <memory>

#include "win32_window.h"
#include "phonecam_client.h"
#include "experimental/backend.h"

// A window that does nothing but host a Flutter view.
class FlutterWindow : public Win32Window {
 public:
  // Creates a new FlutterWindow hosting a Flutter view running |project|.
  explicit FlutterWindow(const flutter::DartProject& project);
  virtual ~FlutterWindow();

 protected:
  // Win32Window:
  bool OnCreate() override;
  void OnDestroy() override;
  LRESULT MessageHandler(HWND window, UINT const message, WPARAM const wparam,
                         LPARAM const lparam) noexcept override;

 private:
  void HandlePhoneCamMethod(
      const flutter::MethodCall<flutter::EncodableValue>& call,
      std::unique_ptr<flutter::MethodResult<flutter::EncodableValue>> result);

  std::string advanced_transport_ = "adb";
  std::shared_ptr<ExperimentalBackend> experimental_;
  std::unique_ptr<flutter::MethodChannel<flutter::EncodableValue>> experimental_channel_;
  // The project to run.
  flutter::DartProject project_;

  // The Flutter instance hosted by this window.
  std::unique_ptr<flutter::FlutterViewController> flutter_controller_;
  // Disconnect is deliberately completed off the Flutter UI thread. Shared
  // ownership keeps the native session valid if a vendor MFT takes a long
  // time to return while the window is closing.
  std::shared_ptr<PhoneCamClient> phonecam_client_;
  std::unique_ptr<flutter::MethodChannel<flutter::EncodableValue>>
      phonecam_channel_;
  std::unique_ptr<flutter::MethodChannel<flutter::EncodableValue>> brand_channel_;
  std::unique_ptr<flutter::MethodChannel<flutter::EncodableValue>> settings_channel_;
};

#endif  // RUNNER_FLUTTER_WINDOW_H_
