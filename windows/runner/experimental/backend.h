#pragma once
#include <winsock2.h>
#include <flutter/method_channel.h>
#include <flutter/standard_method_codec.h>
#include <memory>
#include <map>
#include <mutex>
#include <set>
#include <string>
#include "phonecam_client.h"
#include "group_roster.h"

class ExperimentalBackend {
 public:
  ExperimentalBackend();
  ~ExperimentalBackend();
  void Shutdown();
  struct GroupSessionConfig {
    int control_port = 27183;
    int video_port = 27184;
    int width = 1920;
    int height = 1080;
    int fps = 30;
    int bitrate = 6000000;
    std::string orientation = "landscape";
    bool mirror = false;
    std::string decoder_id = "auto";
    std::string wifi_direct_role = "pcHost";
    std::string wifi_direct_ssid;
    std::string wifi_direct_passphrase;
  };

  void HandlePhoneCamMethod(
      const flutter::MethodCall<flutter::EncodableValue>& call,
      std::unique_ptr<flutter::MethodResult<flutter::EncodableValue>> result);
  bool ConnectGroupSession(const std::string& address,
                           const GroupSessionConfig& config,
                           std::string* message);
  void DisconnectGroupSession(const std::string& address);
  void DisconnectAllGroupSessions();
  void SelectGroupSession(const std::string& address);
  void RefreshRosterStreamingPeers();
  std::shared_ptr<ExperimentalPhoneCamClient> CurrentPhoneClient();


 private:
  std::mutex operation_mutex_;
  bool shutting_down_ = false;
  std::shared_ptr<ExperimentalPhoneCamClient> phonecam_client_;
  GroupRosterService group_roster_;
  std::mutex group_sessions_mutex_;
  std::map<std::string, std::shared_ptr<ExperimentalPhoneCamClient>> group_sessions_;
  std::string selected_group_session_;
  GroupSessionConfig group_session_config_;
};
