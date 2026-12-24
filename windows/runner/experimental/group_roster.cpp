#include "group_roster.h"

#include <windows.h>
#include <iphlpapi.h>

#include <algorithm>
#include <chrono>
#include <cctype>
#include <cwctype>
#include <sstream>

namespace {
constexpr int kPort = 27185;
constexpr char kProtocol[] = "PCL_GROUP_1";
// UDP discovery is best effort. Retain a verified group member through several
// missed probes so the roster remains stable instead of flickering.
constexpr unsigned long long kPeerTtlMs = 30000;

unsigned long long NowMs() { return GetTickCount64(); }

std::string ComputerName() {
  char name[256]{};
  DWORD size = static_cast<DWORD>(sizeof(name));
  return GetComputerNameA(name, &size) && size ? std::string(name, size)
                                                : "Windows PC";
}

std::string Escape(const std::string& value) {
  std::string result;
  result.reserve(value.size() + 8);
  for (char c : value) {
    if (c == '\\' || c == '"') result.push_back('\\');
    if (c == '\n') {
      result += "\\n";
    } else {
      result.push_back(c);
    }
  }
  return result;
}

std::string JsonString(const std::string& json, const std::string& key) {
  const std::string needle = "\"" + key + "\"";
  size_t pos = json.find(needle);
  if (pos == std::string::npos) return {};
  pos = json.find(':', pos + needle.size());
  if (pos == std::string::npos) return {};
  pos = json.find('"', pos + 1);
  if (pos == std::string::npos) return {};
  std::string value;
  bool escaped = false;
  for (++pos; pos < json.size(); ++pos) {
    const char c = json[pos];
    if (escaped) {
      value.push_back(c == 'n' ? '\n' : c);
      escaped = false;
    } else if (c == '\\') {
      escaped = true;
    } else if (c == '"') {
      break;
    } else {
      value.push_back(c);
    }
  }
  return value;
}

bool JsonBool(const std::string& json, const std::string& key,
              bool fallback = false) {
  const std::string needle = "\"" + key + "\"";
  size_t pos = json.find(needle);
  if (pos == std::string::npos) return fallback;
  pos = json.find(':', pos + needle.size());
  if (pos == std::string::npos) return fallback;
  ++pos;
  while (pos < json.size() && std::isspace(
      static_cast<unsigned char>(json[pos]))) ++pos;
  if (json.compare(pos, 4, "true") == 0) return true;
  if (json.compare(pos, 5, "false") == 0) return false;
  return fallback;
}

std::set<std::string> JsonStringArray(const std::string& json,
                                      const std::string& key) {
  std::set<std::string> result;
  const std::string needle = "\"" + key + "\"";
  size_t pos = json.find(needle);
  if (pos == std::string::npos) return result;
  pos = json.find('[', pos + needle.size());
  const size_t end = pos == std::string::npos ? pos : json.find(']', pos + 1);
  if (pos == std::string::npos || end == std::string::npos) return result;
  while ((pos = json.find('"', pos + 1)) != std::string::npos && pos < end) {
    const size_t close = json.find('"', pos + 1);
    if (close == std::string::npos || close > end) break;
    result.insert(json.substr(pos + 1, close - pos - 1));
    pos = close;
  }
  return result;
}

std::string AddressText(const sockaddr_in& address) {
  char text[INET_ADDRSTRLEN]{};
  return inet_ntop(AF_INET, &address.sin_addr, text, sizeof(text))
             ? std::string(text)
             : std::string();
}
// LAN mode must not discover through the separately hosted Direct adapter.
constexpr char kLanContext[] = "@phonecam-lan";
bool LanAdapter(const IP_ADAPTER_ADDRESSES* adapter) {
  if (adapter->OperStatus != IfOperStatusUp ||
      (adapter->IfType != IF_TYPE_IEEE80211 && adapter->IfType != IF_TYPE_ETHERNET_CSMACD)) return false;
  std::wstring description = adapter->Description ? adapter->Description : L"";
  std::transform(description.begin(), description.end(), description.begin(),
                 [](wchar_t c) { return std::towlower(c); });
  return description.find(L"wi-fi direct") == std::wstring::npos &&
         description.find(L"virtual") == std::wstring::npos;
}
bool IsLanAddress(const sockaddr_in& remote) {
  ULONG bytes = 16384;
  std::vector<unsigned char> storage(bytes);
  auto* adapters = reinterpret_cast<IP_ADAPTER_ADDRESSES*>(storage.data());
  ULONG status = GetAdaptersAddresses(AF_INET, 0, nullptr, adapters, &bytes);
  if (status == ERROR_BUFFER_OVERFLOW) {
    storage.resize(bytes);
    adapters = reinterpret_cast<IP_ADAPTER_ADDRESSES*>(storage.data());
    status = GetAdaptersAddresses(AF_INET, 0, nullptr, adapters, &bytes);
  }
  if (status != NO_ERROR) return false;
  for (auto* adapter = adapters; adapter; adapter = adapter->Next) {
    if (!LanAdapter(adapter)) continue;
    for (auto* item = adapter->FirstUnicastAddress; item; item = item->Next) {
      if (!item->Address.lpSockaddr || item->Address.lpSockaddr->sa_family != AF_INET ||
          item->OnLinkPrefixLength == 0 || item->OnLinkPrefixLength > 32) continue;
      const auto* local = reinterpret_cast<const sockaddr_in*>(item->Address.lpSockaddr);
      const auto mask = 0xffffffffUL << (32 - item->OnLinkPrefixLength);
      if ((ntohl(local->sin_addr.s_addr) & mask) == (ntohl(remote.sin_addr.s_addr) & mask)) return true;
    }
  }
  return false;
}
bool IsLanAddress(const std::string& address) {
  sockaddr_in remote{};
  return inet_pton(AF_INET, address.c_str(), &remote.sin_addr) == 1 && IsLanAddress(remote);
}
}  // namespace

GroupRosterService::GroupRosterService()
    : device_id_("pc-" + ComputerName()) {
  winsock_ready_ = WSAStartup(MAKEWORD(2, 2), &winsock_data_) == 0;
}

GroupRosterService::~GroupRosterService() {
  Stop();
  if (winsock_ready_) WSACleanup();
}

void GroupRosterService::Start() {
  bool expected = false;
  if (!winsock_ready_ || !running_.compare_exchange_strong(expected, true)) return;
  socket_ = socket(AF_INET, SOCK_DGRAM, IPPROTO_UDP);
  if (socket_ == INVALID_SOCKET) {
    running_ = false;
    return;
  }
  BOOL enabled = TRUE;
  setsockopt(socket_, SOL_SOCKET, SO_REUSEADDR,
             reinterpret_cast<const char*>(&enabled), sizeof(enabled));
  setsockopt(socket_, SOL_SOCKET, SO_BROADCAST,
             reinterpret_cast<const char*>(&enabled), sizeof(enabled));
  sockaddr_in local{};
  local.sin_family = AF_INET;
  local.sin_port = htons(kPort);
  local.sin_addr.s_addr = INADDR_ANY;
  if (bind(socket_, reinterpret_cast<sockaddr*>(&local), sizeof(local)) ==
      SOCKET_ERROR) {
    closesocket(socket_);
    socket_ = INVALID_SOCKET;
    running_ = false;
    return;
  }
  DWORD timeout = 800;
  setsockopt(socket_, SOL_SOCKET, SO_RCVTIMEO,
             reinterpret_cast<const char*>(&timeout), sizeof(timeout));
  listener_thread_ = std::thread(&GroupRosterService::Listen, this);
}

void GroupRosterService::Stop() {
  running_ = false;
  if (socket_ != INVALID_SOCKET) {
    closesocket(socket_);
    socket_ = INVALID_SOCKET;
  }
  if (listener_thread_.joinable() &&
      listener_thread_.get_id() != std::this_thread::get_id()) {
    listener_thread_.join();
  }
  std::lock_guard<std::mutex> lock(mutex_);
  peers_.clear();
}

void GroupRosterService::UpdateContext(const std::string& group_id,
                                       bool group_owner) {
  std::lock_guard<std::mutex> lock(mutex_);
  if (group_id_ != group_id) peers_.clear();
  group_id_ = group_id;
  group_owner_ = group_owner;
}

void GroupRosterService::SetStreamingPeers(
    const std::set<std::string>& addresses) {
  std::lock_guard<std::mutex> lock(mutex_);
  streaming_peers_ = addresses;
}

void GroupRosterService::SetStreamRequestHandler(StreamRequestHandler handler) {
  std::lock_guard<std::mutex> lock(mutex_);
  stream_request_handler_ = std::move(handler);
}

std::vector<GroupRosterDevice> GroupRosterService::Discover(
    const std::string& group_id, bool group_owner, int timeout_ms) {
  UpdateContext(group_id, group_owner);
  Start();
  Send(ProbeJson());
  Sleep(180);
  Send(ProbeJson());
  Sleep(std::max(timeout_ms - 180, 0));
  std::vector<GroupRosterDevice> result;
  result.push_back(SelfDevice());
  const auto cutoff = NowMs() - kPeerTtlMs;
  std::lock_guard<std::mutex> lock(mutex_);
  for (auto it = peers_.begin(); it != peers_.end();) {
    if (it->second.last_seen_ms < cutoff || (group_id_ == kLanContext && !IsLanAddress(it->second.device.address))) {
      it = peers_.erase(it);
    } else {
      auto device = it->second.device;
      device.streaming = streaming_peers_.count(device.address) != 0;
      device.streaming_anywhere = !it->second.streaming_peers.empty();
      device.streaming_peer_count =
          static_cast<int>(it->second.streaming_peers.size());
      result.push_back(std::move(device));
      ++it;
    }
  }
  std::sort(result.begin() + 1, result.end(), [](const auto& a, const auto& b) {
    if (a.device_type != b.device_type) return a.device_type < b.device_type;
    return a.name < b.name;
  });
  return result;
}

bool GroupRosterService::RequestStream(const std::string& address,
                                       const std::string& target_device_id,
                                       bool start) {
  std::string group;
  {
    std::lock_guard<std::mutex> lock(mutex_);
    group = group_id_;
  }
  if (group.empty() || address.empty() || target_device_id.empty() ||
      !HasDevice(address, target_device_id)) return false;
  std::ostringstream json;
  json << "{\"protocol\":\"" << kProtocol << "\",\"type\":\"stream\""
       << ",\"groupId\":\"" << Escape(group) << "\",\"deviceId\":\""
       << Escape(device_id_) << "\",\"targetDeviceId\":\""
       << Escape(target_device_id) << "\",\"start\":"
       << (start ? "true" : "false") << "}";
  sockaddr_in target{};
  target.sin_family = AF_INET;
  target.sin_port = htons(kPort);
  if (inet_pton(AF_INET, address.c_str(), &target.sin_addr) != 1) return false;
  Send(json.str(), &target);
  Send(json.str(), &target);
  return true;
}

bool GroupRosterService::HasDevice(const std::string& address,
                                   const std::string& device_id) const {
  std::lock_guard<std::mutex> lock(mutex_);
  if (group_id_ == kLanContext && !IsLanAddress(address)) return false;
  const auto found = peers_.find(device_id);
  return found != peers_.end() && found->second.device.address == address &&
         NowMs() - found->second.last_seen_ms <= kPeerTtlMs;
}

void GroupRosterService::Listen() {
  char buffer[8192];
  unsigned long long next_presence = 0;
  while (running_) {
    if (NowMs() >= next_presence) {
      Send(ProbeJson());
      Send(PresenceJson());
      next_presence = NowMs() + 2000;
    }
    sockaddr_in source{};
    int source_length = sizeof(source);
    const int length = recvfrom(socket_, buffer, sizeof(buffer), 0,
                                reinterpret_cast<sockaddr*>(&source),
                                &source_length);
    if (length > 0) Handle(buffer, length, source);
  }
}

void GroupRosterService::Handle(const char* data, int length,
                                const sockaddr_in& source) {
  const std::string json(data, length);
  if (JsonString(json, "protocol") != kProtocol) return;
  std::string current_group;
  {
    std::lock_guard<std::mutex> lock(mutex_);
    current_group = group_id_;
  }
  if (current_group.empty() || JsonString(json, "groupId") != current_group) return;
  if (current_group == kLanContext && !IsLanAddress(source)) return;
  const std::string type = JsonString(json, "type");
  if (type == "probe") {
    Send(PresenceJson(), &source);
    return;
  }
  if (type == "presence") {
    const std::string remote_id = JsonString(json, "deviceId");
    if (remote_id.empty() || remote_id == device_id_) return;
    GroupRosterDevice device;
    device.device_id = remote_id;
    device.name = JsonString(json, "name");
    // Use the address that delivered the roster packet. The advertised
    // address can be from the sender's router Wi-Fi interface and therefore be
    // unreachable inside this Wi-Fi Direct group.
    device.address = AddressText(source);
    device.device_type = JsonString(json, "deviceType");
    device.group_owner = JsonBool(json, "groupOwner");
    device.can_send_camera = JsonBool(json, "canSendCamera");
    device.can_receive_camera = JsonBool(json, "canReceiveCamera");
    device.camera_ready = JsonBool(json, "cameraReady");
    {
      std::lock_guard<std::mutex> lock(mutex_);
      peers_[remote_id] = {device, NowMs(), JsonStringArray(json, "streamingPeers"), false};
    }
    return;
  }
  if (type == "stream" && JsonString(json, "targetDeviceId") == device_id_) {
    StreamRequestHandler handler;
    {
      std::lock_guard<std::mutex> lock(mutex_);
      handler = stream_request_handler_;
    }
    if (handler && HasDevice(AddressText(source), JsonString(json, "deviceId"))) handler(AddressText(source), false);
  }
}

void GroupRosterService::Send(const std::string& payload,
                              const sockaddr_in* target) {
  if (socket_ == INVALID_SOCKET || payload.empty()) return;
  std::vector<sockaddr_in> destinations;
  if (target) {
    destinations.push_back(*target);
  } else {
    sockaddr_in global{};
    global.sin_family = AF_INET;
    global.sin_port = htons(kPort);
    global.sin_addr.s_addr = INADDR_BROADCAST;
    bool lan;
    { std::lock_guard<std::mutex> lock(mutex_); lan = group_id_ == kLanContext; }
    if (!lan) destinations.push_back(global);

    ULONG bytes = 16 * 1024;
    std::vector<unsigned char> storage(bytes);
    auto* adapters =
        reinterpret_cast<IP_ADAPTER_ADDRESSES*>(storage.data());
    if (GetAdaptersAddresses(AF_INET, GAA_FLAG_SKIP_ANYCAST |
                                          GAA_FLAG_SKIP_MULTICAST |
                                          GAA_FLAG_SKIP_DNS_SERVER,
                             nullptr, adapters, &bytes) ==
        ERROR_BUFFER_OVERFLOW) {
      storage.resize(bytes);
      adapters = reinterpret_cast<IP_ADAPTER_ADDRESSES*>(storage.data());
    }
    if (GetAdaptersAddresses(AF_INET, GAA_FLAG_SKIP_ANYCAST |
                                          GAA_FLAG_SKIP_MULTICAST |
                                          GAA_FLAG_SKIP_DNS_SERVER,
                             nullptr, adapters, &bytes) == NO_ERROR) {
      for (auto* adapter = adapters; adapter; adapter = adapter->Next) {
        if (adapter->OperStatus != IfOperStatusUp ||
            adapter->IfType == IF_TYPE_SOFTWARE_LOOPBACK || (lan && !LanAdapter(adapter))) continue;
        for (auto* unicast = adapter->FirstUnicastAddress; unicast;
             unicast = unicast->Next) {
          if (!unicast->Address.lpSockaddr ||
              unicast->Address.lpSockaddr->sa_family != AF_INET ||
              unicast->OnLinkPrefixLength > 32) continue;
          const auto* local = reinterpret_cast<const sockaddr_in*>(
              unicast->Address.lpSockaddr);
          const unsigned long host = ntohl(local->sin_addr.s_addr);
          const unsigned long mask = unicast->OnLinkPrefixLength == 0
              ? 0
              : 0xffffffffUL << (32 - unicast->OnLinkPrefixLength);
          sockaddr_in subnet{};
          subnet.sin_family = AF_INET;
          subnet.sin_port = htons(kPort);
          subnet.sin_addr.s_addr = htonl(host | ~mask);
          destinations.push_back(subnet);
        }
      }
    }
  }
  for (const auto& destination : destinations) {
    sendto(socket_, payload.data(), static_cast<int>(payload.size()), 0,
           reinterpret_cast<const sockaddr*>(&destination), sizeof(destination));
  }
}

std::string GroupRosterService::ProbeJson() const {
  std::lock_guard<std::mutex> lock(mutex_);
  return "{\"protocol\":\"" + std::string(kProtocol) +
         "\",\"type\":\"probe\",\"groupId\":\"" + Escape(group_id_) +
         "\",\"deviceId\":\"" + Escape(device_id_) + "\"}";
}

std::string GroupRosterService::PresenceJson() const {
  std::lock_guard<std::mutex> lock(mutex_);
  std::ostringstream peers;
  bool first = true;
  for (const auto& address : streaming_peers_) {
    if (!first) peers << ',';
    first = false;
    peers << '"' << Escape(address) << '"';
  }
  std::ostringstream json;
  json << "{\"protocol\":\"" << kProtocol << "\",\"type\":\"presence\""
       << ",\"groupId\":\"" << Escape(group_id_) << "\",\"deviceId\":\""
       << Escape(device_id_) << "\",\"name\":\"" << Escape(ComputerName())
       << "\",\"address\":\"\",\"deviceType\":\"pc\",\"groupOwner\":"
       << (group_owner_ ? "true" : "false")
       << ",\"canSendCamera\":false,\"canReceiveCamera\":true"
       << ",\"streamingPeers\":[" << peers.str() << "]}";
  return json.str();
}

GroupRosterDevice GroupRosterService::SelfDevice() const {
  std::lock_guard<std::mutex> lock(mutex_);
  GroupRosterDevice device;
  device.device_id = device_id_;
  device.name = ComputerName();
  device.device_type = "pc";
  device.group_owner = group_owner_;
  device.can_receive_camera = true;
  device.streaming = !streaming_peers_.empty();
  device.streaming_anywhere = device.streaming;
  device.streaming_peer_count = static_cast<int>(streaming_peers_.size());
  device.self = true;
  return device;
}
