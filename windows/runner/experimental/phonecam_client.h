#ifndef RUNNER_EXPERIMENTAL_PHONECAM_CLIENT_H_
#define RUNNER_EXPERIMENTAL_PHONECAM_CLIENT_H_

#ifndef WIN32_LEAN_AND_MEAN
#define WIN32_LEAN_AND_MEAN
#endif
#include <winsock2.h>
#include <windows.h>

#include <atomic>
#include <condition_variable>
#include <cstdint>
#include <deque>
#include <functional>
#include <memory>
#include <mutex>
#include <string>
#include <thread>
#include <vector>

struct ExperimentalPhoneCamCamera {
  std::string id;
  std::string name;
  std::string facing;
  std::vector<std::string> profiles;
};

struct ExperimentalPhoneCamDecoder {
  std::string id;
  std::string name;
  bool hardware = true;
};

struct ExperimentalPhoneCamDevice {
  std::string name;
  std::string address;
  std::string status;
};

struct ExperimentalPhoneCamState {
  bool connected = false;
  std::string status = "Ready";
  std::string address = "—";
  std::string camera_id;
  std::uint64_t frames = 0;
  int kbps = 0;
  int width = 1920;
  int height = 1080;
  int fps = 30;
  bool settings_applying = false;
  std::string settings_notice;
  int bitrate = 6000000;
  std::string orientation = "landscape";
  bool mirror = false;
  bool wifi_direct_support_known = false;
  bool wifi_direct_supported = false;
  bool wifi_direct_active = false;
  std::string wifi_direct_status = "Wi-Fi Direct inactive";
  std::string wifi_direct_ssid;
  std::string wifi_direct_passphrase;
};

class ExperimentalPhoneCamClient {
 public:
  ExperimentalPhoneCamClient();
  ~ExperimentalPhoneCamClient();

  ExperimentalPhoneCamClient(const ExperimentalPhoneCamClient&) = delete;
  ExperimentalPhoneCamClient& operator=(const ExperimentalPhoneCamClient&) = delete;

  bool Connect(const std::string& mode,
               const std::string& host,
               int control_port,
               int video_port,
               int width,
               int height,
               int fps,
               int bitrate,
               const std::string& orientation,
               bool mirror,
               const std::string& decoder_id,
               const std::string& wifi_direct_role,
               const std::string& wifi_direct_ssid,
               const std::string& wifi_direct_passphrase,
               std::string* message);
  void Disconnect();

  ExperimentalPhoneCamState GetState();
  std::vector<ExperimentalPhoneCamCamera> ListCameras();
  std::vector<ExperimentalPhoneCamDecoder> ListDecoders();
  std::vector<ExperimentalPhoneCamDevice> DiscoverPhones(int timeout_ms = 1800);
  bool SetCamera(const std::string& camera_id, std::string* error);
  bool SetFocusMode(const std::string& mode, std::string* error);
  bool TapFocus(double x, double y, std::string* error);
  bool ConfigureStream(int width,
                       int height,
                       int fps,
                       int bitrate,
                       const std::string& orientation,
                       bool mirror,
                       std::string* error);
  bool StartWifiDirectHost(std::string* message);
  void StopWifiDirectHost();
  bool JoinWifiDirectGroup(const std::string& ssid,
                           const std::string& passphrase,
                           std::string* error);
  bool LeaveWifiDirectGroup(const std::string& ssid, std::string* message);
  void SetPublishFrames(bool enabled) { publish_frames_ = enabled; }
  bool IsConnected() const { return connected_.load(); }
  bool IsDisconnecting() const { return disconnecting_.load(); }

 private:
  bool ConnectControl(const std::string& host, int port, std::string* error);
  bool SendCommand(const std::string& json,
                   std::string* response,
                   std::string* error);
  bool ValidateVideoSession(std::string* error);
  void EndVideoSession(const std::string& reason);
  void VideoLoop(std::string host, int port);
  void CloseSocket(SOCKET* socket);
  void SetStatus(const std::string& status);
  bool SetupAdbForwarding(std::string* error);
  void RemoveAdbForwarding();
  bool DiscoverPhone(std::string* host, std::string* error);
  bool ConnectWifiDirect(const std::string& ssid,
                         const std::string& passphrase,
                         std::string* error);
  void RefreshWifiDirectHostState();

  WSADATA winsock_data_{};
  bool winsock_ready_ = false;
  std::atomic<bool> stop_{false};
  std::atomic<bool> connected_{false};
  std::atomic<bool> disconnecting_{false};
  std::atomic<bool> publish_frames_{true};
  std::atomic<std::uint64_t> frames_{0};
  std::atomic<std::uint64_t> bytes_{0};
  ULONGLONG rate_start_ms_ = 0;

  std::mutex state_mutex_;
  std::string status_ = "Ready";
  std::string address_ = "—";
  std::string camera_id_;
  std::string service_id_;
  std::vector<ExperimentalPhoneCamCamera> cameras_;
  std::string mode_;
  std::string decoder_id_ = "auto";
  int requested_width_ = 1920;
  int requested_height_ = 1080;
  int requested_fps_ = 30;
  bool settings_applying_ = false;
  std::string settings_notice_;
  int requested_bitrate_ = 6000000;
  std::string requested_orientation_ = "landscape";
  bool requested_mirror_ = false;
  int control_port_ = 27183;
  int video_port_ = 27184;

  std::mutex lifecycle_mutex_;
  std::mutex discovery_mutex_;

  std::mutex control_mutex_;
  SOCKET control_socket_ = INVALID_SOCKET;

  std::mutex video_socket_mutex_;
  SOCKET video_socket_ = INVALID_SOCKET;
  std::thread video_thread_;

  // The decoder itself is owned by its COM/MTA worker. Disconnect only calls
  // this short cancellation hook; creation, draining and destruction remain
  // on the worker that owns the Media Foundation transform.
  std::mutex decoder_cancel_mutex_;
  std::function<void()> decoder_cancel_;

  std::mutex wifi_direct_mutex_;
  HANDLE wifi_direct_process_ = nullptr;
  std::wstring wifi_direct_state_file_;
  std::wstring wifi_direct_stop_file_;
  ULONGLONG wifi_direct_start_ms_ = 0;
  std::uint64_t wifi_direct_launch_id_ = 0;
  bool wifi_direct_starting_ = false;
  bool wifi_direct_support_known_ = false;
  bool wifi_direct_supported_ = false;
  bool wifi_direct_active_ = false;
  std::string wifi_direct_status_ = "Wi-Fi Direct inactive";
  std::string wifi_direct_ssid_;
  std::string wifi_direct_passphrase_;
};

bool ExperimentalLaunchPhoneCamVirtualCameraHost();

#endif  // RUNNER_EXPERIMENTAL_PHONECAM_CLIENT_H_
