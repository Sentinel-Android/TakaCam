#include "backend.h"

#include <cstdint>
#include <optional>
#include <string>
#include <thread>
#include <variant>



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

ExperimentalBackend::ExperimentalBackend() {
  phonecam_client_ = std::make_shared<ExperimentalPhoneCamClient>();
}

ExperimentalBackend::~ExperimentalBackend() { Shutdown(); }

void ExperimentalBackend::Shutdown() {
  std::lock_guard<std::mutex> operation_lock(operation_mutex_);
  if (shutting_down_) return;
  shutting_down_ = true;
  group_roster_.SetStreamRequestHandler({});
  group_roster_.Stop();
  DisconnectAllGroupSessions();
  if (phonecam_client_) {
    phonecam_client_->Disconnect();
    if (group_session_config_.wifi_direct_role == "pcHost") phonecam_client_->StopWifiDirectHost();
    else if (!group_session_config_.wifi_direct_ssid.empty()) {
      std::string ignored;
      phonecam_client_->LeaveWifiDirectGroup(group_session_config_.wifi_direct_ssid, &ignored);
    }
  }
}

void ExperimentalBackend::HandlePhoneCamMethod(
    const flutter::MethodCall<flutter::EncodableValue>& call,
    std::unique_ptr<flutter::MethodResult<flutter::EncodableValue>> result) {
  std::lock_guard<std::mutex> operation_lock(operation_mutex_);
  if (shutting_down_) { result->Error("mode_closed", "Advanced mode is closed"); return; }
  const std::string& method = call.method_name();
  const flutter::EncodableMap* arguments = MethodArguments(call);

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
    {
      std::lock_guard<std::mutex> lock(group_sessions_mutex_);
      group_session_config_ = {control_port, video_port, width, height, fps,
                               bitrate, orientation, mirror, decoder_id,
                               wifi_direct_role, wifi_direct_ssid,
                               wifi_direct_passphrase};
    }
    auto client = phonecam_client_;
    ([client, mode, host, control_port, video_port, width, height,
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
    })();
    return;
  }

  if (method == "disconnect") {
    std::string selected_address;
    {
      std::lock_guard<std::mutex> lock(group_sessions_mutex_);
      selected_address = selected_group_session_;
    }
    if (!selected_address.empty()) {
      ([this, selected_address] {
        DisconnectGroupSession(selected_address);
      })();
    } else if (!phonecam_client_->IsDisconnecting()) {
      auto client = phonecam_client_;
      ([client] { client->Disconnect(); })();
    }
    result->Success(SuccessMessage("Disconnecting safely"));
    return;
  }

  if (method == "discoverGroupDevices") {
    const std::string group_id = StringArgument(arguments, "mode") == "wifi"
        ? "@phonecam-lan" : StringArgument(arguments, "groupId");
    const bool group_owner = StringArgument(arguments, "mode") != "wifi" && BoolArgument(arguments, "groupOwner", false);
    {
      std::lock_guard<std::mutex> lock(group_sessions_mutex_);
      group_session_config_.control_port =
          IntArgument(arguments, "controlPort", 27183);
      group_session_config_.video_port =
          IntArgument(arguments, "videoPort", 27184);
      group_session_config_.width = IntArgument(arguments, "width", 1920);
      group_session_config_.height = IntArgument(arguments, "height", 1080);
      group_session_config_.fps = IntArgument(arguments, "fps", 30);
      group_session_config_.bitrate =
          IntArgument(arguments, "bitrate", 6000000);
      group_session_config_.orientation =
          StringArgument(arguments, "orientation", "landscape");
      group_session_config_.mirror = BoolArgument(arguments, "mirror", false);
      group_session_config_.decoder_id =
          StringArgument(arguments, "decoderId", "auto");
      group_session_config_.wifi_direct_role =
          StringArgument(arguments, "wifiDirectRole", "pcHost");
      group_session_config_.wifi_direct_ssid =
          StringArgument(arguments, "wifiDirectSsid");
      group_session_config_.wifi_direct_passphrase =
          StringArgument(arguments, "wifiDirectPassphrase");
    }
    auto* roster = &group_roster_;
    std::string selected_address;
    {
      std::lock_guard<std::mutex> lock(group_sessions_mutex_);
      selected_address = selected_group_session_;
    }
    ([roster, group_id, group_owner, selected_address,
                 result = std::move(result)]() mutable {
      flutter::EncodableList devices;
      for (const auto& device : roster->Discover(group_id, group_owner)) {
        flutter::EncodableMap map;
        map[flutter::EncodableValue("deviceId")] =
            flutter::EncodableValue(device.device_id);
        map[flutter::EncodableValue("name")] =
            flutter::EncodableValue(device.name);
        map[flutter::EncodableValue("address")] =
            flutter::EncodableValue(device.address);
        map[flutter::EncodableValue("deviceType")] =
            flutter::EncodableValue(device.device_type);
        map[flutter::EncodableValue("groupOwner")] =
            flutter::EncodableValue(device.group_owner);
        map[flutter::EncodableValue("canSendCamera")] =
            flutter::EncodableValue(device.can_send_camera);
        map[flutter::EncodableValue("canReceiveCamera")] =
            flutter::EncodableValue(device.can_receive_camera);
        map[flutter::EncodableValue("cameraReady")] =
            flutter::EncodableValue(device.camera_ready);
        map[flutter::EncodableValue("streaming")] =
            flutter::EncodableValue(device.streaming);
        map[flutter::EncodableValue("streamingAnywhere")] =
            flutter::EncodableValue(device.streaming_anywhere);
        map[flutter::EncodableValue("streamingPeerCount")] =
            flutter::EncodableValue(
                static_cast<std::int32_t>(device.streaming_peer_count));
        map[flutter::EncodableValue("selected")] = flutter::EncodableValue(
            !device.address.empty() && device.address == selected_address);
        map[flutter::EncodableValue("self")] =
            flutter::EncodableValue(device.self);
        map[flutter::EncodableValue("compatible")] =
            flutter::EncodableValue(true);
        devices.emplace_back(map);
      }
      flutter::EncodableMap response;
      response[flutter::EncodableValue("ok")] = flutter::EncodableValue(true);
      response[flutter::EncodableValue("devices")] =
          flutter::EncodableValue(devices);
      result->Success(flutter::EncodableValue(response));
    })();
    return;
  }

  if (method == "connectGroupDevice") {
    const std::string address = StringArgument(arguments, "address");
    const std::string device_id = StringArgument(arguments, "deviceId");
    if (!group_roster_.HasDevice(address, device_id)) {
      result->Error(
          "device_not_in_group",
          "That device is not currently on this network. Refresh the device list before connecting.");
      return;
    }
    GroupSessionConfig config;
    config.control_port = IntArgument(arguments, "controlPort", 27183);
    config.video_port = IntArgument(arguments, "videoPort", 27184);
    config.width = IntArgument(arguments, "width", 1920);
    config.height = IntArgument(arguments, "height", 1080);
    config.fps = IntArgument(arguments, "fps", 30);
    config.bitrate = IntArgument(arguments, "bitrate", 6000000);
    config.orientation = StringArgument(arguments, "orientation", "landscape");
    config.mirror = BoolArgument(arguments, "mirror", false);
    config.decoder_id = StringArgument(arguments, "decoderId", "auto");
    config.wifi_direct_role =
        StringArgument(arguments, "wifiDirectRole", "pcHost");
    config.wifi_direct_ssid = StringArgument(arguments, "wifiDirectSsid");
    config.wifi_direct_passphrase =
        StringArgument(arguments, "wifiDirectPassphrase");
    {
      std::lock_guard<std::mutex> lock(group_sessions_mutex_);
      group_session_config_ = config;
    }
    ([this, address, config, result = std::move(result)]() mutable {
      std::string message;
      if (!ConnectGroupSession(address, config, &message)) {
        result->Error("group_stream_connect_failed", message);
      } else {
        result->Success(SuccessMessage(message));
      }
    })();
    return;
  }

  if (method == "disconnectGroupDevice") {
    const std::string address = StringArgument(arguments, "address");
    const std::string device_id = StringArgument(arguments, "deviceId");
    group_roster_.RequestStream(address, device_id, false);
    ([this, address, result = std::move(result)]() mutable {
      DisconnectGroupSession(address);
      result->Success(SuccessMessage("Stream disconnected"));
    })();
    return;
  }

  if (method == "selectGroupDevice") {
    SelectGroupSession(StringArgument(arguments, "address"));
    result->Success(SuccessMessage("Virtual camera source selected"));
    return;
  }

  if (method == "leaveWifiDirectGroup") {
    const bool group_owner = BoolArgument(arguments, "groupOwner", false);
    const std::string group_id = StringArgument(arguments, "groupId");
    auto client = phonecam_client_;
    ([this, client, group_owner, group_id,
                 result = std::move(result)]() mutable {
      DisconnectAllGroupSessions();
      std::string message;
      if (group_owner) {
        client->StopWifiDirectHost();
        message = "PC-hosted Wi-Fi Direct group closed";
      } else if (!client->LeaveWifiDirectGroup(group_id, &message)) {
        result->Error("wifi_direct_leave_failed", message);
        return;
      }
      group_roster_.UpdateContext("", false);
      result->Success(SuccessMessage(message));
    })();
    return;
  }

  if (method == "prepareTransport") {
    const std::string mode = StringArgument(arguments, "mode", "wifi");
    const std::string role = StringArgument(arguments, "wifiDirectRole", "pcHost");
    { std::lock_guard<std::mutex> lock(group_sessions_mutex_);
      group_session_config_.wifi_direct_role = role;
      group_session_config_.wifi_direct_ssid = StringArgument(arguments, "wifiDirectSsid");
    }
    if (mode != "wifiDirect") {
      result->Success(SuccessMessage("Transport ready"));
      return;
    }
    auto client = phonecam_client_;
    if (role != "pcHost") {
      const std::string ssid = StringArgument(arguments, "wifiDirectSsid");
      const std::string passphrase =
          StringArgument(arguments, "wifiDirectPassphrase");
      ([client, ssid, passphrase,
                   result = std::move(result)]() mutable {
        std::string message;
        if (!client->JoinWifiDirectGroup(ssid, passphrase, &message)) {
          result->Error("wifi_direct_join_failed", message);
          return;
        }
        result->Success(SuccessMessage(message));
      })();
      return;
    }
    ([client, result = std::move(result)]() mutable {
      std::string message;
      if (!client->StartWifiDirectHost(&message)) {
        result->Error("wifi_direct_host_failed", message);
        return;
      }
      result->Success(SuccessMessage(message));
    })();
    return;
  }

  if (method == "stopWifiDirectGroup") {
    auto client = phonecam_client_;
    ([client, result = std::move(result)]() mutable {
      client->StopWifiDirectHost();
      result->Success(SuccessMessage("PC-hosted Wi-Fi Direct group stopped"));
    })();
    return;
  }

  if (method == "getState") {
    RefreshRosterStreamingPeers();
    ExperimentalPhoneCamState host_state = phonecam_client_->GetState();
    const bool lan = StringArgument(arguments, "mode") == "wifi";
    bool owner;
    { std::lock_guard<std::mutex> lock(group_sessions_mutex_); owner = group_session_config_.wifi_direct_role == "pcHost"; }
    group_roster_.UpdateContext(lan ? "@phonecam-lan" : (host_state.wifi_direct_active ? host_state.wifi_direct_ssid : ""), !lan && owner);
    if (lan || host_state.wifi_direct_active) group_roster_.Start();
    else group_roster_.Stop();
    ExperimentalPhoneCamState state = CurrentPhoneClient()->GetState();
    state.wifi_direct_support_known = host_state.wifi_direct_support_known;
    state.wifi_direct_supported = host_state.wifi_direct_supported;
    state.wifi_direct_active = host_state.wifi_direct_active;
    state.wifi_direct_status = host_state.wifi_direct_status;
    state.wifi_direct_ssid = host_state.wifi_direct_ssid;
    state.wifi_direct_passphrase = host_state.wifi_direct_passphrase;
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
    map[flutter::EncodableValue("wifiDirectStatus")] =
        flutter::EncodableValue(state.wifi_direct_status);
    map[flutter::EncodableValue("wifiDirectSsid")] =
        flutter::EncodableValue(state.wifi_direct_ssid);
    map[flutter::EncodableValue("wifiDirectPassphrase")] =
        flutter::EncodableValue(state.wifi_direct_passphrase);
    result->Success(flutter::EncodableValue(map));
    return;
  }

  if (method == "discoverDevices") {
    auto client = phonecam_client_;
    ([client, result = std::move(result)]() mutable {
      flutter::EncodableList list;
      for (const ExperimentalPhoneCamDevice& device : client->DiscoverPhones()) {
        flutter::EncodableMap map;
        map[flutter::EncodableValue("name")] =
            flutter::EncodableValue(device.name);
        map[flutter::EncodableValue("address")] =
            flutter::EncodableValue(device.address);
        map[flutter::EncodableValue("status")] =
            flutter::EncodableValue(device.status);
        list.emplace_back(map);
      }
      result->Success(flutter::EncodableValue(list));
    })();
    return;
  }

  if (method == "listCameras") {
    flutter::EncodableList list;
    for (const ExperimentalPhoneCamCamera& camera : CurrentPhoneClient()->ListCameras()) {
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
    for (const ExperimentalPhoneCamDecoder& decoder : CurrentPhoneClient()->ListDecoders()) {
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
  auto command_client = CurrentPhoneClient();
  if (method == "setCamera") {
    ok = command_client->SetCamera(
        StringArgument(arguments, "cameraId"), &error);
  } else if (method == "setFocusMode") {
    ok = command_client->SetFocusMode(
        StringArgument(arguments, "mode", "continuous"), &error);
  } else if (method == "tapFocus") {
    ok = command_client->TapFocus(DoubleArgument(arguments, "x", 0.5),
                                    DoubleArgument(arguments, "y", 0.5),
                                    &error);
  } else if (method == "setStreamConfig") {
    ok = command_client->ConfigureStream(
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

bool ExperimentalBackend::ConnectGroupSession(const std::string& address,
                                        const GroupSessionConfig& config,
                                        std::string* message) {
  if (address.empty()) {
    if (message) *message = "That PhoneCam device has no group address";
    return false;
  }
  {
    std::lock_guard<std::mutex> lock(group_sessions_mutex_);
    auto existing = group_sessions_.find(address);
    if (existing != group_sessions_.end() &&
        existing->second->IsConnected()) {
      if (message) *message = "That phone is already streaming";
      return true;
    }
  }

  auto client = std::make_shared<ExperimentalPhoneCamClient>();
  client->SetPublishFrames(false);
  std::string connect_message;
  if (!client->Connect("wifi", address, config.control_port,
                       config.video_port, config.width, config.height,
                       config.fps, config.bitrate, config.orientation,
                       config.mirror, config.decoder_id,
                       config.wifi_direct_role, config.wifi_direct_ssid,
                       config.wifi_direct_passphrase, &connect_message)) {
    if (message) *message = connect_message;
    return false;
  }

  std::shared_ptr<ExperimentalPhoneCamClient> replaced;
  bool selected_for_output = false;
  {
    std::lock_guard<std::mutex> lock(group_sessions_mutex_);
    auto found = group_sessions_.find(address);
    if (found != group_sessions_.end()) replaced = found->second;
    group_sessions_[address] = client;
    if (selected_group_session_.empty() ||
        group_sessions_.count(selected_group_session_) == 0) {
      selected_group_session_ = address;
    }
    for (auto& [session_address, session] : group_sessions_) {
      session->SetPublishFrames(session_address == selected_group_session_);
    }
    selected_for_output = address == selected_group_session_;
  }
  if (replaced && replaced != client) replaced->Disconnect();
  RefreshRosterStreamingPeers();
  if (message) {
    *message = selected_for_output
                   ? "Streaming to the Windows virtual camera"
                   : "Phone connected; select it to use its camera output";
  }
  return true;
}

void ExperimentalBackend::DisconnectGroupSession(const std::string& address) {
  std::shared_ptr<ExperimentalPhoneCamClient> client;
  {
    std::lock_guard<std::mutex> lock(group_sessions_mutex_);
    auto found = group_sessions_.find(address);
    if (found == group_sessions_.end()) return;
    client = found->second;
    group_sessions_.erase(found);
    if (selected_group_session_ == address) {
      selected_group_session_ = group_sessions_.empty()
                                    ? std::string()
                                    : group_sessions_.begin()->first;
    }
    for (auto& [session_address, session] : group_sessions_) {
      session->SetPublishFrames(session_address == selected_group_session_);
    }
  }
  client->Disconnect();
  RefreshRosterStreamingPeers();
}

void ExperimentalBackend::DisconnectAllGroupSessions() {
  std::vector<std::shared_ptr<ExperimentalPhoneCamClient>> clients;
  {
    std::lock_guard<std::mutex> lock(group_sessions_mutex_);
    for (auto& [address, client] : group_sessions_) clients.push_back(client);
    group_sessions_.clear();
    selected_group_session_.clear();
  }
  for (const auto& client : clients) client->Disconnect();
  RefreshRosterStreamingPeers();
}

void ExperimentalBackend::SelectGroupSession(const std::string& address) {
  std::lock_guard<std::mutex> lock(group_sessions_mutex_);
  if (group_sessions_.count(address) == 0) return;
  selected_group_session_ = address;
  for (auto& [session_address, session] : group_sessions_) {
    session->SetPublishFrames(session_address == selected_group_session_);
  }
}

void ExperimentalBackend::RefreshRosterStreamingPeers() {
  std::set<std::string> addresses;
  {
    std::lock_guard<std::mutex> lock(group_sessions_mutex_);
    for (const auto& [address, client] : group_sessions_) {
      if (client->IsConnected()) addresses.insert(address);
    }
  }
  group_roster_.SetStreamingPeers(addresses);
}

std::shared_ptr<ExperimentalPhoneCamClient> ExperimentalBackend::CurrentPhoneClient() {
  std::lock_guard<std::mutex> lock(group_sessions_mutex_);
  auto selected = group_sessions_.find(selected_group_session_);
  return selected == group_sessions_.end() ? phonecam_client_
                                            : selected->second;
}

