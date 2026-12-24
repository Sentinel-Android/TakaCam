#ifndef RUNNER_GROUP_ROSTER_H_
#define RUNNER_GROUP_ROSTER_H_

#include <winsock2.h>
#include <ws2tcpip.h>

#include <atomic>
#include <functional>
#include <map>
#include <mutex>
#include <set>
#include <string>
#include <thread>
#include <vector>

struct GroupRosterDevice {
  std::string device_id;
  std::string name;
  std::string address;
  std::string device_type;
  bool group_owner = false;
  bool can_send_camera = false;
  bool can_receive_camera = false;
  bool camera_ready = false;
  bool streaming = false;
  bool streaming_anywhere = false;
  int streaming_peer_count = 0;
  bool self = false;
};

// Discovers PhoneCam applications already attached to the same Wi-Fi Direct
// group. This never joins or removes a Wi-Fi Direct group.
class GroupRosterService {
 public:
  using StreamRequestHandler =
      std::function<void(const std::string& address, bool start)>;

  GroupRosterService();
  ~GroupRosterService();
  GroupRosterService(const GroupRosterService&) = delete;
  GroupRosterService& operator=(const GroupRosterService&) = delete;

  void Start();
  void Stop();
  void UpdateContext(const std::string& group_id, bool group_owner);
  void SetStreamingPeers(const std::set<std::string>& addresses);
  void SetStreamRequestHandler(StreamRequestHandler handler);
  std::vector<GroupRosterDevice> Discover(const std::string& group_id,
                                          bool group_owner,
                                          int timeout_ms = 650);
  bool RequestStream(const std::string& address,
                     const std::string& target_device_id,
                     bool start);
  bool HasDevice(const std::string& address,
                 const std::string& device_id) const;
  const std::string& device_id() const { return device_id_; }

 private:
  struct Peer {
    GroupRosterDevice device;
    unsigned long long last_seen_ms = 0;
    std::set<std::string> streaming_peers;
    bool requested_for_self = false;
  };

  void Listen();
  void Handle(const char* data, int length, const sockaddr_in& source);
  void Send(const std::string& payload, const sockaddr_in* target = nullptr);
  std::string ProbeJson() const;
  std::string PresenceJson() const;
  GroupRosterDevice SelfDevice() const;

  WSADATA winsock_data_{};
  bool winsock_ready_ = false;
  std::atomic<bool> running_{false};
  SOCKET socket_ = INVALID_SOCKET;
  std::thread listener_thread_;
  std::string device_id_;
  mutable std::mutex mutex_;
  std::string group_id_;
  bool group_owner_ = false;
  std::map<std::string, Peer> peers_;
  std::set<std::string> streaming_peers_;
  StreamRequestHandler stream_request_handler_;
};

#endif  // RUNNER_GROUP_ROSTER_H_
