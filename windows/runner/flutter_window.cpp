#include "flutter_window.h"

#include <cstdint>
#include <optional>
#include <shellapi.h>
#include "ui_settings.h"
#include <string>
#include <thread>
#include <variant>

#include "flutter/generated_plugin_registrant.h"

namespace {

const flutter::EncodableMap* MethodArguments(
    const flutter::MethodCall<flutter::EncodableValue>& call) {
  if (!call.arguments()) return nullptr;
  return std::get_if<flutter::EncodableMap>(call.arguments());
}

const flutter::EncodableValue* MapValue(const flutter::EncodableMap* map,
                                        const char* key) {
  if (!map) return nullptr;
  auto found = map->find(flutter::EncodableValue(std::string(key)));
  return found == map->end() ? nullptr : &found->second;
}

std::string StringArgument(const flutter::EncodableMap* map,
                           const char* key,
                           const std::string& fallback = {}) {
  const auto* value = MapValue(map, key);
  if (!value) return fallback;
  const auto* text = std::get_if<std::string>(value);
  return text ? *text : fallback;
}

int IntArgument(const flutter::EncodableMap* map, const char* key, int fallback) {
  const auto* value = MapValue(map, key);
  if (!value) return fallback;
  if (const auto* number = std::get_if<std::int32_t>(value)) return *number;
  if (const auto* number = std::get_if<std::int64_t>(value)) {
    return static_cast<int>(*number);
  }
  return fallback;
}

double DoubleArgument(const flutter::EncodableMap* map,
                      const char* key,
                      double fallback) {
  const auto* value = MapValue(map, key);
  if (!value) return fallback;
  if (const auto* number = std::get_if<double>(value)) return *number;
  if (const auto* number = std::get_if<std::int32_t>(value)) return *number;
  if (const auto* number = std::get_if<std::int64_t>(value)) {
    return static_cast<double>(*number);
  }
  return fallback;
}

bool BoolArgument(const flutter::EncodableMap* map,
                  const char* key,
                  bool fallback) {
  const auto* value = MapValue(map, key);
  if (!value) return fallback;
  const auto* boolean = std::get_if<bool>(value);
  return boolean ? *boolean : fallback;
}

flutter::EncodableValue SuccessMessage(const std::string& message) {
  flutter::EncodableMap map;
  map[flutter::EncodableValue("ok")] = flutter::EncodableValue(true);
  map[flutter::EncodableValue("message")] = flutter::EncodableValue(message);
  return flutter::EncodableValue(map);
}

}  // namespace

FlutterWindow::FlutterWindow(const flutter::DartProject& project)
    : project_(project) {}

FlutterWindow::~FlutterWindow() {}

bool FlutterWindow::OnCreate() {
  if (!Win32Window::OnCreate()) {
    return false;
  }

  RECT frame = GetClientArea();

  // The size here must match the window dimensions to avoid unnecessary surface
  // creation / destruction in the startup path.
  flutter_controller_ = std::make_unique<flutter::FlutterViewController>(
      frame.right - frame.left, frame.bottom - frame.top, project_);
  // Ensure that basic setup of the controller was successful.
  if (!flutter_controller_->engine() || !flutter_controller_->view()) {
    return false;
  }
  RegisterPlugins(flutter_controller_->engine());
  brand_channel_ = std::make_unique<flutter::MethodChannel<flutter::EncodableValue>>(
      flutter_controller_->engine()->messenger(), "dev.aditusan/brand",
      &flutter::StandardMethodCodec::GetInstance());
  brand_channel_->SetMethodCallHandler([](const auto& call, auto result) {
    if (call.method_name() != "open") {
      result->NotImplemented();
      return;
    }
    const auto* arg = call.arguments();
    const auto* url = arg ? std::get_if<std::string>(arg) : nullptr;
    bool allowed = false;
    if (url && url->find_first_not_of(
          "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789:/.-_?=&") == std::string::npos) {
      for (const char* base : {"https://aditusan.dev/", "https://takacam.aditusan.dev/",
                               "https://github.com/Sentinel-Android/", "https://play.google.com/",
                               "https://apps.microsoft.com/"}) {
        if (url->rfind(base, 0) == 0) allowed = true;
      }
    }
    bool ok = false;
    if (allowed) {
      auto open = [](const std::string& link) {
        const std::wstring target(link.begin(), link.end());
        return reinterpret_cast<INT_PTR>(ShellExecuteW(nullptr, L"open", target.c_str(),
            nullptr, nullptr, SW_SHOWNORMAL)) > 32;
      };
      const std::string detail = "https://apps.microsoft.com/detail/";
      const std::string search = "https://apps.microsoft.com/search?query=";
      if (url->rfind(detail, 0) == 0)
        ok = open("ms-windows-store://pdp/?ProductId=" + url->substr(detail.size()));
      else if (url->rfind(search, 0) == 0)
        ok = open("ms-windows-store://search/?query=" + url->substr(search.size()));
      if (!ok) ok = open(*url);
    }
    result->Success(flutter::EncodableValue(ok));
  });

  settings_channel_ = std::make_unique<flutter::MethodChannel<flutter::EncodableValue>>(
      flutter_controller_->engine()->messenger(), "dev.aditusan.takacam/settings",
      &flutter::StandardMethodCodec::GetInstance());
  settings_channel_->SetMethodCallHandler([](const auto& call, auto result) {
    try {
      if (call.method_name() == "getThemeMode") {
        result->Success(flutter::EncodableValue(ui_settings::Load()));
      } else if (call.method_name() == "setThemeMode") {
        const auto args = std::get_if<flutter::EncodableMap>(call.arguments());
        if (!args) throw std::invalid_argument("Missing appearance setting.");
        const auto found = args->find(flutter::EncodableValue("mode"));
        if (found == args->end()) throw std::invalid_argument("Missing appearance setting.");
        const auto mode = std::get_if<std::string>(&found->second);
        if (!mode) throw std::invalid_argument("Invalid appearance setting.");
        ui_settings::Save(*mode);
        result->Success();
      } else result->NotImplemented();
    } catch (const std::exception& error) { result->Error("settings", error.what()); }
  });


  phonecam_client_ = std::make_shared<PhoneCamClient>();
  phonecam_channel_ =
      std::make_unique<flutter::MethodChannel<flutter::EncodableValue>>(
          flutter_controller_->engine()->messenger(),
          "com.adityavarma.phonecam/control",
          &flutter::StandardMethodCodec::GetInstance());
  phonecam_channel_->SetMethodCallHandler(
      [this](const auto& call, auto result) {
        HandlePhoneCamMethod(call, std::move(result));
      });
  LaunchPhoneCamVirtualCameraHost();

  SetChildContent(flutter_controller_->view()->GetNativeWindow());

  flutter_controller_->engine()->SetNextFrameCallback([&]() {
    this->Show();
  });

  // Flutter can complete the first frame before the "show window" callback is
  // registered. The following call ensures a frame is pending to ensure the
  // window is shown. It is a no-op if the first frame hasn't completed yet.
  flutter_controller_->ForceRedraw();

  return true;
}

void FlutterWindow::OnDestroy() {
  experimental_channel_.reset();
  if (experimental_) {
    auto backend = std::move(experimental_);
    std::thread([backend] { backend->Shutdown(); }).detach();
  }
  brand_channel_.reset();
  settings_channel_.reset();
  phonecam_channel_.reset();
  if (phonecam_client_) {
    auto client = std::move(phonecam_client_);
    std::thread([client] { client->Disconnect(); }).detach();
  }
  if (flutter_controller_) {
    flutter_controller_ = nullptr;
  }

  Win32Window::OnDestroy();
}

void FlutterWindow::HandlePhoneCamMethod(
    const flutter::MethodCall<flutter::EncodableValue>& call,
    std::unique_ptr<flutter::MethodResult<flutter::EncodableValue>> result) {
  const std::string& method = call.method_name();
  const flutter::EncodableMap* arguments = MethodArguments(call);

  if (method == "getExperience") {
    flutter::EncodableMap value;
    value[flutter::EncodableValue("experimental")] = flutter::EncodableValue(experimental_ != nullptr);
    value[flutter::EncodableValue("transport")] = flutter::EncodableValue(advanced_transport_);
    result->Success(flutter::EncodableValue(value));
    return;
  }
  if (method == "setExperimentalEnabled") {
    const bool enabled = BoolArgument(arguments, "enabled", false);
    if (enabled == (experimental_ != nullptr)) {
      result->Success(SuccessMessage("Mode ready"));
      return;
    }
    if (enabled) {
      advanced_transport_ = StringArgument(arguments, "mode", "wifiDirect");
      auto client = phonecam_client_;
      experimental_ = std::make_shared<ExperimentalBackend>();
      experimental_channel_ = std::make_unique<flutter::MethodChannel<flutter::EncodableValue>>(
          flutter_controller_->engine()->messenger(), "com.adityavarma.phonecam/experimental",
          &flutter::StandardMethodCodec::GetInstance());
      auto backend = experimental_;
      experimental_channel_->SetMethodCallHandler([backend](const auto& call, auto result) {
        auto copied = std::make_shared<flutter::MethodCall<flutter::EncodableValue>>(
            call.method_name(), call.arguments() ? std::make_unique<flutter::EncodableValue>(*call.arguments()) : nullptr);
        std::thread([backend, copied, result = std::move(result)]() mutable {
          backend->HandlePhoneCamMethod(*copied, std::move(result));
        }).detach();
      });
      std::thread([client, result = std::move(result)]() mutable {
        client->Disconnect();
        client->StopWifiDirectHost();
        result->Success(SuccessMessage("Advanced mode enabled"));
      }).detach();
    } else {
      experimental_channel_.reset();
      auto backend = std::move(experimental_);
      std::thread([backend, result = std::move(result)]() mutable {
        backend->Shutdown();
        result->Success(SuccessMessage("Standard mode restored"));
      }).detach();
    }
    return;
  }


  if (method == "connect") {
    const std::string mode = StringArgument(arguments, "mode", "wifi");
    const std::string host = StringArgument(arguments, "host", "127.0.0.1");
    const int control_port = IntArgument(arguments, "controlPort", 27183);
    const int video_port = IntArgument(arguments, "videoPort", 27184);
    const int width = IntArgument(arguments, "width", 1920);
    const int height = IntArgument(arguments, "height", 1080);
    const int fps = IntArgument(arguments, "fps", 30);
    const int bitrate = IntArgument(arguments, "bitrate", 6000000);
    const std::string orientation =
        StringArgument(arguments, "orientation", "landscape");
    const bool mirror = BoolArgument(arguments, "mirror", false);
    const std::string decoder_id =
        StringArgument(arguments, "decoderId", "auto");
    const std::string wifi_direct_role =
        StringArgument(arguments, "wifiDirectRole", "pcHost");
    const std::string wifi_direct_ssid =
        StringArgument(arguments, "wifiDirectSsid");
    const std::string wifi_direct_passphrase =
        StringArgument(arguments, "wifiDirectPassphrase");
    auto client = phonecam_client_;
    std::thread([client, mode, host, control_port, video_port, width, height,
                 fps, bitrate, orientation, mirror, decoder_id,
                 wifi_direct_role, wifi_direct_ssid, wifi_direct_passphrase,
                 result = std::move(result)]() mutable {
      std::string message;
      if (!client->Connect(mode, host, control_port, video_port,
                           width, height, fps, bitrate, orientation,
                           mirror, decoder_id, wifi_direct_role,
                           wifi_direct_ssid, wifi_direct_passphrase,
                           &message)) {
        result->Error("connect_failed", message);
        return;
      }
      result->Success(SuccessMessage(message));
    }).detach();
    return;
  }

  if (method == "disconnect") {
    if (!phonecam_client_->IsDisconnecting()) {
      auto client = phonecam_client_;
      std::thread([client] { client->Disconnect(); }).detach();
    }
    result->Success(SuccessMessage("Disconnecting safely"));
    return;
  }

  if (method == "prepareTransport") {
    const std::string mode = StringArgument(arguments, "mode", "wifi");
    const std::string role = StringArgument(arguments, "wifiDirectRole", "pcHost");
    if (mode != "wifiDirect" || role != "pcHost") {
      result->Success(SuccessMessage("Transport ready"));
      return;
    }
    auto client = phonecam_client_;
    std::thread([client, result = std::move(result)]() mutable {
      std::string message;
      if (!client->StartWifiDirectHost(&message)) {
        result->Error("wifi_direct_host_failed", message);
        return;
      }
      result->Success(SuccessMessage(message));
    }).detach();
    return;
  }

  if (method == "stopWifiDirectGroup" || method == "leaveWifiDirectGroup") {
    auto client = phonecam_client_;
    std::thread([client, result = std::move(result)]() mutable {
      std::string message;
      if (!client->LeaveWifiDirectGroup(&message)) {
        result->Error("wifi_direct_leave_failed", message);
        return;
      }
      result->Success(SuccessMessage(message));
    }).detach();
    return;
  }

  if (method == "getState") {
    PhoneCamState state = phonecam_client_->GetState();
    flutter::EncodableMap map;
    map[flutter::EncodableValue("running")] =
        flutter::EncodableValue(state.connected);
    map[flutter::EncodableValue("connected")] =
        flutter::EncodableValue(state.connected);
    map[flutter::EncodableValue("status")] =
        flutter::EncodableValue(state.status);
    map[flutter::EncodableValue("address")] =
        flutter::EncodableValue(state.address);
    map[flutter::EncodableValue("cameraId")] =
        flutter::EncodableValue(state.camera_id);
    map[flutter::EncodableValue("frames")] = flutter::EncodableValue(
        static_cast<std::int64_t>(state.frames));
    map[flutter::EncodableValue("kbps")] =
        flutter::EncodableValue(static_cast<std::int32_t>(state.kbps));
    map[flutter::EncodableValue("width")] =
        flutter::EncodableValue(static_cast<std::int32_t>(state.width));
    map[flutter::EncodableValue("height")] =
        flutter::EncodableValue(static_cast<std::int32_t>(state.height));
    map[flutter::EncodableValue("settingsApplying")] = flutter::EncodableValue(state.settings_applying);
    map[flutter::EncodableValue("settingsNotice")] = flutter::EncodableValue(state.settings_notice);
    map[flutter::EncodableValue("fps")] =
        flutter::EncodableValue(static_cast<std::int32_t>(state.fps));
    map[flutter::EncodableValue("bitrate")] =
        flutter::EncodableValue(static_cast<std::int32_t>(state.bitrate));
    map[flutter::EncodableValue("orientation")] =
        flutter::EncodableValue(state.orientation);
    map[flutter::EncodableValue("mirror")] =
        flutter::EncodableValue(state.mirror);
    map[flutter::EncodableValue("wifiDirectSupportKnown")] =
        flutter::EncodableValue(state.wifi_direct_support_known);
    if (state.wifi_direct_support_known) {
      map[flutter::EncodableValue("wifiDirectSupported")] =
          flutter::EncodableValue(state.wifi_direct_supported);
    }
    map[flutter::EncodableValue("wifiDirectActive")] =
        flutter::EncodableValue(state.wifi_direct_active);
    map[flutter::EncodableValue("wifiDirectRole")] =
        flutter::EncodableValue(state.wifi_direct_role);
    map[flutter::EncodableValue("wifiDirectStatus")] =
        flutter::EncodableValue(state.wifi_direct_status);
    map[flutter::EncodableValue("wifiDirectSsid")] =
        flutter::EncodableValue(state.wifi_direct_ssid);
    map[flutter::EncodableValue("wifiDirectPassphrase")] =
        flutter::EncodableValue(state.wifi_direct_passphrase);
    result->Success(flutter::EncodableValue(map));
    return;
  }

  if (method == "listCameras") {
    flutter::EncodableList list;
    for (const PhoneCamCamera& camera : phonecam_client_->ListCameras()) {
      flutter::EncodableMap map;
      map[flutter::EncodableValue("id")] = flutter::EncodableValue(camera.id);
      map[flutter::EncodableValue("name")] =
          flutter::EncodableValue(camera.name);
      map[flutter::EncodableValue("facing")] =
          flutter::EncodableValue(camera.facing);
      flutter::EncodableList profiles;
      for (const std::string& profile : camera.profiles) {
        profiles.emplace_back(profile);
      }
      map[flutter::EncodableValue("profiles")] =
          flutter::EncodableValue(profiles);
      std::string profiles_csv;
      for (const std::string& profile : camera.profiles) {
        if (!profiles_csv.empty()) profiles_csv += ',';
        profiles_csv += profile;
      }
      map[flutter::EncodableValue("profilesCsv")] =
          flutter::EncodableValue(profiles_csv);
      list.emplace_back(map);
    }
    result->Success(flutter::EncodableValue(list));
    return;
  }

  if (method == "listDecoders") {
    flutter::EncodableList list;
    for (const PhoneCamDecoder& decoder : phonecam_client_->ListDecoders()) {
      flutter::EncodableMap map;
      map[flutter::EncodableValue("id")] = flutter::EncodableValue(decoder.id);
      map[flutter::EncodableValue("name")] = flutter::EncodableValue(decoder.name);
      map[flutter::EncodableValue("hardware")] =
          flutter::EncodableValue(decoder.hardware);
      list.emplace_back(map);
    }
    result->Success(flutter::EncodableValue(list));
    return;
  }

  std::string error;
  bool ok = false;
  if (method == "setCamera") {
    ok = phonecam_client_->SetCamera(
        StringArgument(arguments, "cameraId"), &error);
  } else if (method == "setFocusMode") {
    ok = phonecam_client_->SetFocusMode(
        StringArgument(arguments, "mode", "continuous"), &error);
  } else if (method == "tapFocus") {
    ok = phonecam_client_->TapFocus(DoubleArgument(arguments, "x", 0.5),
                                    DoubleArgument(arguments, "y", 0.5),
                                    &error);
  } else if (method == "setStreamConfig") {
    ok = phonecam_client_->ConfigureStream(
        IntArgument(arguments, "width", 1920),
        IntArgument(arguments, "height", 1080),
        IntArgument(arguments, "fps", 30),
        IntArgument(arguments, "bitrate", 6000000),
        StringArgument(arguments, "orientation", "landscape"),
        BoolArgument(arguments, "mirror", false), &error);
  } else {
    result->NotImplemented();
    return;
  }

  if (ok) result->Success(SuccessMessage("OK"));
  else result->Error("phone_command_failed", error);
}

LRESULT
FlutterWindow::MessageHandler(HWND hwnd, UINT const message,
                              WPARAM const wparam,
                              LPARAM const lparam) noexcept {
  // Give Flutter, including plugins, an opportunity to handle window messages.
  if (flutter_controller_) {
    std::optional<LRESULT> result =
        flutter_controller_->HandleTopLevelWindowProc(hwnd, message, wparam,
                                                      lparam);
    if (result) {
      return *result;
    }
  }

  switch (message) {
    case WM_FONTCHANGE:
      flutter_controller_->engine()->ReloadSystemFonts();
      break;
  }

  return Win32Window::MessageHandler(hwnd, message, wparam, lparam);
}
