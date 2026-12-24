#include "../video_session_policy.h"
#include "phonecam_client.h"
#include "../video_header_policy.h"

#include "../pipeline_timing.h"
#include "../nv12_transform.h"

#include <ws2tcpip.h>
#include <shellapi.h>
#include <strmif.h>
#include <codecapi.h>
#include <d3d10.h>
#include <d3d11.h>
#include <dxgi1_2.h>
#include <iphlpapi.h>
#include <mfapi.h>
#include <mferror.h>
#include <mfidl.h>
#include <mfobjects.h>
#include <mftransform.h>
#include <wlanapi.h>

#include <algorithm>
#include <array>
#include <cctype>
#include <chrono>
#include <cmath>
#include <cstring>
#include <cstdlib>
#include <iomanip>
#include <iterator>
#include <limits>
#include <map>
#include <memory>
#include <sstream>
#include <string_view>
#include <utility>

// MFTEnum2 and its adapter filter are present on every supported PhoneCam
// target (Windows 11), but older mingw-w64 SDK headers omit their declarations.
// Keep the declarations local while linking to the system mfplat import.
extern "C" HRESULT WINAPI MFTEnum2(
    GUID guidCategory,
    UINT32 flags,
    const MFT_REGISTER_TYPE_INFO* input_type,
    const MFT_REGISTER_TYPE_INFO* output_type,
    IMFAttributes* attributes,
    IMFActivate*** activates,
    UINT32* count);

namespace {

using ::phonecam::PipelineCounter;
using ::phonecam::PipelineMetric;
using ::phonecam::PipelineTiming;
using ::phonecam::PipelineTimer;
using ::phonecam::PipelineNowUs;

constexpr GUID kMftEnumAdapterLuid = {
    0x1d39518c, 0xe220, 0x4da8,
    {0xa0, 0x7f, 0xba, 0x17, 0x25, 0x52, 0xd6, 0xb1}};

// Windows' inbox H.264 decoder supports DXVA/D3D11 acceleration when it is
// given an IMFDXGIDeviceManager. It is commonly the hardware decode entry
// point on hybrid Intel/NVIDIA laptops even when the display driver does not
// register a separate adapter-filtered hardware MFT.
constexpr GUID kClsidMicrosoftH264Decoder = {
    0x62ce7e72, 0x4c71, 0x4d20,
    {0xb1, 0x5d, 0x45, 0x28, 0x31, 0xa8, 0x7d, 0x9d}};

constexpr std::uint32_t kStreamMagic = 0x50434c31;
constexpr int kStreamVersion = 3;
constexpr std::uint32_t kSharedMagic = 0x50434d32;
constexpr std::uint32_t kSharedVersion = 2;
constexpr DWORD kMaxNv12Size = 3840 * 2160 * 3 / 2;
constexpr int kDiscoveryPort = 27182;
constexpr ULONGLONG kWifiDirectHostTimeoutMs = 20000;
constexpr char kDiscoveryRequest[] = "PCL_DISCOVER_V2";
constexpr wchar_t kSharedMemoryName[] = L"Global\\PhoneCamLink_SharedMem";
constexpr wchar_t kMutexName[] = L"Global\\PhoneCamLink_Mutex";

template <typename T>
void SafeRelease(T** value) {
  if (value && *value) {
    (*value)->Release();
    *value = nullptr;
  }
}

std::wstring ExecutableDirectory();

std::mutex& DecoderTraceMutex() {
  static std::mutex mutex;
  return mutex;
}

std::wstring DecoderTracePath() {
  std::array<wchar_t, 32768> local_app_data{};
  const DWORD length = GetEnvironmentVariableW(
      L"LOCALAPPDATA", local_app_data.data(),
      static_cast<DWORD>(local_app_data.size()));
  std::wstring directory = length && length < local_app_data.size()
      ? std::wstring(local_app_data.data(), length)
      : ExecutableDirectory();
  directory += L"\\PhoneCam Link";
  CreateDirectoryW(directory.c_str(), nullptr);
  return directory + L"\\decoder.log";
}

std::string HResultText(HRESULT value) {
  std::ostringstream stream;
  stream << "0x" << std::uppercase << std::hex
         << static_cast<std::uint32_t>(value);
  return stream.str();
}

void DecoderTrace(const std::string& message) {
  std::lock_guard<std::mutex> lock(DecoderTraceMutex());
  const std::wstring path = DecoderTracePath();
  HANDLE file = CreateFileW(
      path.c_str(), FILE_APPEND_DATA, FILE_SHARE_READ | FILE_SHARE_WRITE,
      nullptr, OPEN_ALWAYS, FILE_ATTRIBUTE_NORMAL, nullptr);
  if (file == INVALID_HANDLE_VALUE) return;
  SYSTEMTIME now{};
  GetLocalTime(&now);
  std::ostringstream line;
  line << std::setfill('0') << std::setw(2) << now.wHour << ':'
       << std::setw(2) << now.wMinute << ':' << std::setw(2) << now.wSecond
       << '.' << std::setw(3) << now.wMilliseconds << " ["
       << GetCurrentThreadId() << "] " << message << "\r\n";
  const std::string bytes = line.str();
  DWORD written = 0;
  WriteFile(file, bytes.data(), static_cast<DWORD>(bytes.size()), &written,
            nullptr);
  CloseHandle(file);
  OutputDebugStringA(bytes.c_str());
}

void ReportPipeline(PipelineTiming& timing, bool final = false) {
  const std::string report = timing.Report(PipelineNowUs(), final);
  if (!report.empty()) DecoderTrace(report);
}

HRESULT EnumerateHardwareH264Decoders(const LUID& adapter_luid,
                                      IMFActivate*** activates,
                                      UINT32* count) {
  if (!activates || !count) return E_POINTER;
  *activates = nullptr;
  *count = 0;
  IMFAttributes* attributes = nullptr;
  HRESULT hr = MFCreateAttributes(&attributes, 1);
  if (SUCCEEDED(hr)) {
    hr = attributes->SetBlob(
        kMftEnumAdapterLuid,
        reinterpret_cast<const UINT8*>(&adapter_luid), sizeof(adapter_luid));
  }
  MFT_REGISTER_TYPE_INFO input_info{MFMediaType_Video, MFVideoFormat_H264};
  if (SUCCEEDED(hr)) {
    // Follow Microsoft's adapter-specific decoder enumeration contract. The
    // Keep the output unconstrained here. Vendor proxy MFTs may not advertise
    // NV12 until after activation and D3D-manager assignment.
    hr = MFTEnum2(
        MFT_CATEGORY_VIDEO_DECODER,
        MFT_ENUM_FLAG_HARDWARE | MFT_ENUM_FLAG_SYNCMFT |
            MFT_ENUM_FLAG_ASYNCMFT | MFT_ENUM_FLAG_LOCALMFT |
            MFT_ENUM_FLAG_SORTANDFILTER,
        &input_info, nullptr, attributes, activates, count);
  }
  SafeRelease(&attributes);
  return hr;
}

std::wstring ExecutableDirectory() {
  std::array<wchar_t, 32768> path{};
  DWORD length = GetModuleFileNameW(nullptr, path.data(),
                                   static_cast<DWORD>(path.size()));
  if (!length || length >= path.size()) return L".";
  std::wstring result(path.data(), length);
  const std::size_t slash = result.find_last_of(L"\\/");
  return slash == std::wstring::npos ? L"." : result.substr(0, slash);
}

std::wstring PhoneCamRuntimeDirectory() {
  std::array<wchar_t, 32768> local_app_data{};
  const DWORD length = GetEnvironmentVariableW(
      L"LOCALAPPDATA", local_app_data.data(),
      static_cast<DWORD>(local_app_data.size()));
  std::wstring directory = length && length < local_app_data.size()
      ? std::wstring(local_app_data.data(), length)
      : ExecutableDirectory();
  directory += L"\\PhoneCam Link";
  CreateDirectoryW(directory.c_str(), nullptr);
  return directory;
}

std::map<std::string, std::string> ReadKeyValueFile(
    const std::wstring& path) {
  std::map<std::string, std::string> values;
  HANDLE file = CreateFileW(path.c_str(), GENERIC_READ,
                            FILE_SHARE_READ | FILE_SHARE_WRITE | FILE_SHARE_DELETE,
                            nullptr, OPEN_EXISTING, FILE_ATTRIBUTE_NORMAL, nullptr);
  if (file == INVALID_HANDLE_VALUE) return values;
  const DWORD size = GetFileSize(file, nullptr);
  if (size == INVALID_FILE_SIZE || size > 64 * 1024) {
    CloseHandle(file);
    return values;
  }
  std::string bytes(size, '\0');
  DWORD read = 0;
  const bool ok = size == 0 ||
      ReadFile(file, bytes.data(), size, &read, nullptr) != FALSE;
  CloseHandle(file);
  if (!ok) return values;
  bytes.resize(read);
  if (bytes.rfind("\xef\xbb\xbf", 0) == 0) bytes.erase(0, 3);
  std::istringstream lines(bytes);
  std::string line;
  while (std::getline(lines, line)) {
    if (!line.empty() && line.back() == '\r') line.pop_back();
    const std::size_t separator = line.find('=');
    if (separator != std::string::npos) {
      values[line.substr(0, separator)] = line.substr(separator + 1);
    }
  }
  return values;
}

bool CreateSignalFile(const std::wstring& path) {
  HANDLE file = CreateFileW(path.c_str(), GENERIC_WRITE,
                            FILE_SHARE_READ | FILE_SHARE_WRITE,
                            nullptr, CREATE_ALWAYS, FILE_ATTRIBUTE_NORMAL,
                            nullptr);
  if (file == INVALID_HANDLE_VALUE) return false;
  CloseHandle(file);
  return true;
}

bool RunHiddenProcess(const std::wstring& executable,
                      const std::wstring& arguments,
                      DWORD timeout_ms) {
  std::wstring command = L"\"" + executable + L"\" " + arguments;
  STARTUPINFOW startup{};
  startup.cb = sizeof(startup);
  PROCESS_INFORMATION process{};
  BOOL created = CreateProcessW(
      executable.c_str(), command.data(), nullptr, nullptr, FALSE,
      CREATE_NO_WINDOW | CREATE_UNICODE_ENVIRONMENT, nullptr,
      ExecutableDirectory().c_str(), &startup, &process);
  if (!created) return false;

  DWORD wait = WaitForSingleObject(process.hProcess, timeout_ms);
  if (wait == WAIT_TIMEOUT) {
    TerminateProcess(process.hProcess, 124);
    WaitForSingleObject(process.hProcess, 1000);
  }
  DWORD exit_code = 1;
  GetExitCodeProcess(process.hProcess, &exit_code);
  CloseHandle(process.hThread);
  CloseHandle(process.hProcess);
  return wait == WAIT_OBJECT_0 && exit_code == 0;
}

bool SetSocketBlocking(SOCKET socket, bool blocking) {
  u_long value = blocking ? 0 : 1;
  return ioctlsocket(socket, FIONBIO, &value) == 0;
}

SOCKET CreateConnectedSocket(const std::string& host,
                             int port,
                             int timeout_ms,
                             std::string* error) {
  addrinfo hints{};
  hints.ai_family = AF_UNSPEC;
  hints.ai_socktype = SOCK_STREAM;
  hints.ai_protocol = IPPROTO_TCP;
  addrinfo* addresses = nullptr;
  const std::string service = std::to_string(port);
  int lookup = getaddrinfo(host.c_str(), service.c_str(), &hints, &addresses);
  if (lookup != 0) {
    if (error) *error = "Could not resolve phone address";
    return INVALID_SOCKET;
  }

  SOCKET connected = INVALID_SOCKET;
  for (addrinfo* address = addresses; address; address = address->ai_next) {
    SOCKET candidate = socket(address->ai_family, address->ai_socktype,
                              address->ai_protocol);
    if (candidate == INVALID_SOCKET) continue;
    SetSocketBlocking(candidate, false);
    int result = connect(candidate, address->ai_addr,
                         static_cast<int>(address->ai_addrlen));
    if (result == SOCKET_ERROR && WSAGetLastError() == WSAEWOULDBLOCK) {
      fd_set writable;
      FD_ZERO(&writable);
      FD_SET(candidate, &writable);
      timeval timeout{timeout_ms / 1000, (timeout_ms % 1000) * 1000};
      result = select(0, nullptr, &writable, nullptr, &timeout);
      if (result > 0) {
        int socket_error = 0;
        int size = sizeof(socket_error);
        getsockopt(candidate, SOL_SOCKET, SO_ERROR,
                   reinterpret_cast<char*>(&socket_error), &size);
        result = socket_error == 0 ? 0 : SOCKET_ERROR;
      } else {
        result = SOCKET_ERROR;
      }
    }
    if (result == 0) {
      SetSocketBlocking(candidate, true);
      DWORD io_timeout = 5000;
      setsockopt(candidate, SOL_SOCKET, SO_RCVTIMEO,
                 reinterpret_cast<const char*>(&io_timeout),
                 sizeof(io_timeout));
      setsockopt(candidate, SOL_SOCKET, SO_SNDTIMEO,
                 reinterpret_cast<const char*>(&io_timeout),
                 sizeof(io_timeout));
      BOOL no_delay = TRUE;
      setsockopt(candidate, IPPROTO_TCP, TCP_NODELAY,
                 reinterpret_cast<const char*>(&no_delay), sizeof(no_delay));
      connected = candidate;
      break;
    }
    closesocket(candidate);
  }
  freeaddrinfo(addresses);
  if (connected == INVALID_SOCKET && error) {
    *error = "Connection timed out. Check the phone address and transport.";
  }
  return connected;
}

bool SendAll(SOCKET socket, const void* source, std::size_t size) {
  const char* data = static_cast<const char*>(source);
  while (size > 0) {
    int sent = send(socket, data,
                    static_cast<int>(std::min<std::size_t>(size, INT_MAX)), 0);
    if (sent <= 0) return false;
    data += sent;
    size -= static_cast<std::size_t>(sent);
  }
  return true;
}

bool ReadExact(SOCKET socket, void* destination, std::size_t size) {
  char* data = static_cast<char*>(destination);
  while (size > 0) {
    int received = recv(socket, data,
                        static_cast<int>(std::min<std::size_t>(size, INT_MAX)),
                        0);
    if (received <= 0) return false;
    data += received;
    size -= static_cast<std::size_t>(received);
  }
  return true;
}

bool ReadLine(SOCKET socket, std::string* line) {
  if (!line) return false;
  line->clear();
  while (line->size() < 1024 * 1024) {
    char character = 0;
    int received = recv(socket, &character, 1, 0);
    if (received != 1) return false;
    if (character == '\n') return true;
    if (character != '\r') line->push_back(character);
  }
  return false;
}

bool ReadBigEndian32(SOCKET socket, std::uint32_t* value) {
  std::array<unsigned char, 4> bytes{};
  if (!ReadExact(socket, bytes.data(), bytes.size())) return false;
  *value = (static_cast<std::uint32_t>(bytes[0]) << 24) |
           (static_cast<std::uint32_t>(bytes[1]) << 16) |
           (static_cast<std::uint32_t>(bytes[2]) << 8) |
           static_cast<std::uint32_t>(bytes[3]);
  return true;
}

bool ReadBigEndian64(SOCKET socket, std::uint64_t* value) {
  std::array<unsigned char, 8> bytes{};
  if (!ReadExact(socket, bytes.data(), bytes.size())) return false;
  std::uint64_t result = 0;
  for (unsigned char byte : bytes) result = (result << 8) | byte;
  *value = result;
  return true;
}

void AppendUtf8(std::string* output, unsigned int codepoint) {
  if (codepoint <= 0x7f) {
    output->push_back(static_cast<char>(codepoint));
  } else if (codepoint <= 0x7ff) {
    output->push_back(static_cast<char>(0xc0 | (codepoint >> 6)));
    output->push_back(static_cast<char>(0x80 | (codepoint & 0x3f)));
  } else {
    output->push_back(static_cast<char>(0xe0 | (codepoint >> 12)));
    output->push_back(static_cast<char>(0x80 | ((codepoint >> 6) & 0x3f)));
    output->push_back(static_cast<char>(0x80 | (codepoint & 0x3f)));
  }
}

std::string ParseJsonString(const std::string& json, std::size_t* position) {
  std::string result;
  if (!position || *position >= json.size() || json[*position] != '"') {
    return result;
  }
  ++*position;
  while (*position < json.size()) {
    char value = json[(*position)++];
    if (value == '"') break;
    if (value != '\\' || *position >= json.size()) {
      result.push_back(value);
      continue;
    }
    char escaped = json[(*position)++];
    switch (escaped) {
      case '"': result.push_back('"'); break;
      case '\\': result.push_back('\\'); break;
      case '/': result.push_back('/'); break;
      case 'b': result.push_back('\b'); break;
      case 'f': result.push_back('\f'); break;
      case 'n': result.push_back('\n'); break;
      case 'r': result.push_back('\r'); break;
      case 't': result.push_back('\t'); break;
      case 'u': {
        if (*position + 4 <= json.size()) {
          unsigned int codepoint = 0;
          bool valid = true;
          for (int i = 0; i < 4; ++i) {
            char digit = json[(*position)++];
            codepoint <<= 4;
            if (digit >= '0' && digit <= '9') codepoint |= digit - '0';
            else if (digit >= 'a' && digit <= 'f') codepoint |= digit - 'a' + 10;
            else if (digit >= 'A' && digit <= 'F') codepoint |= digit - 'A' + 10;
            else valid = false;
          }
          if (valid) AppendUtf8(&result, codepoint);
        }
        break;
      }
      default: result.push_back(escaped); break;
    }
  }
  return result;
}

std::size_t FindJsonValue(const std::string& json, const std::string& key) {
  const std::string needle = "\"" + key + "\"";
  std::size_t position = json.find(needle);
  if (position == std::string::npos) return position;
  position = json.find(':', position + needle.size());
  if (position == std::string::npos) return position;
  do { ++position; } while (position < json.size() &&
                           std::isspace(static_cast<unsigned char>(json[position])));
  return position;
}

std::string JsonString(const std::string& json,
                       const std::string& key,
                       const std::string& fallback = {}) {
  std::size_t position = FindJsonValue(json, key);
  if (position == std::string::npos || position >= json.size() ||
      json[position] != '"') return fallback;
  return ParseJsonString(json, &position);
}

bool JsonBool(const std::string& json, const std::string& key, bool fallback) {
  std::size_t position = FindJsonValue(json, key);
  if (position == std::string::npos) return fallback;
  if (json.compare(position, 4, "true") == 0) return true;
  if (json.compare(position, 5, "false") == 0) return false;
  return fallback;
}

int JsonInt(const std::string& json, const std::string& key, int fallback) {
  std::size_t position = FindJsonValue(json, key);
  if (position == std::string::npos || position >= json.size()) return fallback;
  bool negative = json[position] == '-';
  if (negative) ++position;
  if (position >= json.size() || !std::isdigit(static_cast<unsigned char>(json[position]))) {
    return fallback;
  }
  long long value = 0;
  while (position < json.size() &&
         std::isdigit(static_cast<unsigned char>(json[position]))) {
    value = value * 10 + (json[position++] - '0');
    if (value > std::numeric_limits<int>::max()) return fallback;
  }
  return static_cast<int>(negative ? -value : value);
}

std::vector<std::string> SplitCsv(const std::string& value) {
  std::vector<std::string> result;
  std::size_t start = 0;
  while (start <= value.size()) {
    const std::size_t comma = value.find(',', start);
    const std::size_t end = comma == std::string::npos ? value.size() : comma;
    if (end > start) result.push_back(value.substr(start, end - start));
    if (comma == std::string::npos) break;
    start = comma + 1;
  }
  return result;
}

std::string JsonEscape(const std::string& value) {
  std::string result;
  result.reserve(value.size() + 8);
  for (unsigned char character : value) {
    switch (character) {
      case '"': result += "\\\""; break;
      case '\\': result += "\\\\"; break;
      case '\b': result += "\\b"; break;
      case '\f': result += "\\f"; break;
      case '\n': result += "\\n"; break;
      case '\r': result += "\\r"; break;
      case '\t': result += "\\t"; break;
      default:
        if (character < 0x20) {
          std::ostringstream stream;
          stream << "\\u" << std::hex << std::setw(4) << std::setfill('0')
                 << static_cast<int>(character);
          result += stream.str();
        } else {
          result.push_back(static_cast<char>(character));
        }
    }
  }
  return result;
}

std::wstring Utf8ToWide(const std::string& value) {
  if (value.empty()) return {};
  const int length = MultiByteToWideChar(
      CP_UTF8, 0, value.data(), static_cast<int>(value.size()), nullptr, 0);
  if (length <= 0) return {};
  std::wstring result(static_cast<std::size_t>(length), L'\0');
  MultiByteToWideChar(CP_UTF8, 0, value.data(), static_cast<int>(value.size()),
                      result.data(), length);
  return result;
}

std::string WideToUtf8(const std::wstring& value) {
  if (value.empty()) return {};
  const int length = WideCharToMultiByte(
      CP_UTF8, 0, value.data(), static_cast<int>(value.size()), nullptr, 0,
      nullptr, nullptr);
  if (length <= 0) return {};
  std::string result(static_cast<std::size_t>(length), '\0');
  WideCharToMultiByte(CP_UTF8, 0, value.data(), static_cast<int>(value.size()),
                      result.data(), length, nullptr, nullptr);
  return result;
}

std::string WindowsDeviceName() {
  std::array<wchar_t, MAX_COMPUTERNAME_LENGTH + 1> name{};
  DWORD length = static_cast<DWORD>(name.size());
  if (!GetComputerNameW(name.data(), &length) || length == 0) {
    return "Windows PC";
  }
  return WideToUtf8(std::wstring(name.data(), length));
}

std::wstring XmlEscape(const std::wstring& value) {
  std::wstring result;
  for (wchar_t character : value) {
    switch (character) {
      case L'&': result += L"&amp;"; break;
      case L'<': result += L"&lt;"; break;
      case L'>': result += L"&gt;"; break;
      case L'\"': result += L"&quot;"; break;
      case L'\'': result += L"&apos;"; break;
      default: result.push_back(character); break;
    }
  }
  return result;
}

std::vector<ExperimentalPhoneCamDecoder> EnumerateGpuDecoders() {
  std::vector<ExperimentalPhoneCamDecoder> result;
  IDXGIFactory1* factory = nullptr;
  if (FAILED(CreateDXGIFactory1(IID_PPV_ARGS(&factory)))) return result;
  for (UINT index = 0;; ++index) {
    IDXGIAdapter1* adapter = nullptr;
    if (factory->EnumAdapters1(index, &adapter) == DXGI_ERROR_NOT_FOUND) break;
    DXGI_ADAPTER_DESC1 description{};
    if (SUCCEEDED(adapter->GetDesc1(&description)) &&
        !(description.Flags & DXGI_ADAPTER_FLAG_SOFTWARE)) {
      // The selector represents physical adapters, not the result of one
      // narrowly filtered MFT query. Some vendor drivers expose their decoder
      // only after activation and D3D-manager assignment. Validate
      // the decoder when the user connects and fall back safely if needed.
      ExperimentalPhoneCamDecoder decoder;
      decoder.id = "gpu:" + std::to_string(index);
      decoder.name = WideToUtf8(description.Description) + " · hardware decode";
      decoder.hardware = true;
      result.push_back(std::move(decoder));
    }
    adapter->Release();
  }
  factory->Release();
  return result;
}

std::vector<int> EnumeratePhysicalGpuIndices() {
  std::vector<int> result;
  IDXGIFactory1* factory = nullptr;
  if (FAILED(CreateDXGIFactory1(IID_PPV_ARGS(&factory)))) return result;
  for (UINT index = 0;; ++index) {
    IDXGIAdapter1* adapter = nullptr;
    if (factory->EnumAdapters1(index, &adapter) == DXGI_ERROR_NOT_FOUND) break;
    DXGI_ADAPTER_DESC1 description{};
    if (SUCCEEDED(adapter->GetDesc1(&description)) &&
        !(description.Flags & DXGI_ADAPTER_FLAG_SOFTWARE)) {
      result.push_back(static_cast<int>(index));
    }
    adapter->Release();
  }
  factory->Release();
  return result;
}

std::vector<ExperimentalPhoneCamCamera> ParseCameraList(const std::string& json) {
  std::vector<ExperimentalPhoneCamCamera> cameras;
  std::size_t position = FindJsonValue(json, "cameras");
  if (position == std::string::npos || position >= json.size() ||
      json[position] != '[') return cameras;
  bool in_string = false;
  bool escaped = false;
  int depth = 0;
  std::size_t object_start = std::string::npos;
  for (; position < json.size(); ++position) {
    char value = json[position];
    if (in_string) {
      if (escaped) escaped = false;
      else if (value == '\\') escaped = true;
      else if (value == '"') in_string = false;
      continue;
    }
    if (value == '"') {
      in_string = true;
    } else if (value == '{') {
      if (depth++ == 0) object_start = position;
    } else if (value == '}' && depth > 0) {
      if (--depth == 0 && object_start != std::string::npos) {
        std::string object = json.substr(object_start, position - object_start + 1);
        ExperimentalPhoneCamCamera camera;
        camera.id = JsonString(object, "id");
        camera.name = JsonString(object, "name", camera.id);
        camera.facing = JsonString(object, "facing");
        camera.profiles = SplitCsv(JsonString(object, "profilesCsv"));
        if (!camera.id.empty()) cameras.push_back(std::move(camera));
        object_start = std::string::npos;
      }
    } else if (value == ']' && depth == 0) {
      break;
    }
  }
  return cameras;
}

#pragma pack(push, 1)
struct SharedMemHeader {
  UINT32 magic;
  UINT32 version;
  UINT32 width;
  UINT32 height;
  UINT32 stride;
  UINT32 frame_size;
  UINT32 fps;
  UINT64 frame_index;
  UINT8 data[1];
};
#pragma pack(pop)

class SharedFrameWriter {
 public:
  SharedFrameWriter(PipelineTiming& timing, const std::atomic<bool>* enabled)
      : timing_(timing), enabled_(enabled) {}
  ~SharedFrameWriter() { Close(); }

  bool Write(const BYTE* frame,
             DWORD length,
             UINT32 width,
             UINT32 height,
             UINT32 fps,
             int orientation,
             bool mirror) {
    if (enabled_ && !enabled_->load()) {
      timing_.Count(PipelineCounter::publish_suppressed);
      return true;
    }
    const DWORD expected = width * height * 3 / 2;
    if (!frame || width == 0 || height == 0 || length < expected ||
        expected > kMaxNv12Size || !EnsureOpen()) {
      timing_.Count(PipelineCounter::write_failed);
      return false;
    }
    UINT32 output_width = width;
    UINT32 output_height = height;
    const auto transform_started = PipelineNowUs();
    const BYTE* output_data = frame;
    if (::phonecam::Nv12NeedsTransform(orientation, mirror)) {
      ::phonecam::TransformNv12Into(frame, width, height, orientation, mirror,
                                    transformed_, &output_width, &output_height);
      output_data = transformed_.data();
    }
    timing_.Measure(PipelineMetric::transform_nv12, PipelineNowUs() - transform_started);
    const auto wait_started = PipelineNowUs();
    DWORD wait = WaitForSingleObject(mutex_, 20);
    timing_.Measure(PipelineMetric::mutex_wait, PipelineNowUs() - wait_started);
    if (wait != WAIT_OBJECT_0 && wait != WAIT_ABANDONED) {
      timing_.Count(PipelineCounter::write_failed);
      if (wait == WAIT_TIMEOUT) timing_.Count(PipelineCounter::mutex_timeouts);
      return false;
    }
    const auto copy_started = PipelineNowUs();
    header_->magic = kSharedMagic;
    header_->version = kSharedVersion;
    header_->width = output_width;
    header_->height = output_height;
    header_->stride = output_width;
    header_->frame_size = expected;
    header_->fps = fps;
    std::memcpy(header_->data, output_data, expected);
    MemoryBarrier();
    ++header_->frame_index;
    ReleaseMutex(mutex_);
    const auto published_us = PipelineNowUs();
    timing_.Measure(PipelineMetric::shared_copy, published_us - copy_started);
    timing_.Published(published_us);
    return true;
  }

 private:
  bool EnsureOpen() {
    if (header_ && mutex_) return true;
    Close();
    mapping_ = OpenFileMappingW(FILE_MAP_READ | FILE_MAP_WRITE, FALSE,
                                kSharedMemoryName);
    if (!mapping_) return false;
    header_ = static_cast<SharedMemHeader*>(
        MapViewOfFile(mapping_, FILE_MAP_READ | FILE_MAP_WRITE, 0, 0, 0));
    mutex_ = OpenMutexW(SYNCHRONIZE | MUTEX_MODIFY_STATE, FALSE, kMutexName);
    if (!header_ || !mutex_) {
      Close();
      return false;
    }
    return true;
  }

  void Close() {
    if (header_) UnmapViewOfFile(header_);
    if (mapping_) CloseHandle(mapping_);
    if (mutex_) CloseHandle(mutex_);
    header_ = nullptr;
    mapping_ = nullptr;
    mutex_ = nullptr;
  }

  PipelineTiming& timing_;
  std::vector<BYTE> transformed_;
  HANDLE mapping_ = nullptr;
  HANDLE mutex_ = nullptr;
  SharedMemHeader* header_ = nullptr;
  const std::atomic<bool>* enabled_ = nullptr;
};

class H264Decoder {
 public:
  explicit H264Decoder(PipelineTiming& timing) : timing_(timing) {}
  ~H264Decoder() { Shutdown(); }

  void RequestStop() {
    stop_requested_ = true;
    DecoderTrace("Decoder cancellation requested");
    IMFShutdown* shutdown = nullptr;
    {
      std::lock_guard<std::mutex> lock(shutdown_mutex_);
      if (async_shutdown_) {
        async_shutdown_->AddRef();
        shutdown = async_shutdown_;
      }
    }
    if (shutdown) {
      shutdown->Shutdown();
      shutdown->Release();
    }
  }

  bool Initialize(UINT32 width,
                  UINT32 height,
                  UINT32 fps,
                  int orientation,
                  bool mirror,
                  const std::string& decoder_id,
                  std::string* error) {
    DecoderTrace("Initialize decoder=" + decoder_id + " size=" +
                 std::to_string(width) + "x" + std::to_string(height) +
                 " fps=" + std::to_string(fps));
    width_ = width;
    height_ = height;
    fps_ = fps ? fps : 30;
    orientation_ = orientation;
    mirror_ = mirror;
    requested_decoder_id_ = decoder_id;
    auto_mode_ = decoder_id == "auto";
    auto_gpu_indices_ = auto_mode_
        ? EnumeratePhysicalGpuIndices()
        : std::vector<int>();
    auto_gpu_position_ = 0;
    if (auto_mode_ && !auto_gpu_indices_.empty()) {
      requested_decoder_id_ =
          "gpu:" + std::to_string(auto_gpu_indices_.front());
    }
    HRESULT hr = MFStartup(MF_VERSION);
    if (FAILED(hr)) {
      DecoderTrace("MFStartup failed " + HResultText(hr));
      if (error) *error = "Media Foundation could not start";
      return false;
    }
    mf_started_ = true;
    const bool request_hardware =
        requested_decoder_id_.rfind("gpu:", 0) == 0;
    if (CreateTransform(request_hardware, error)) return true;
    if (request_hardware) {
      if (auto_mode_) {
        while (++auto_gpu_position_ < auto_gpu_indices_.size()) {
          requested_decoder_id_ =
              "gpu:" + std::to_string(auto_gpu_indices_[auto_gpu_position_]);
          if (CreateTransform(true, error)) return true;
        }
      }
      const std::string hardware_error = error ? *error : std::string();
      notice_ = decoder_id == "auto"
          ? "Hardware decoder initialization failed"
          : "Selected hardware decoder initialization failed";
      if (!hardware_error.empty()) notice_ += ": " + hardware_error;
      notice_ += "; using CPU software fallback";
      return CreateTransform(false, error);
    }
    return false;
  }

  bool Decode(const BYTE* data,
              DWORD length,
              std::uint64_t timestamp_us,
              std::uint32_t flags,
              SharedFrameWriter* writer,
              std::uint64_t* decoded_frames) {
    if (stop_requested_) return false;
    if (!decoder_ || !data || !length) return false;
    if (flags & 2u) codec_config_.assign(data, data + length);
    if (flags & 1u) {
      last_key_frame_.assign(data, data + length);
      last_key_frame_timestamp_us_ = timestamp_us;
    }
    if (waiting_for_key_frame_ && !(flags & 1u) && !(flags & 2u)) return true;
    if (flags & 1u) {
      waiting_for_key_frame_ = false;
      seen_key_frame_ = true;
      packets_after_key_frame_ = 0;
    }

    const std::vector<BYTE> normalized = NormalizeAvcc(data, length);
    const BYTE* input = normalized.empty() ? data : normalized.data();
    const DWORD input_length = normalized.empty()
        ? length
        : static_cast<DWORD>(normalized.size());
    const std::uint64_t frames_before = total_decoded_frames_;
    IMFSample* sample = nullptr;
    IMFMediaBuffer* buffer = nullptr;
    HRESULT hr = MFCreateSample(&sample);
    if (SUCCEEDED(hr)) hr = MFCreateMemoryBuffer(input_length, &buffer);
    BYTE* destination = nullptr;
    if (SUCCEEDED(hr)) hr = buffer->Lock(&destination, nullptr, nullptr);
    if (SUCCEEDED(hr)) {
      std::memcpy(destination, input, input_length);
      buffer->Unlock();
      hr = buffer->SetCurrentLength(input_length);
    }
    if (SUCCEEDED(hr)) hr = sample->AddBuffer(buffer);
    if (SUCCEEDED(hr)) hr = sample->SetSampleTime(
        static_cast<LONGLONG>(timestamp_us) * 10);
    if (SUCCEEDED(hr)) hr = sample->SetSampleDuration(10000000LL / fps_);
    if (SUCCEEDED(hr) && (flags & 1u)) {
      sample->SetUINT32(MFSampleExtension_CleanPoint, TRUE);
    }
    if (SUCCEEDED(hr)) {
      if (asynchronous_) {
        hr = ProcessAsyncInput(sample, writer, decoded_frames);
      } else {
        hr = ProcessDecoderInput(sample);
        if (hr == MF_E_NOTACCEPTING) {
          while (DrainOne(writer, decoded_frames) == S_OK) {
          }
          hr = ProcessDecoderInput(sample);
        }
      }
    }
    SafeRelease(&buffer);
    SafeRelease(&sample);
    if (stop_requested_) return false;
    if (FAILED(hr)) {
      if (hardware_enabled_) {
        std::string fallback_error;
        if (SwitchAfterHardwareFailure(writer, decoded_frames,
                                       &fallback_error)) {
          return true;
        }
        notice_ = fallback_error;
      }
      return false;
    }

    if (!asynchronous_) {
      while (DrainOne(writer, decoded_frames) == S_OK) {
      }
    }

    if ((flags & 2u) == 0) {
      if (total_decoded_frames_ == frames_before) {
        ++packets_without_output_;
      } else {
        packets_without_output_ = 0;
      }
      const std::uint64_t limit = static_cast<std::uint64_t>(
          hardware_enabled_ ? std::max<UINT32>(90, fps_ * 3)
                            : std::max<UINT32>(120, fps_ * 4));
      const ULONGLONG no_output_ms =
          GetTickCount64() - transform_started_ms_;
      // Startup timeout is only a startup condition. The old condition stayed
      // true forever after three seconds, so a healthy GPU decoder was
      // forcibly replaced even after it had delivered frames.
      const bool timed_out = hardware_enabled_ &&
          total_decoded_frames_ == 0 && no_output_ms >= 3000;
      if (packets_without_output_ >= limit || timed_out) {
        DecoderTrace("Decoder produced zero frames; packets=" +
                     std::to_string(packets_without_output_) + " elapsed_ms=" +
                     std::to_string(no_output_ms));
        if (hardware_enabled_) {
          std::string fallback_error;
          if (!SwitchAfterHardwareFailure(writer, decoded_frames,
                                          &fallback_error)) {
            notice_ = fallback_error;
            return false;
          }
        } else {
          notice_ = "CPU software decoder also produced zero frames";
          return false;
        }
      }
    }
    return true;
  }

  std::string TakeNotice() {
    std::string result = std::move(notice_);
    notice_.clear();
    return result;
  }

 private:
  HRESULT ProcessDecoderInput(IMFSample* sample) {
    PipelineTimer timer(timing_, PipelineMetric::mft_input);
    return decoder_->ProcessInput(0, sample, 0);
  }

  static std::vector<BYTE> NormalizeAvcc(const BYTE* data, DWORD length) {
    std::vector<BYTE> output;
    if (!data || length < 4) return output;
    if ((data[0] == 0 && data[1] == 0 && data[2] == 1) ||
        (length >= 4 && data[0] == 0 && data[1] == 0 &&
         data[2] == 0 && data[3] == 1)) {
      return output;
    }
    std::size_t offset = 0;
    while (offset + 4 <= length) {
      const std::uint32_t nal_length =
          (static_cast<std::uint32_t>(data[offset]) << 24) |
          (static_cast<std::uint32_t>(data[offset + 1]) << 16) |
          (static_cast<std::uint32_t>(data[offset + 2]) << 8) |
          static_cast<std::uint32_t>(data[offset + 3]);
      offset += 4;
      if (nal_length == 0 || offset + nal_length > length) {
        output.clear();
        return output;
      }
      static constexpr BYTE start_code[] = {0, 0, 0, 1};
      output.insert(output.end(), std::begin(start_code), std::end(start_code));
      output.insert(output.end(), data + offset, data + offset + nal_length);
      offset += nal_length;
    }
    if (offset != length) output.clear();
    return output;
  }

  bool CreateTransform(bool use_hardware, std::string* error) {
    if (stop_requested_) {
      if (error) *error = "Video decoder initialization was cancelled";
      return false;
    }
    DecoderTrace(std::string("CreateTransform mode=") +
                 (use_hardware ? "hardware" : "software") +
                 " requested=" + requested_decoder_id_);
    ReleaseTransform();

    IMFActivate** activates = nullptr;
    UINT32 count = 0;
    HRESULT hr = E_FAIL;
    if (use_hardware) {
      LUID adapter_luid{};
      if (!GetRequestedAdapterLuid(&adapter_luid, error)) return false;
      // The inbox Windows decoder is the normal DXVA entry point on many
      // systems. The selected adapter is applied immediately afterward via an
      // IMFDXGIDeviceManager, so every physical adapter remains distinct.
      hr = CoCreateInstance(
          kClsidMicrosoftH264Decoder, nullptr, CLSCTX_INPROC_SERVER,
          IID_IMFTransform, reinterpret_cast<void**>(&decoder_));
      DecoderTrace("Inbox H264 decoder activation " + HResultText(hr));
      if (FAILED(hr) || !decoder_) {
        // Retain vendor hardware-MFT support for drivers that register one.
        hr = EnumerateHardwareH264Decoders(
            adapter_luid, &activates, &count);
      }
    } else {
      MFT_REGISTER_TYPE_INFO input_info{MFMediaType_Video, MFVideoFormat_H264};
      MFT_REGISTER_TYPE_INFO output_info{MFMediaType_Video, MFVideoFormat_NV12};
      hr = MFTEnumEx(
          MFT_CATEGORY_VIDEO_DECODER,
          MFT_ENUM_FLAG_SYNCMFT | MFT_ENUM_FLAG_LOCALMFT |
              MFT_ENUM_FLAG_SORTANDFILTER,
          &input_info, &output_info, &activates, &count);
    }
    if (!decoder_ && (FAILED(hr) || count == 0)) {
      if (activates) CoTaskMemFree(activates);
      if (error) {
        *error = use_hardware
            ? "Windows could not activate its H.264/D3D11 decoder on the selected GPU"
            : "No Windows H.264 software decoder is available";
      }
      return false;
    }
    if (!decoder_) {
      hr = E_FAIL;
      for (UINT32 index = 0; index < count && !decoder_; ++index) {
        hr = activates[index]->ActivateObject(
            IID_IMFTransform, reinterpret_cast<void**>(&decoder_));
      }
    }
    if (activates) {
      for (UINT32 i = 0; i < count; ++i) activates[i]->Release();
      CoTaskMemFree(activates);
    }
    if (!decoder_) {
      if (error) *error = "Windows could not activate its H.264 decoder";
      return false;
    }

    IMFAttributes* attributes = nullptr;
    if (SUCCEEDED(decoder_->GetAttributes(&attributes)) && attributes) {
      attributes->SetUINT32(MF_LOW_LATENCY, TRUE);
      UINT32 asynchronous = FALSE;
      UINT32 d3d11_aware = FALSE;
      const HRESULT aware_result =
          attributes->GetUINT32(MF_SA_D3D11_AWARE, &d3d11_aware);
      DecoderTrace("MFT D3D11Aware=" + std::to_string(d3d11_aware) +
                   " result=" + HResultText(aware_result));
      if (SUCCEEDED(attributes->GetUINT32(MF_TRANSFORM_ASYNC, &asynchronous)) &&
          asynchronous) {
        hr = attributes->SetUINT32(MF_TRANSFORM_ASYNC_UNLOCK, TRUE);
        if (SUCCEEDED(hr)) {
          hr = decoder_->QueryInterface(
              IID_IMFMediaEventGenerator,
              reinterpret_cast<void**>(&event_generator_));
        }
        asynchronous_ = SUCCEEDED(hr) && event_generator_;
        if (asynchronous_) {
          IMFShutdown* shutdown = nullptr;
          if (SUCCEEDED(decoder_->QueryInterface(IID_PPV_ARGS(&shutdown))) &&
              shutdown) {
            std::lock_guard<std::mutex> lock(shutdown_mutex_);
            async_shutdown_ = shutdown;
          }
        }
      }
      DecoderTrace("MFT asynchronous=" + std::to_string(asynchronous_) +
                   " unlock=" + HResultText(hr));
      attributes->Release();
    }
    // Hardware MFTs may be synchronous or asynchronous. The previous build
    // enumerated synchronous transforms but then rejected them here, making
    // every successfully discovered synchronous decoder appear unavailable.
    ICodecAPI* codec_api = nullptr;
    if (SUCCEEDED(decoder_->QueryInterface(
            IID_ICodecAPI, reinterpret_cast<void**>(&codec_api))) && codec_api) {
      VARIANT low_latency;
      VariantInit(&low_latency);
      low_latency.vt = VT_BOOL;
      low_latency.boolVal = VARIANT_TRUE;
      codec_api->SetValue(&CODECAPI_AVLowLatencyMode, &low_latency);
      VariantClear(&low_latency);
      VARIANT acceleration;
      VariantInit(&acceleration);
      acceleration.vt = VT_UI4;
      acceleration.ulVal = 1;
      codec_api->SetValue(
          &CODECAPI_AVDecVideoAcceleration_H264, &acceleration);
      VariantClear(&acceleration);
      codec_api->Release();
    }

    if (use_hardware && !CreateD3dManager(error)) {
      DecoderTrace("CreateD3dManager failed");
      ReleaseTransform();
      return false;
    }

    IMFMediaType* input_type = nullptr;
    hr = MFCreateMediaType(&input_type);
    if (SUCCEEDED(hr)) hr = input_type->SetGUID(MF_MT_MAJOR_TYPE, MFMediaType_Video);
    if (SUCCEEDED(hr)) hr = input_type->SetGUID(MF_MT_SUBTYPE, MFVideoFormat_H264);
    if (SUCCEEDED(hr)) hr = MFSetAttributeSize(input_type, MF_MT_FRAME_SIZE, width_, height_);
    if (SUCCEEDED(hr)) hr = MFSetAttributeRatio(input_type, MF_MT_FRAME_RATE, fps_, 1);
    if (SUCCEEDED(hr)) {
      hr = input_type->SetUINT32(MF_MT_INTERLACE_MODE,
                                 MFVideoInterlace_Progressive);
    }
    if (SUCCEEDED(hr)) hr = decoder_->SetInputType(0, input_type, 0);
    DecoderTrace("SetInputType " + HResultText(hr));
    SafeRelease(&input_type);
    if (FAILED(hr)) {
      if (error) *error = "Windows rejected the phone's H.264 format";
      ReleaseTransform();
      return false;
    }

    // Hardware H.264 MFTs frequently cannot describe their real output type
    // until SPS/PPS has been consumed and the first stream-change is raised.
    // Selecting or validating the output here rejected working Intel, NVIDIA
    // and AMD drivers before they had received a single compressed sample.
    output_ready_ = false;
    if (!use_hardware) {
      output_ready_ = SelectNv12Output();
      DecoderTrace("Initial software NV12 output=" +
                   std::to_string(output_ready_));
      if (!output_ready_) {
        if (error) *error = "Windows rejected the phone's H.264 format";
        ReleaseTransform();
        return false;
      }
    } else {
      // The Microsoft decoder normally offers a placeholder NV12 type after
      // SetInputType. Set it when available so ProcessInput can begin, but do
      // not treat it as the final driver contract: SPS/PPS can replace it with
      // a stream-change type once the coded format is known.
      output_ready_ = SelectNv12Output();
      DecoderTrace(output_ready_
                       ? "Hardware placeholder NV12 output selected; awaiting stream change"
                       : "Hardware output negotiation deferred until compressed input");
    }

    hardware_enabled_ = use_hardware;
    decoder_->ProcessMessage(MFT_MESSAGE_COMMAND_FLUSH, 0);
    decoder_->ProcessMessage(MFT_MESSAGE_NOTIFY_BEGIN_STREAMING, 0);
    decoder_->ProcessMessage(MFT_MESSAGE_NOTIFY_START_OF_STREAM, 0);
    transform_started_ms_ = GetTickCount64();
    DecoderTrace(std::string("Transform ready mode=") +
                 (hardware_enabled_ ? "hardware" : "software") +
                 " async=" + std::to_string(asynchronous_));
    return true;
  }

  bool GetRequestedAdapterLuid(LUID* luid, std::string* error) {
    if (!luid) return false;
    const int requested_index = requested_decoder_id_.rfind("gpu:", 0) == 0
        ? std::max(0, std::atoi(requested_decoder_id_.c_str() + 4))
        : 0;
    IDXGIFactory1* factory = nullptr;
    IDXGIAdapter1* adapter = nullptr;
    HRESULT hr = CreateDXGIFactory1(IID_PPV_ARGS(&factory));
    if (SUCCEEDED(hr)) hr = factory->EnumAdapters1(requested_index, &adapter);
    DXGI_ADAPTER_DESC1 description{};
    if (SUCCEEDED(hr)) hr = adapter->GetDesc1(&description);
    if (SUCCEEDED(hr) && (description.Flags & DXGI_ADAPTER_FLAG_SOFTWARE)) {
      hr = DXGI_ERROR_UNSUPPORTED;
    }
    if (SUCCEEDED(hr)) *luid = description.AdapterLuid;
    SafeRelease(&adapter);
    SafeRelease(&factory);
    if (FAILED(hr) && error) *error = "The selected GPU adapter is unavailable";
    return SUCCEEDED(hr);
  }

  bool CreateD3dManager(std::string* error) {
    const int requested_index = requested_decoder_id_.rfind("gpu:", 0) == 0
        ? std::max(0, std::atoi(requested_decoder_id_.c_str() + 4))
        : 0;
    IDXGIFactory1* factory = nullptr;
    IDXGIAdapter1* adapter = nullptr;
    DXGI_ADAPTER_DESC1 adapter_description{};
    HRESULT hr = CreateDXGIFactory1(IID_PPV_ARGS(&factory));
    if (SUCCEEDED(hr)) hr = factory->EnumAdapters1(requested_index, &adapter);
    if (SUCCEEDED(hr)) hr = adapter->GetDesc1(&adapter_description);
    if (SUCCEEDED(hr)) {
      constexpr D3D_FEATURE_LEVEL levels[] = {
          D3D_FEATURE_LEVEL_11_1, D3D_FEATURE_LEVEL_11_0,
          D3D_FEATURE_LEVEL_10_1, D3D_FEATURE_LEVEL_10_0};
      D3D_FEATURE_LEVEL selected_level{};
      hr = D3D11CreateDevice(
          adapter, D3D_DRIVER_TYPE_UNKNOWN, nullptr,
          D3D11_CREATE_DEVICE_VIDEO_SUPPORT | D3D11_CREATE_DEVICE_BGRA_SUPPORT,
          levels, static_cast<UINT>(std::size(levels)), D3D11_SDK_VERSION,
          &d3d_device_, &selected_level, &d3d_context_);
      DecoderTrace("D3D11CreateDevice adapter=" +
                   WideToUtf8(adapter_description.Description) + " result=" +
                   HResultText(hr));
    }
    if (SUCCEEDED(hr)) {
      ID3D10Multithread* multithread = nullptr;
      if (SUCCEEDED(d3d_device_->QueryInterface(
              IID_PPV_ARGS(&multithread))) && multithread) {
        multithread->SetMultithreadProtected(TRUE);
        multithread->Release();
      }
    }
    if (SUCCEEDED(hr)) {
      UINT reset_token = 0;
      hr = MFCreateDXGIDeviceManager(&reset_token, &device_manager_);
      if (SUCCEEDED(hr)) hr = device_manager_->ResetDevice(d3d_device_, reset_token);
      if (SUCCEEDED(hr)) {
        hr = decoder_->ProcessMessage(
            MFT_MESSAGE_SET_D3D_MANAGER,
            reinterpret_cast<ULONG_PTR>(device_manager_));
        DecoderTrace("MFT_MESSAGE_SET_D3D_MANAGER " + HResultText(hr));
      }
    }
    SafeRelease(&adapter);
    SafeRelease(&factory);
    if (FAILED(hr)) {
      if (error) *error = "The selected GPU cannot initialize H.264 decoding";
      SafeRelease(&device_manager_);
      SafeRelease(&d3d_context_);
      SafeRelease(&d3d_device_);
      return false;
    }
    return true;
  }

  bool SelectNv12Output() {
    if (!decoder_) return false;
    for (DWORD index = 0;; ++index) {
      IMFMediaType* type = nullptr;
      HRESULT hr = decoder_->GetOutputAvailableType(0, index, &type);
      if (hr == MF_E_NO_MORE_TYPES) return false;
      if (FAILED(hr)) return false;
      GUID subtype{};
      hr = type->GetGUID(MF_MT_SUBTYPE, &subtype);
      if (SUCCEEDED(hr) && subtype == MFVideoFormat_NV12) {
        // Use the decoder's native type verbatim. Forcing the visible frame
        // dimensions onto a driver-owned type can invalidate its coded size,
        // surface alignment and aperture attributes.
        hr = decoder_->SetOutputType(0, type, 0);
        if (SUCCEEDED(hr)) {
          LONG stride = static_cast<LONG>(width_);
          type->GetUINT32(MF_MT_DEFAULT_STRIDE,
                          reinterpret_cast<UINT32*>(&stride));
          output_stride_ = std::max<LONG>(static_cast<LONG>(width_),
                                          std::abs(stride));
          UINT32 native_width = 0;
          UINT32 native_height = 0;
          MFGetAttributeSize(type, MF_MT_FRAME_SIZE,
                             &native_width, &native_height);
          output_ready_ = true;
          DecoderTrace("NV12 output selected native=" +
                       std::to_string(native_width) + "x" +
                       std::to_string(native_height) + " stride=" +
                       std::to_string(output_stride_));
        }
        SafeRelease(&type);
        return SUCCEEDED(hr);
      }
      SafeRelease(&type);
    }
  }

  HRESULT ProcessAsyncInput(IMFSample* sample,
                            SharedFrameWriter* writer,
                            std::uint64_t* decoded_frames) {
    if (!event_generator_ || !sample) return E_POINTER;
    bool submitted = false;
    HRESULT hr = S_OK;
    if (pending_input_requests_ > 0) {
      --pending_input_requests_;
      hr = ProcessDecoderInput(sample);
      if (FAILED(hr)) return hr;
      submitted = true;
    }

    const ULONGLONG deadline = GetTickCount64() + 250;
    while (!stop_requested_ && GetTickCount64() < deadline) {
      IMFMediaEvent* event = nullptr;
      hr = event_generator_->GetEvent(MF_EVENT_FLAG_NO_WAIT, &event);
      if (hr == MF_E_NO_EVENTS_AVAILABLE) {
        if (submitted) return S_OK;
        Sleep(1);
        continue;
      }
      if (FAILED(hr) || !event) return FAILED(hr) ? hr : E_FAIL;

      MediaEventType event_type = MEUnknown;
      HRESULT event_status = S_OK;
      event->GetType(&event_type);
      event->GetStatus(&event_status);
      event->Release();
      if (FAILED(event_status)) return event_status;

      if (event_type == METransformNeedInput) {
        if (!submitted) {
          hr = ProcessDecoderInput(sample);
          if (FAILED(hr)) return hr;
          submitted = true;
        } else {
          ++pending_input_requests_;
        }
      } else if (event_type == METransformHaveOutput) {
        const HRESULT output_result = DrainOne(writer, decoded_frames);
        if (FAILED(output_result) &&
            output_result != MF_E_TRANSFORM_NEED_MORE_INPUT) {
          return output_result;
        }
      } else if (event_type == MEError) {
        return E_FAIL;
      }
    }
    return stop_requested_ ? E_ABORT
                           : submitted ? S_OK : MF_E_NOTACCEPTING;
  }

  bool SwitchToSoftware(SharedFrameWriter* writer,
                        std::uint64_t* decoded_frames,
                        std::string* error) {
    if (stop_requested_) return false;
    const std::vector<BYTE> codec_config = codec_config_;
    const std::vector<BYTE> key_frame = last_key_frame_;
    const std::uint64_t key_frame_time = last_key_frame_timestamp_us_;
    if (!CreateTransform(false, error)) return false;
    waiting_for_key_frame_ = true;
    seen_key_frame_ = false;
    packets_after_key_frame_ = 0;
    packets_without_output_ = 0;
    if (!codec_config.empty() &&
        !Decode(codec_config.data(), static_cast<DWORD>(codec_config.size()),
                0, 2u, writer, decoded_frames)) {
      if (error) *error = "CPU fallback could not accept the H.264 codec configuration";
      return false;
    }
    if (!key_frame.empty() &&
        !Decode(key_frame.data(), static_cast<DWORD>(key_frame.size()),
                key_frame_time, 1u, writer, decoded_frames)) {
      if (error) *error = "CPU fallback could not accept the latest H.264 key frame";
      return false;
    }
    return true;
  }

  bool SwitchAfterHardwareFailure(SharedFrameWriter* writer,
                                  std::uint64_t* decoded_frames,
                                  std::string* error) {
    if (stop_requested_) return false;
    const std::vector<BYTE> codec_config = codec_config_;
    const std::vector<BYTE> key_frame = last_key_frame_;
    const std::uint64_t key_frame_time = last_key_frame_timestamp_us_;
    if (auto_mode_) {
      while (++auto_gpu_position_ < auto_gpu_indices_.size()) {
        requested_decoder_id_ =
            "gpu:" + std::to_string(auto_gpu_indices_[auto_gpu_position_]);
        if (!CreateTransform(true, error)) continue;
        waiting_for_key_frame_ = true;
        seen_key_frame_ = false;
        packets_without_output_ = 0;
        if (!codec_config.empty() &&
            !Decode(codec_config.data(),
                    static_cast<DWORD>(codec_config.size()), 0, 2u,
                    writer, decoded_frames)) {
          continue;
        }
        if (!key_frame.empty() &&
            !Decode(key_frame.data(), static_cast<DWORD>(key_frame.size()),
                    key_frame_time, 1u, writer, decoded_frames)) {
          continue;
        }
        notice_ = "Auto: previous GPU returned zero frames; trying the next hardware decoder";
        return true;
      }
    }
    if (!SwitchToSoftware(writer, decoded_frames, error)) return false;
    notice_ = auto_mode_
        ? "Auto: no hardware decoder produced frames; using CPU software fallback"
        : "Selected hardware decoder returned zero frames; using CPU software fallback";
    return true;
  }

  HRESULT DrainOne(SharedFrameWriter* writer,
                   std::uint64_t* decoded_frames,
                   int stream_change_retries = 0) {
    if (stop_requested_) return E_ABORT;
    if (!output_ready_) {
      if (!SelectNv12Output()) {
        DecoderTrace("NV12 output is not available after compressed input");
        return MF_E_TRANSFORM_TYPE_NOT_SET;
      }
    }

    MFT_OUTPUT_STREAM_INFO info{};
    HRESULT hr = decoder_->GetOutputStreamInfo(0, &info);
    if (FAILED(hr)) return hr;
    if (!output_info_logged_) {
      DecoderTrace("Output stream flags=" + std::to_string(info.dwFlags) +
                   " minimum_size=" + std::to_string(info.cbSize) +
                   " alignment=" + std::to_string(info.cbAlignment));
      output_info_logged_ = true;
    }

    IMFSample* supplied_sample = nullptr;
    IMFMediaBuffer* supplied_buffer = nullptr;
    if (!(info.dwFlags & MFT_OUTPUT_STREAM_PROVIDES_SAMPLES) &&
        !(info.dwFlags & MFT_OUTPUT_STREAM_CAN_PROVIDE_SAMPLES)) {
      hr = MFCreateSample(&supplied_sample);
      DWORD capacity = std::max<DWORD>(
          info.cbSize, static_cast<DWORD>(width_ * height_ * 3 / 2));
      if (SUCCEEDED(hr)) hr = MFCreateMemoryBuffer(capacity, &supplied_buffer);
      if (SUCCEEDED(hr)) hr = supplied_sample->AddBuffer(supplied_buffer);
      if (FAILED(hr)) {
        SafeRelease(&supplied_buffer);
        SafeRelease(&supplied_sample);
        return hr;
      }
    }

    MFT_OUTPUT_DATA_BUFFER output{};
    output.dwStreamID = 0;
    output.pSample = supplied_sample;
    DWORD status = 0;
    {
      PipelineTimer timer(timing_, PipelineMetric::mft_output);
      hr = decoder_->ProcessOutput(0, 1, &output, &status);
    }
    if (FAILED(hr) && hr != MF_E_TRANSFORM_NEED_MORE_INPUT &&
        hr != MF_E_TRANSFORM_STREAM_CHANGE) {
      DecoderTrace("ProcessOutput failed " + HResultText(hr));
    }
    if (output.pEvents) output.pEvents->Release();

    if (hr == MF_E_TRANSFORM_STREAM_CHANGE ||
        hr == MF_E_TRANSFORM_TYPE_NOT_SET) {
      output_ready_ = false;
      const bool selected = SelectNv12Output();
      if (output.pSample && output.pSample != supplied_sample) {
        output.pSample->Release();
      }
      SafeRelease(&supplied_buffer);
      SafeRelease(&supplied_sample);
      if (!selected || stream_change_retries >= 3) return hr;
      DecoderTrace("Decoder stream change accepted; NV12 renegotiated");
      // One ProcessOutput call is permitted for each HaveOutput event on an
      // asynchronous MFT. Calling it recursively here consumes output without
      // a matching event and returns E_UNEXPECTED on conforming GPU drivers.
      // Synchronous transforms, by contrast, are pulled until they need input.
      if (asynchronous_) return S_OK;
      return DrainOne(writer, decoded_frames, stream_change_retries + 1);
    }
    if (SUCCEEDED(hr) && output.pSample) {
      timing_.Count(PipelineCounter::output_samples);
      PipelineTimer extraction_timer(timing_, PipelineMetric::extract);
      const bool dxgi_written = WriteDxgiSample(output.pSample, writer);
      const bool two_d_written =
          dxgi_written ? false : Write2dSample(output.pSample, writer);
      const bool memory_written =
          (dxgi_written || two_d_written)
              ? false
              : WriteMemorySample(output.pSample, writer);
      const bool written = dxgi_written || two_d_written || memory_written;
      if (written) {
        timing_.Count(dxgi_written ? PipelineCounter::dxgi_published
            : two_d_written ? PipelineCounter::two_d_published
                            : PipelineCounter::memory_published);
        if (!first_output_logged_) {
          DecoderTrace(std::string("First decoded NV12 frame written via ") +
                       (dxgi_written ? "DXGI staging"
                                     : two_d_written ? "IMF2DBuffer"
                                                     : "system memory"));
          first_output_logged_ = true;
        }
        ++total_decoded_frames_;
        if (decoded_frames) ++*decoded_frames;
      } else if (!first_output_failure_logged_) {
        DecoderTrace(
            "Decoder returned a sample, but DXGI, IMF2DBuffer and system-memory extraction all failed");
        first_output_failure_logged_ = true;
      }
    }

    if (output.pSample && output.pSample != supplied_sample) {
      output.pSample->Release();
    }
    SafeRelease(&supplied_buffer);
    SafeRelease(&supplied_sample);
    return hr;
  }

  bool WriteVisibleNv12(const BYTE* data,
                        DWORD length,
                        LONG stride,
                        UINT32 storage_height,
                        SharedFrameWriter* writer) {
    if (!data || !writer || stride < static_cast<LONG>(width_) ||
        storage_height < height_) return false;
    const std::uint64_t required =
        static_cast<std::uint64_t>(stride) * storage_height * 3 / 2;
    if (length && required > length) return false;
    const auto pack_started = PipelineNowUs();
    const auto visible_size = static_cast<std::size_t>(width_) * height_ * 3 / 2;
    if (::phonecam::Nv12IsPacked(width_, height_, static_cast<UINT32>(stride),
                                storage_height)) {
      timing_.Measure(PipelineMetric::pack_nv12, PipelineNowUs() - pack_started);
      return writer->Write(data, static_cast<DWORD>(visible_size),
                           width_, height_, fps_, orientation_, mirror_);
    }
    // Padded NV12 still needs visible-row packing. Reuse the decoder-owned
    // buffer instead of allocating/zero-filling another UHD frame each time.
    visible_nv12_.resize(visible_size);
    BYTE* y_destination = visible_nv12_.data();
    BYTE* uv_destination = y_destination +
        static_cast<std::size_t>(width_) * height_;
    const BYTE* uv_source = data +
        static_cast<std::size_t>(stride) * storage_height;
    for (UINT32 row = 0; row < height_; ++row) {
      std::memcpy(y_destination + static_cast<std::size_t>(row) * width_,
                  data + static_cast<std::size_t>(row) * stride, width_);
    }
    for (UINT32 row = 0; row < height_ / 2; ++row) {
      std::memcpy(uv_destination + static_cast<std::size_t>(row) * width_,
                  uv_source + static_cast<std::size_t>(row) * stride, width_);
    }
    timing_.Measure(PipelineMetric::pack_nv12, PipelineNowUs() - pack_started);
    return writer->Write(visible_nv12_.data(), static_cast<DWORD>(visible_nv12_.size()),
                         width_, height_, fps_, orientation_, mirror_);
  }

  bool WriteMemorySample(IMFSample* sample, SharedFrameWriter* writer) {
    IMFMediaBuffer* contiguous = nullptr;
    if (FAILED(sample->ConvertToContiguousBuffer(&contiguous)) || !contiguous) {
      return false;
    }
    BYTE* data = nullptr;
    DWORD length = 0;
    bool written = false;
    if (SUCCEEDED(contiguous->Lock(&data, nullptr, &length))) {
      LONG stride = std::max<LONG>(static_cast<LONG>(width_), output_stride_);
      UINT32 storage_height = height_;
      const std::uint64_t denominator = static_cast<std::uint64_t>(stride) * 3;
      if (denominator && (static_cast<std::uint64_t>(length) * 2) % denominator == 0) {
        const std::uint64_t inferred =
            static_cast<std::uint64_t>(length) * 2 / denominator;
        if (inferred >= height_ && inferred <= height_ + 256) {
          storage_height = static_cast<UINT32>(inferred);
        }
      }
      written = WriteVisibleNv12(data, length, stride, storage_height, writer);
      contiguous->Unlock();
    }
    contiguous->Release();
    return written;
  }

  bool Write2dSample(IMFSample* sample, SharedFrameWriter* writer) {
    IMFMediaBuffer* media_buffer = nullptr;
    IMF2DBuffer* buffer_2d = nullptr;
    if (FAILED(sample->GetBufferByIndex(0, &media_buffer)) || !media_buffer) {
      return false;
    }
    HRESULT hr = media_buffer->QueryInterface(IID_PPV_ARGS(&buffer_2d));
    BYTE* scanline = nullptr;
    LONG pitch = 0;
    DWORD length = 0;
    bool written = false;
    if (SUCCEEDED(hr)) hr = buffer_2d->GetContiguousLength(&length);
    if (SUCCEEDED(hr)) hr = buffer_2d->Lock2D(&scanline, &pitch);
    if (SUCCEEDED(hr) && pitch >= static_cast<LONG>(width_)) {
      UINT32 storage_height = height_;
      const std::uint64_t denominator =
          static_cast<std::uint64_t>(pitch) * 3;
      if (denominator &&
          (static_cast<std::uint64_t>(length) * 2) % denominator == 0) {
        const std::uint64_t inferred =
            static_cast<std::uint64_t>(length) * 2 / denominator;
        if (inferred >= height_ && inferred <= height_ + 256) {
          storage_height = static_cast<UINT32>(inferred);
        }
      }
      written = WriteVisibleNv12(
          scanline, length, pitch, storage_height, writer);
    }
    if (scanline) buffer_2d->Unlock2D();
    SafeRelease(&buffer_2d);
    SafeRelease(&media_buffer);
    return written;
  }

  struct GpuReadbackSlot {
    ID3D11Texture2D* texture = nullptr;
    ID3D11Query* query = nullptr;
    UINT32 width = 0;
    UINT32 height = 0;
    std::uint64_t sequence = 0;
    std::uint64_t submitted_us = 0;
    bool pending = false;
  };

  void ResetGpuReadbackQueue() {
    for (GpuReadbackSlot& slot : readback_slots_) {
      SafeRelease(&slot.query);
      SafeRelease(&slot.texture);
      slot = GpuReadbackSlot{};
    }
    readback_sequence_ = 0;
    readback_queue_full_logged_ = false;
    readback_error_logged_ = false;
  }

  bool EnsureGpuReadbackQueue(const D3D11_TEXTURE2D_DESC& source) {
    bool matches = true;
    for (const GpuReadbackSlot& slot : readback_slots_) {
      matches = matches && slot.texture && slot.query &&
          slot.width == source.Width && slot.height == source.Height;
    }
    if (matches) return true;

    ResetGpuReadbackQueue();
    D3D11_TEXTURE2D_DESC staging = source;
    staging.MipLevels = 1;
    staging.ArraySize = 1;
    staging.Usage = D3D11_USAGE_STAGING;
    staging.BindFlags = 0;
    staging.CPUAccessFlags = D3D11_CPU_ACCESS_READ;
    staging.MiscFlags = 0;
    D3D11_QUERY_DESC query_description{};
    query_description.Query = D3D11_QUERY_EVENT;

    for (GpuReadbackSlot& slot : readback_slots_) {
      HRESULT hr = d3d_device_->CreateTexture2D(
          &staging, nullptr, &slot.texture);
      if (SUCCEEDED(hr)) {
        hr = d3d_device_->CreateQuery(&query_description, &slot.query);
      }
      if (FAILED(hr)) {
        DecoderTrace("GPU readback queue creation failed " + HResultText(hr));
        ResetGpuReadbackQueue();
        return false;
      }
      slot.width = source.Width;
      slot.height = source.Height;
    }
    DecoderTrace("GPU readback queue ready slots=" +
                 std::to_string(readback_slots_.size()));
    return true;
  }

  bool PublishReadyGpuReadback(SharedFrameWriter* writer) {
    GpuReadbackSlot* ready_slot = nullptr;
    for (GpuReadbackSlot& slot : readback_slots_) {
      if (!slot.pending) continue;
      const HRESULT ready = d3d_context_->GetData(
          slot.query, nullptr, 0, D3D11_ASYNC_GETDATA_DONOTFLUSH);
      if (FAILED(ready)) {
        if (!readback_error_logged_) {
          DecoderTrace("GPU readback query failed " + HResultText(ready));
          readback_error_logged_ = true;
        }
        slot.pending = false;
        continue;
      }
      if (ready == S_OK &&
          (!ready_slot || slot.sequence < ready_slot->sequence)) {
        ready_slot = &slot;
      }
    }
    if (!ready_slot || stop_requested_) return false;

    const auto map_started = PipelineNowUs();
    D3D11_MAPPED_SUBRESOURCE mapped{};
    const HRESULT hr = d3d_context_->Map(
        ready_slot->texture, 0, D3D11_MAP_READ,
        D3D11_MAP_FLAG_DO_NOT_WAIT, &mapped);
    timing_.Measure(PipelineMetric::gpu_map, PipelineNowUs() - map_started);
    if (hr == DXGI_ERROR_WAS_STILL_DRAWING) return false;
    ready_slot->pending = false;
    if (FAILED(hr)) {
      if (!readback_error_logged_) {
        DecoderTrace("GPU staging map failed " + HResultText(hr));
        readback_error_logged_ = true;
      }
      return false;
    }

    timing_.Measure(PipelineMetric::gpu_copy_age,
                    PipelineNowUs() - ready_slot->submitted_us);
    const bool written = WriteVisibleNv12(
        static_cast<const BYTE*>(mapped.pData), 0,
        static_cast<LONG>(mapped.RowPitch), ready_slot->height, writer);
    d3d_context_->Unmap(ready_slot->texture, 0);
    return written;
  }

  bool WriteDxgiSample(IMFSample* sample, SharedFrameWriter* writer) {
    if (stop_requested_ || !d3d_device_ || !d3d_context_) return false;
    IMFMediaBuffer* media_buffer = nullptr;
    IMFDXGIBuffer* dxgi_buffer = nullptr;
    ID3D11Texture2D* texture = nullptr;
    bool written = false;
    if (FAILED(sample->GetBufferByIndex(0, &media_buffer)) || !media_buffer) {
      return false;
    }
    HRESULT hr = media_buffer->QueryInterface(IID_PPV_ARGS(&dxgi_buffer));
    UINT subresource = 0;
    if (SUCCEEDED(hr)) hr = dxgi_buffer->GetResource(IID_PPV_ARGS(&texture));
    if (SUCCEEDED(hr)) hr = dxgi_buffer->GetSubresourceIndex(&subresource);
    D3D11_TEXTURE2D_DESC description{};
    if (SUCCEEDED(hr)) texture->GetDesc(&description);
    if (SUCCEEDED(hr) && description.Format == DXGI_FORMAT_NV12) {
      hr = EnsureGpuReadbackQueue(description) ? S_OK : E_FAIL;
    }

    if (SUCCEEDED(hr)) {
      // Publish a completed older copy without waiting on the GPU. A small
      // ring prevents one slow copy from poisoning every later frame while
      // keeping both the queue depth and latency bounded.
      written = PublishReadyGpuReadback(writer);

      GpuReadbackSlot* free_slot = nullptr;
      for (GpuReadbackSlot& slot : readback_slots_) {
        if (!slot.pending) {
          free_slot = &slot;
          break;
        }
      }
      if (free_slot && !stop_requested_) {
        free_slot->submitted_us = PipelineNowUs();
        timing_.Count(PipelineCounter::gpu_copies);
        d3d_context_->CopySubresourceRegion(
            free_slot->texture, 0, 0, 0, 0, texture, subresource, nullptr);
        d3d_context_->End(free_slot->query);
        // Flush submits the copy but does not wait for it. Completion is
        // observed through the event query on a later decoded sample.
        d3d_context_->Flush();
        free_slot->pending = true;
        free_slot->sequence = ++readback_sequence_;
        if (!written) written = PublishReadyGpuReadback(writer);
      } else if (::phonecam::ShouldReportReadbackSaturation(
                     free_slot != nullptr, stop_requested_.load())) {
        timing_.Count(PipelineCounter::gpu_full_drops);
        if (!readback_queue_full_logged_) {
          DecoderTrace(
              "GPU readback queue saturated; dropping the newest decoded frame");
          readback_queue_full_logged_ = true;
        }
      }
      timing_.Peak(PipelineCounter::gpu_pending_peak,
          std::count_if(readback_slots_.begin(), readback_slots_.end(),
              [](const GpuReadbackSlot& slot) { return slot.pending; }));
    }
    SafeRelease(&texture);
    SafeRelease(&dxgi_buffer);
    SafeRelease(&media_buffer);
    return written;
  }

  void ReleaseTransform() {
    if (decoder_) {
      DecoderTrace(std::string("ReleaseTransform begin mode=") +
                   (hardware_enabled_ ? "hardware" : "software"));
    }
    IMFShutdown* shutdown = nullptr;
    {
      std::lock_guard<std::mutex> lock(shutdown_mutex_);
      shutdown = async_shutdown_;
      async_shutdown_ = nullptr;
    }
    if (shutdown) {
      // IMFShutdown is the documented cancellation/teardown path for an
      // asynchronous MFT. After Shutdown no other method is called on it.
      shutdown->Shutdown();
      DecoderTrace("ReleaseTransform IMFShutdown complete");
      shutdown->Release();
    } else if (decoder_ && !stop_requested_) {
      // Synchronous MFT calls are made only by this owning worker.
      decoder_->ProcessMessage(MFT_MESSAGE_NOTIFY_END_OF_STREAM, 0);
      decoder_->ProcessMessage(MFT_MESSAGE_COMMAND_FLUSH, 0);
      decoder_->ProcessMessage(MFT_MESSAGE_NOTIFY_END_STREAMING, 0);
      DecoderTrace("ReleaseTransform stream messages complete");
    }
    SafeRelease(&event_generator_);
    if (decoder_) DecoderTrace("ReleaseTransform releasing MFT");
    SafeRelease(&decoder_);
    DecoderTrace("ReleaseTransform MFT released");
    SafeRelease(&device_manager_);
    ResetGpuReadbackQueue();
    if (d3d_context_ && !stop_requested_) {
      d3d_context_->ClearState();
      d3d_context_->Flush();
    }
    SafeRelease(&d3d_context_);
    SafeRelease(&d3d_device_);
    DecoderTrace("ReleaseTransform D3D released");
    hardware_enabled_ = false;
    asynchronous_ = false;
    output_ready_ = false;
    output_info_logged_ = false;
    pending_input_requests_ = 0;
    packets_without_output_ = 0;
    total_decoded_frames_ = 0;
    first_output_logged_ = false;
    first_output_failure_logged_ = false;
  }

  void Shutdown() {
    ReleaseTransform();
    if (mf_started_) MFShutdown();
    mf_started_ = false;
  }

  PipelineTiming& timing_;
  std::vector<BYTE> visible_nv12_;
  IMFTransform* decoder_ = nullptr;
  IMFMediaEventGenerator* event_generator_ = nullptr;
  IMFShutdown* async_shutdown_ = nullptr;
  UINT32 width_ = 0;
  UINT32 height_ = 0;
  UINT32 fps_ = 30;
  int orientation_ = 0;
  bool mirror_ = false;
  LONG output_stride_ = 0;
  std::string requested_decoder_id_ = "auto";
  std::string notice_;
  bool auto_mode_ = false;
  std::vector<int> auto_gpu_indices_;
  std::size_t auto_gpu_position_ = 0;
  bool hardware_enabled_ = false;
  bool asynchronous_ = false;
  bool output_ready_ = false;
  bool output_info_logged_ = false;
  bool waiting_for_key_frame_ = false;
  bool seen_key_frame_ = false;
  std::uint64_t packets_after_key_frame_ = 0;
  std::uint64_t packets_without_output_ = 0;
  std::uint64_t total_decoded_frames_ = 0;
  bool first_output_logged_ = false;
  bool first_output_failure_logged_ = false;
  ULONGLONG transform_started_ms_ = 0;
  std::uint32_t pending_input_requests_ = 0;
  std::vector<BYTE> codec_config_;
  std::vector<BYTE> last_key_frame_;
  std::uint64_t last_key_frame_timestamp_us_ = 0;
  ID3D11Device* d3d_device_ = nullptr;
  ID3D11DeviceContext* d3d_context_ = nullptr;
  IMFDXGIDeviceManager* device_manager_ = nullptr;
  std::array<GpuReadbackSlot, 3> readback_slots_{};
  std::uint64_t readback_sequence_ = 0;
  bool readback_queue_full_logged_ = false;
  bool readback_error_logged_ = false;
  std::atomic<bool> stop_requested_{false};
  std::mutex shutdown_mutex_;
  bool mf_started_ = false;
};

}  // namespace

ExperimentalPhoneCamClient::ExperimentalPhoneCamClient() {
  winsock_ready_ = WSAStartup(MAKEWORD(2, 2), &winsock_data_) == 0;
}

ExperimentalPhoneCamClient::~ExperimentalPhoneCamClient() {
  Disconnect();
  StopWifiDirectHost();
  if (winsock_ready_) WSACleanup();
}

bool ExperimentalPhoneCamClient::Connect(const std::string& mode,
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
                             std::string* message) {
  if (disconnecting_) {
    if (message) {
      *message = "The previous hardware decoder is still stopping; PhoneCam Link remains responsive, but reconnect must wait";
    }
    return false;
  }
  Disconnect();
  if (!winsock_ready_) {
    if (message) *message = "Windows networking is unavailable";
    return false;
  }

  mode_ = mode;
  decoder_id_ = decoder_id.empty() ? "auto" : decoder_id;
  requested_width_ = width;
  requested_height_ = height;
  requested_fps_ = fps;
  requested_bitrate_ = bitrate;
  requested_orientation_ = orientation;
  requested_mirror_ = mirror;
  control_port_ = control_port;
  video_port_ = video_port;
  stop_ = false;
  frames_ = 0;
  bytes_ = 0;
  rate_start_ms_ = GetTickCount64();

  std::string resolved_host = host;
  if (mode == "adb") {
    resolved_host = "127.0.0.1";
    if (!SetupAdbForwarding(message)) return false;
  }
  if (mode == "wifiDirect") {
    if (wifi_direct_role == "pcHost") {
      RefreshWifiDirectHostState();
      std::lock_guard<std::mutex> lock(wifi_direct_mutex_);
      if (!wifi_direct_active_) {
        if (message) {
          *message = wifi_direct_status_.empty()
              ? "Create the PC-hosted Wi-Fi Direct group and scan its QR code first"
              : wifi_direct_status_;
        }
        return false;
      }
    } else if (!ConnectWifiDirect(
                   wifi_direct_ssid, wifi_direct_passphrase, message)) {
      return false;
    }
    // Roster connections already identify the exact phone. Preserve that
    // address; only the legacy QR/manual flow needs broadcast discovery.
    if (resolved_host.empty()) resolved_host = "auto";
  }
  if (resolved_host.empty() || resolved_host == "auto") {
    if (!DiscoverPhone(&resolved_host, message)) {
      if (mode == "adb") RemoveAdbForwarding();
      SetStatus(message && !message->empty() ? *message : "Phone discovery failed");
      return false;
    }
  }

  {
    std::lock_guard<std::mutex> lock(state_mutex_);
    address_ = resolved_host + ":" + std::to_string(video_port);
    cameras_.clear();
    camera_id_.clear();
  }

  if (!ConnectControl(resolved_host, control_port, message)) {
    if (mode == "adb") RemoveAdbForwarding();
    SetStatus("Connection failed");
    return false;
  }

  {
    std::string ignored_response;
    std::string ignored_error;
    SendCommand("{\"command\":\"registerClient\",\"name\":\"" +
                    JsonEscape(WindowsDeviceName()) + "\"}",
                &ignored_response, &ignored_error);
  }

  connected_ = true;
  // A new viewer adopts the phone profile, without restarting other viewers.
  GetState();
  SetStatus("Connected · starting video");
  video_thread_ = std::thread(&ExperimentalPhoneCamClient::VideoLoop, this,
                              resolved_host, video_port);
  if (message) {
    *message = "Connected; Windows virtual camera is starting.";
  }
  return true;
}

void ExperimentalPhoneCamClient::Disconnect() {
  bool expected = false;
  if (!disconnecting_.compare_exchange_strong(expected, true)) return;
  DecoderTrace("Disconnect requested");
  std::lock_guard<std::mutex> lifecycle_lock(lifecycle_mutex_);
  stop_ = true;
  connected_ = false;
  SetStatus("Disconnecting safely…");
  {
    std::lock_guard<std::mutex> lock(decoder_cancel_mutex_);
    if (decoder_cancel_) decoder_cancel_();
  }
  DecoderTrace("Disconnect decoder cancellation delivered");
  {
    std::lock_guard<std::mutex> lock(control_mutex_);
    CloseSocket(&control_socket_);
  }
  {
    std::lock_guard<std::mutex> lock(video_socket_mutex_);
    CloseSocket(&video_socket_);
  }
  DecoderTrace("Disconnect sockets closed; waiting for video session");
  if (video_thread_.joinable()) video_thread_.join();
  DecoderTrace("Disconnect video session stopped");
  if (mode_ == "adb") RemoveAdbForwarding();
  mode_.clear();
  {
    std::lock_guard<std::mutex> lock(state_mutex_);
    status_ = "Ready";
    address_ = "—";
    cameras_.clear();
    camera_id_.clear();
  }
  frames_ = 0;
  bytes_ = 0;
  disconnecting_ = false;
  DecoderTrace("Disconnect complete");
}

ExperimentalPhoneCamState ExperimentalPhoneCamClient::GetState() {
  RefreshWifiDirectHostState();
  if (connected_) {
    std::string response;
    std::string error;
    if (SendCommand("{\"command\":\"getState\"}", &response, &error)) {
      const std::string remote_camera = JsonString(response, "cameraId");
      if (!remote_camera.empty()) {
        std::lock_guard<std::mutex> lock(state_mutex_);
        camera_id_ = remote_camera;
      }
      {
        std::lock_guard<std::mutex> lock(state_mutex_);
        requested_width_ = JsonInt(response, "width", requested_width_);
        requested_height_ = JsonInt(response, "height", requested_height_);
        requested_fps_ = JsonInt(response, "fps", requested_fps_);
        settings_applying_ = JsonBool(response, "settingsApplying", false);
        settings_notice_ = JsonString(response, "settingsNotice");
        requested_bitrate_ = JsonInt(response, "bitrate", requested_bitrate_);
        requested_orientation_ =
            JsonString(response, "orientation", requested_orientation_);
        requested_mirror_ = JsonBool(response, "mirror", requested_mirror_);
      }
      std::string expected_service;
      { std::lock_guard<std::mutex> lock(state_mutex_); expected_service = service_id_; }
      if (!::phonecam::CanResumeVideoSession(true, JsonBool(response,"running",false),
              expected_service, JsonString(response,"serviceId")))
        EndVideoSession("Phone camera service ended. Click Connect to reconnect.");
    } else if (!stop_) {
      EndVideoSession("Control connection lost. Click Connect to reconnect.");
    }
  }

  ExperimentalPhoneCamState state;
  state.connected = connected_;
  state.frames = frames_;
  ULONGLONG elapsed = std::max<ULONGLONG>(GetTickCount64() - rate_start_ms_, 1);
  state.kbps = static_cast<int>((bytes_.load() * 8ULL) / elapsed);
  {
    std::lock_guard<std::mutex> lock(state_mutex_);
    state.status = status_;
    state.address = address_;
    state.camera_id = camera_id_;
    state.width = requested_width_;
    state.height = requested_height_;
    state.fps = requested_fps_;
    state.settings_applying = connected_ && settings_applying_;
    state.settings_notice = connected_ ? settings_notice_ : "";
    state.bitrate = requested_bitrate_;
    state.orientation = requested_orientation_;
    state.mirror = requested_mirror_;
  }
  {
    std::lock_guard<std::mutex> lock(wifi_direct_mutex_);
    state.wifi_direct_support_known = wifi_direct_support_known_;
    state.wifi_direct_supported = wifi_direct_supported_;
    state.wifi_direct_active = wifi_direct_active_;
    state.wifi_direct_status = wifi_direct_status_;
    state.wifi_direct_ssid = wifi_direct_ssid_;
    state.wifi_direct_passphrase = wifi_direct_passphrase_;
  }
  return state;
}

bool ExperimentalPhoneCamClient::StartWifiDirectHost(std::string* message) {
  const std::wstring script =
      ExecutableDirectory() + L"\\wifi_direct_host.ps1";
  if (GetFileAttributesW(script.c_str()) == INVALID_FILE_ATTRIBUTES) {
    if (message) *message = "The Wi-Fi Direct host component is missing. Reinstall PhoneCam Link.";
    return false;
  }
  const std::wstring runtime = PhoneCamRuntimeDirectory();
  const std::wstring state_file = runtime + L"\\wifi_direct_host.state";
  const std::wstring stop_file = runtime + L"\\wifi_direct_host.stop";
  std::uint64_t launch_id = 0;
  {
    std::lock_guard<std::mutex> lock(wifi_direct_mutex_);
    if (wifi_direct_process_) {
      DWORD exit_code = 0;
      if (GetExitCodeProcess(wifi_direct_process_, &exit_code) &&
          exit_code == STILL_ACTIVE) {
        if (message) {
          *message = wifi_direct_active_
              ? "PC-hosted Wi-Fi Direct is already running"
              : "Checking PC-hosted Wi-Fi Direct support";
        }
        return true;
      }
      CloseHandle(wifi_direct_process_);
      wifi_direct_process_ = nullptr;
    }
    if (wifi_direct_starting_) {
      if (message) *message = "Starting the Wi-Fi Direct capability check";
      return true;
    }
    wifi_direct_state_file_ = state_file;
    wifi_direct_stop_file_ = stop_file;
    DeleteFileW(wifi_direct_state_file_.c_str());
    DeleteFileW(wifi_direct_stop_file_.c_str());
    launch_id = ++wifi_direct_launch_id_;
    wifi_direct_starting_ = true;
    wifi_direct_start_ms_ = GetTickCount64();
    wifi_direct_support_known_ = false;
    wifi_direct_supported_ = false;
    wifi_direct_active_ = false;
    wifi_direct_ssid_.clear();
    wifi_direct_passphrase_.clear();
    wifi_direct_status_ = "Checking PC-hosted Wi-Fi Direct support…";
  }

  std::array<wchar_t, 32768> windows_directory{};
  const UINT windows_length = GetWindowsDirectoryW(
      windows_directory.data(), static_cast<UINT>(windows_directory.size()));
  const std::wstring powershell =
      (windows_length && windows_length < windows_directory.size()
           ? std::wstring(windows_directory.data(), windows_length)
           : L"C:\\Windows") +
      L"\\System32\\WindowsPowerShell\\v1.0\\powershell.exe";
  std::wstring command = L"\"" + powershell +
      L"\" -NoLogo -NoProfile -NonInteractive -ExecutionPolicy Bypass -File \"" +
      script + L"\" -StateFile \"" + state_file +
      L"\" -StopFile \"" + stop_file + L"\" -ParentProcessId " +
      std::to_wstring(GetCurrentProcessId());
  STARTUPINFOW startup{};
  startup.cb = sizeof(startup);
  PROCESS_INFORMATION process{};
  const BOOL created = CreateProcessW(
      powershell.c_str(), command.data(), nullptr, nullptr, FALSE,
      CREATE_NO_WINDOW | CREATE_UNICODE_ENVIRONMENT, nullptr,
      ExecutableDirectory().c_str(), &startup, &process);
  if (!created) {
    std::lock_guard<std::mutex> lock(wifi_direct_mutex_);
    if (launch_id == wifi_direct_launch_id_) {
      wifi_direct_starting_ = false;
      wifi_direct_start_ms_ = 0;
      wifi_direct_support_known_ = true;
      wifi_direct_status_ =
          "Windows PowerShell could not start the Wi-Fi Direct capability check";
    }
    if (message) *message = "Windows PowerShell could not start the Wi-Fi Direct capability check";
    return false;
  }
  CloseHandle(process.hThread);
  {
    std::lock_guard<std::mutex> lock(wifi_direct_mutex_);
    if (launch_id != wifi_direct_launch_id_) {
      TerminateProcess(process.hProcess, 1);
      WaitForSingleObject(process.hProcess, 1000);
      CloseHandle(process.hProcess);
      if (message) *message = "Wi-Fi Direct group creation was cancelled";
      return false;
    }
    wifi_direct_process_ = process.hProcess;
    wifi_direct_starting_ = false;
    if (message) *message = wifi_direct_status_;
  }
  return true;
}

void ExperimentalPhoneCamClient::RefreshWifiDirectHostState() {
  std::lock_guard<std::mutex> lock(wifi_direct_mutex_);
  if (wifi_direct_state_file_.empty()) return;
  const auto values = ReadKeyValueFile(wifi_direct_state_file_);
  if (!values.empty()) {
    const auto status = values.find("status");
    const auto supported = values.find("supported");
    const auto ssid = values.find("ssid");
    const auto passphrase = values.find("passphrase");
    const auto message = values.find("message");
    const std::string status_value =
        status == values.end() ? std::string() : status->second;
    if (supported != values.end() && supported->second != "unknown") {
      wifi_direct_support_known_ = true;
      wifi_direct_supported_ = supported->second == "true";
    }
    wifi_direct_active_ = status_value == "started";
    if (wifi_direct_active_) wifi_direct_start_ms_ = 0;
    wifi_direct_ssid_ = ssid == values.end() ? std::string() : ssid->second;
    wifi_direct_passphrase_ =
        passphrase == values.end() ? std::string() : passphrase->second;
    if (message != values.end() && !message->second.empty()) {
      wifi_direct_status_ = message->second;
    }
  }
  if (wifi_direct_process_) {
    DWORD exit_code = STILL_ACTIVE;
    if (GetExitCodeProcess(wifi_direct_process_, &exit_code) &&
        exit_code != STILL_ACTIVE) {
      CloseHandle(wifi_direct_process_);
      wifi_direct_process_ = nullptr;
      if (wifi_direct_active_) {
        wifi_direct_active_ = false;
        wifi_direct_status_ = "PC-hosted Wi-Fi Direct stopped unexpectedly";
        wifi_direct_ssid_.clear();
        wifi_direct_passphrase_.clear();
        DeleteFileW(wifi_direct_state_file_.c_str());
      } else if (!wifi_direct_support_known_) {
        wifi_direct_support_known_ = true;
        wifi_direct_supported_ = false;
        wifi_direct_status_ =
            "The Wi-Fi Direct helper stopped before Windows returned a result";
      }
      wifi_direct_start_ms_ = 0;
    }
  }
  if (wifi_direct_process_ && !wifi_direct_active_ &&
      wifi_direct_start_ms_ != 0 &&
      GetTickCount64() - wifi_direct_start_ms_ > kWifiDirectHostTimeoutMs) {
    CreateSignalFile(wifi_direct_stop_file_);
    TerminateProcess(wifi_direct_process_, 1);
    WaitForSingleObject(wifi_direct_process_, 1000);
    CloseHandle(wifi_direct_process_);
    wifi_direct_process_ = nullptr;
    wifi_direct_start_ms_ = 0;
    wifi_direct_support_known_ = true;
    wifi_direct_supported_ = false;
    wifi_direct_active_ = false;
    wifi_direct_ssid_.clear();
    wifi_direct_passphrase_.clear();
    wifi_direct_status_ =
        "Windows or the Wi-Fi driver did not respond while creating the group";
    DeleteFileW(wifi_direct_state_file_.c_str());
  }
}

void ExperimentalPhoneCamClient::StopWifiDirectHost() {
  std::lock_guard<std::mutex> lock(wifi_direct_mutex_);
  ++wifi_direct_launch_id_;
  wifi_direct_starting_ = false;
  wifi_direct_start_ms_ = 0;
  if (!wifi_direct_stop_file_.empty()) {
    CreateSignalFile(wifi_direct_stop_file_);
  }
  if (wifi_direct_process_) {
    if (WaitForSingleObject(wifi_direct_process_, 5000) == WAIT_TIMEOUT) {
      TerminateProcess(wifi_direct_process_, 1);
      WaitForSingleObject(wifi_direct_process_, 1000);
    }
    CloseHandle(wifi_direct_process_);
    wifi_direct_process_ = nullptr;
  }
  wifi_direct_active_ = false;
  wifi_direct_ssid_.clear();
  wifi_direct_passphrase_.clear();
  wifi_direct_status_ = "Wi-Fi Direct inactive";
  if (!wifi_direct_state_file_.empty()) DeleteFileW(wifi_direct_state_file_.c_str());
  if (!wifi_direct_stop_file_.empty()) DeleteFileW(wifi_direct_stop_file_.c_str());
}

std::vector<ExperimentalPhoneCamCamera> ExperimentalPhoneCamClient::ListCameras() {
  if (connected_) {
    std::string response;
    std::string error;
    if (SendCommand("{\"command\":\"listCameras\"}", &response, &error)) {
      std::vector<ExperimentalPhoneCamCamera> parsed = ParseCameraList(response);
      std::lock_guard<std::mutex> lock(state_mutex_);
      cameras_ = std::move(parsed);
      if (camera_id_.empty() && !cameras_.empty()) camera_id_ = cameras_.front().id;
    }
  }
  std::lock_guard<std::mutex> lock(state_mutex_);
  return cameras_;
}

std::vector<ExperimentalPhoneCamDecoder> ExperimentalPhoneCamClient::ListDecoders() {
  return EnumerateGpuDecoders();
}

bool ExperimentalPhoneCamClient::SetCamera(const std::string& camera_id,
                               std::string* error) {
  std::string response;
  bool ok = SendCommand("{\"command\":\"setCamera\",\"cameraId\":\"" +
                            JsonEscape(camera_id) + "\"}",
                        &response, error);
  if (ok && JsonBool(response, "ok", false)) {
    std::lock_guard<std::mutex> lock(state_mutex_);
    camera_id_ = camera_id;
    return true;
  }
  if (ok && error) *error = JsonString(response, "error", "Camera switch failed");
  return false;
}

bool ExperimentalPhoneCamClient::SetFocusMode(const std::string& mode,
                                  std::string* error) {
  std::string response;
  bool ok = SendCommand("{\"command\":\"setFocusMode\",\"mode\":\"" +
                            JsonEscape(mode) + "\"}",
                        &response, error);
  if (ok && JsonBool(response, "ok", false)) return true;
  if (ok && error) *error = JsonString(response, "error", "Focus change failed");
  return false;
}

bool ExperimentalPhoneCamClient::TapFocus(double x, double y, std::string* error) {
  std::ostringstream command;
  command << "{\"command\":\"tapFocus\",\"x\":"
          << std::fixed << std::setprecision(4) << x << ",\"y\":" << y << "}";
  std::string response;
  bool ok = SendCommand(command.str(), &response, error);
  if (ok && JsonBool(response, "ok", false)) return true;
  if (ok && error) *error = JsonString(response, "error", "Focus request failed");
  return false;
}

bool ExperimentalPhoneCamClient::ConfigureStream(int width,
                                     int height,
                                     int fps,
                                     int bitrate,
                                     const std::string& orientation,
                                     bool mirror,
                                     std::string* error) {
  std::ostringstream command;
  command << "{\"command\":\"setStreamConfig\",\"width\":" << width
          << ",\"height\":" << height << ",\"fps\":" << fps
          << ",\"bitrate\":" << bitrate << ",\"orientation\":\""
          << JsonEscape(orientation) << "\",\"mirror\":"
          << (mirror ? "true" : "false") << "}";
  std::string response;
  const bool sent = SendCommand(command.str(), &response, error);
  if (!sent || !JsonBool(response, "ok", false)) {
    if (sent && error) {
      *error = JsonString(response, "error", "The phone rejected the stream settings");
    }
    return false;
  }
  {
    std::lock_guard<std::mutex> lock(state_mutex_);
    requested_width_ = width;
    requested_height_ = height;
    requested_fps_ = fps;
    requested_bitrate_ = bitrate;
    requested_orientation_ = orientation;
    requested_mirror_ = mirror;
  }
  return true;
}

bool ExperimentalPhoneCamClient::ConnectControl(const std::string& host,
                                    int port,
                                    std::string* error) {
  std::lock_guard<std::mutex> lock(control_mutex_);
  control_socket_ = CreateConnectedSocket(host, port, 5000, error);
  if (control_socket_ == INVALID_SOCKET) return false;
  std::string hello;
  if (!ReadLine(control_socket_, &hello) || JsonString(hello, "event") != "hello") {
    CloseSocket(&control_socket_);
    if (error) *error = "The phone returned an incompatible control protocol";
    return false;
  }
  { std::lock_guard<std::mutex> lock(state_mutex_); service_id_ = JsonString(hello, "serviceId"); }
  return true;
}

bool ExperimentalPhoneCamClient::SendCommand(const std::string& json,
                                 std::string* response,
                                 std::string* error) {
  std::lock_guard<std::mutex> lock(control_mutex_);
  if (control_socket_ == INVALID_SOCKET) {
    if (error) *error = "Not connected to the phone";
    return false;
  }
  const std::string line = json + "\n";
  if (!SendAll(control_socket_, line.data(), line.size()) ||
      !ReadLine(control_socket_, response)) {
    CloseSocket(&control_socket_);
    if (error) *error = "Control connection lost";
    return false;
  }
  return true;
}

bool ExperimentalPhoneCamClient::ValidateVideoSession(std::string* error) {
  if (stop_ || !connected_) return false;
  std::string response;
  if (!SendCommand("{\"command\":\"getState\"}",&response,error)) return false;
  std::string expected;
  { std::lock_guard<std::mutex> lock(state_mutex_); expected=service_id_; }
  return ::phonecam::CanResumeVideoSession(true,JsonBool(response,"running",false),
      expected,JsonString(response,"serviceId")) && !stop_ && connected_;
}
void ExperimentalPhoneCamClient::EndVideoSession(const std::string& reason) {
  connected_=false;
  if (stop_.exchange(true)) return;
  // Explicit Connect/Disconnect owns joining. Workers must never join themselves.
  { std::lock_guard<std::mutex> lock(video_socket_mutex_); CloseSocket(&video_socket_); }
  { std::lock_guard<std::mutex> lock(decoder_cancel_mutex_); if (decoder_cancel_) decoder_cancel_(); }
  { std::lock_guard<std::mutex> lock(control_mutex_); CloseSocket(&control_socket_); }
  SetStatus(reason);
}

void ExperimentalPhoneCamClient::VideoLoop(std::string host, int port) {
  HRESULT co_result = CoInitializeEx(nullptr, COINIT_MULTITHREADED);
  bool fatal = false;
  while (!stop_ && !fatal && connected_) {
    std::string error;
    // Video retries belong to this live control session, never a restarted host.
    if (!ValidateVideoSession(&error)) {
      if (!stop_) EndVideoSession("Phone connection ended. Click Connect to reconnect.");
      break;
    }
    SOCKET socket = CreateConnectedSocket(host, port, 3000, &error);
    if (socket == INVALID_SOCKET) {
      if (stop_ || !connected_) break;
      SetStatus(error.empty() ? "Waiting for the phone video stream" : error);
      Sleep(300);
      continue;
    }
    {
      std::lock_guard<std::mutex> lock(video_socket_mutex_);
      if (stop_) {
        closesocket(socket);
        break;
      }
      video_socket_ = socket;
    }

    std::uint32_t magic = 0;
    std::uint32_t version = 0;
    std::uint32_t width = 0;
    std::uint32_t height = 0;
    std::uint32_t fps = 0;
    std::uint32_t orientation = 0;
    std::uint32_t mirror = 0;
    std::uint32_t bitrate = 0;
    bool header_ok = ReadBigEndian32(socket, &magic) &&
                     ReadBigEndian32(socket, &version) &&
                     ReadBigEndian32(socket, &width) &&
                     ReadBigEndian32(socket, &height) &&
                     ReadBigEndian32(socket, &fps);
    if (header_ok && version >= 2) {
      header_ok = ReadBigEndian32(socket, &orientation) &&
                  ReadBigEndian32(socket, &mirror) &&
                  ReadBigEndian32(socket, &bitrate);
    }
    std::string video_service_id;
    if (header_ok && version >= 3 && version <= kStreamVersion) {
      std::uint32_t identity_size=0;
      header_ok=ReadBigEndian32(socket,&identity_size);
      if (header_ok && !::phonecam::ValidVideoServiceIdentityLength(identity_size)) {
        EndVideoSession("Invalid phone service identity; connection stopped");
        break;
      }
      if (header_ok) {
        video_service_id.resize(identity_size);
        header_ok=ReadExact(socket,video_service_id.data(),identity_size);
      }
    }
    if (stop_ || !connected_) break;
    const auto header_status = ::phonecam::EvaluateVideoHeader(
        header_ok, magic, version, width, height, fps, kStreamMagic, kStreamVersion);
    if (header_status == ::phonecam::VideoHeaderStatus::incomplete) {
      SetStatus("Waiting for the phone to finish changing camera settings…");
    } else if (header_status == ::phonecam::VideoHeaderStatus::unsupported) {
      SetStatus("Incompatible phone video protocol");
      fatal = true;
    } else {
      std::string expected;
      { std::lock_guard<std::mutex> lock(state_mutex_); expected=service_id_; }
      if ((version>=3 && !::phonecam::CanResumeVideoSession(true,true,expected,video_service_id)) ||
          !ValidateVideoSession(&error)) {
        EndVideoSession("Phone service changed or stopped. Click Connect to reconnect.");
        break;
      }
      {
        std::lock_guard<std::mutex> lock(state_mutex_);
        requested_width_ = static_cast<int>(width);
        requested_height_ = static_cast<int>(height);
        requested_fps_ = static_cast<int>(fps);
        if (bitrate > 0) requested_bitrate_ = static_cast<int>(bitrate);
        requested_mirror_ = mirror != 0;
        requested_orientation_ = orientation == 90
            ? "portraitRight"
            : orientation == 180
                ? "landscapeFlipped"
                : orientation == 270 ? "portraitLeft" : "landscape";
      }
      {
        static std::atomic<std::uint64_t> diagnostic_sequence{0};
        const std::string diagnostic_session = std::to_string(GetCurrentProcessId()) +
            "-" + std::to_string(++diagnostic_sequence) + "-advanced";
        SYSTEMTIME diagnostic_date{};
        GetLocalTime(&diagnostic_date);
        DecoderTrace("Pipeline begin session=" + diagnostic_session +
            " date=" + std::to_string(diagnostic_date.wYear) + "-" +
            std::to_string(diagnostic_date.wMonth) + "-" +
            std::to_string(diagnostic_date.wDay) + " mode=" + mode_ +
            " size=" + std::to_string(width) + "x" + std::to_string(height) +
            " fps=" + std::to_string(fps) + " bitrate=" + std::to_string(bitrate) +
            " orientation=" + std::to_string(orientation) +
            " mirror=" + std::to_string(mirror) + " decoder=" + decoder_id_ +
            " timing_schema=1 nv12_copy=2 scope=receive-to-shared-memory");
        struct EncodedPacket {
          std::vector<BYTE> data;
          std::uint64_t timestamp_us = 0;
          std::uint32_t flags = 0;
          std::uint64_t received_us = 0;
        };
        std::mutex queue_mutex;
        std::condition_variable queue_ready;
        std::deque<EncodedPacket> queue;
        bool receive_done = false;
        bool wait_for_key_frame = false;
        std::atomic<bool> decoder_failed{false};
        std::mutex decoder_start_mutex;
        std::condition_variable decoder_start_ready;
        bool decoder_start_complete = false;
        bool decoder_initialized = false;
        std::string decoder_start_error;
        const std::string selected_decoder_id = decoder_id_;
        std::thread decode_thread([&] {
          const HRESULT decoder_co_result =
              CoInitializeEx(nullptr, COINIT_MULTITHREADED);
          {
            PipelineTiming decode_timing(diagnostic_session, "decode", fps);
            H264Decoder decoder(decode_timing);
            SharedFrameWriter writer(decode_timing, &publish_frames_);
            {
              std::lock_guard<std::mutex> lock(decoder_cancel_mutex_);
              decoder_cancel_ = [&decoder] { decoder.RequestStop(); };
            }
            if (SUCCEEDED(decoder_co_result)) {
              decoder_initialized = decoder.Initialize(
                  width, height, fps, static_cast<int>(orientation),
                  mirror != 0, selected_decoder_id, &decoder_start_error);
            }
            if (FAILED(decoder_co_result)) {
              decoder_start_error =
                  "The video decoder thread could not initialize Windows COM";
            }
            {
              std::lock_guard<std::mutex> lock(decoder_start_mutex);
              decoder_start_complete = true;
            }
            decoder_start_ready.notify_one();

            if (decoder_initialized) {
              while (true) {
                EncodedPacket packet;
                {
                  std::unique_lock<std::mutex> lock(queue_mutex);
                  queue_ready.wait(lock, [&] {
                    return receive_done || !queue.empty() || stop_;
                  });
                  if (receive_done || stop_) {
                    decode_timing.Count(PipelineCounter::shutdown_discarded, queue.size());
                    queue.clear();
                    break;
                  }
                  packet = std::move(queue.front());
                  queue.pop_front();
                }
                decode_timing.Measure(PipelineMetric::queue_wait,
                                      PipelineNowUs() - packet.received_us);
                decode_timing.Count(PipelineCounter::decode_calls);
                const auto decode_started = PipelineNowUs();
                std::uint64_t decoded = 0;
                const bool decode_ok = decoder.Decode(packet.data.data(),
                                    static_cast<DWORD>(packet.data.size()),
                                    packet.timestamp_us, packet.flags, &writer,
                                    &decoded);
                decode_timing.Measure(PipelineMetric::decode_call,
                                      PipelineNowUs() - decode_started);
                ReportPipeline(decode_timing);
                if (!decode_ok) {
                  if (!stop_) decode_timing.Count(PipelineCounter::decode_failures);
                  decoder_failed = true;
                  if (!stop_) SetStatus(
                      "All selected video decoder methods failed; connection stopped");
                  break;
                }
                const std::string notice = decoder.TakeNotice();
                if (!notice.empty()) SetStatus(notice);
                if (decoded) frames_ += decoded;
              }
            }
            {
              std::lock_guard<std::mutex> lock(decoder_cancel_mutex_);
              decoder_cancel_ = nullptr;
            }
            ReportPipeline(decode_timing, true);
            // H264Decoder and SharedFrameWriter are destroyed here, on the
            // same MTA thread that created and used the hardware transform.
          }
          if (SUCCEEDED(decoder_co_result)) CoUninitialize();
        });

        {
          std::unique_lock<std::mutex> lock(decoder_start_mutex);
          decoder_start_ready.wait(lock, [&] { return decoder_start_complete; });
        }
        if (!decoder_initialized) {
          decoder_failed = true;
          if (!stop_) SetStatus(decoder_start_error.empty()
                        ? "Windows could not initialize the video decoder"
                        : decoder_start_error);
        } else if (!stop_) {
          SetStatus("Streaming to the Windows virtual camera");
        }
        PipelineTiming receive_timing(diagnostic_session, "receive", fps);
        while (!stop_ && !decoder_failed && decoder_initialized) {
          const auto read_started = PipelineNowUs();
          std::uint32_t length = 0;
          EncodedPacket packet;
          if (!ReadBigEndian32(socket, &length) ||
              !ReadBigEndian64(socket, &packet.timestamp_us) ||
              !ReadBigEndian32(socket, &packet.flags)) break;
          if (length == 0 || length > 32 * 1024 * 1024) break;
          packet.data.resize(length);
          const auto payload_started = PipelineNowUs();
          if (!ReadExact(socket, packet.data.data(), packet.data.size())) break;
          packet.received_us = PipelineNowUs();
          receive_timing.Measure(PipelineMetric::payload_read, packet.received_us - payload_started);
          receive_timing.Measure(PipelineMetric::packet_read, packet.received_us - read_started);
          receive_timing.Received(packet.received_us, packet.timestamp_us,
                                  length, (packet.flags & 2u) != 0);
          bytes_ += length;
          const bool key_frame = (packet.flags & 1u) != 0;
          const bool codec_config = (packet.flags & 2u) != 0;
          bool request_key_frame = false;
          {
            std::lock_guard<std::mutex> lock(queue_mutex);
            if (wait_for_key_frame && !key_frame && !codec_config) {
              receive_timing.Count(PipelineCounter::wait_key_discarded);
            } else {
              if (key_frame) wait_for_key_frame = false;
              if (queue.size() >= 6) {
                receive_timing.Count(PipelineCounter::queue_overflows);
                receive_timing.Count(PipelineCounter::queue_discarded, queue.size());
                queue.clear();
                wait_for_key_frame = !key_frame;
                request_key_frame = wait_for_key_frame;
              }
              if (!wait_for_key_frame || key_frame || codec_config) {
                queue.push_back(std::move(packet));
                receive_timing.Peak(PipelineCounter::queue_peak, queue.size());
              } else {
                receive_timing.Count(PipelineCounter::wait_key_discarded);
              }
            }
          }
          queue_ready.notify_one();
          if (request_key_frame) {
            receive_timing.Count(PipelineCounter::key_requests);
            PipelineTimer request_timer(receive_timing, PipelineMetric::key_request);
            std::string ignored_response;
            std::string ignored_error;
            SendCommand("{\"command\":\"requestKeyFrame\"}",
                        &ignored_response, &ignored_error);
          }
          ReportPipeline(receive_timing);
        }
        ReportPipeline(receive_timing, true);
        {
          std::lock_guard<std::mutex> lock(queue_mutex);
          receive_done = true;
        }
        queue_ready.notify_all();
        decode_thread.join();
        if (decoder_failed) {
          fatal = true;
          connected_ = false;
        }
      }
    }

    {
      std::lock_guard<std::mutex> lock(video_socket_mutex_);
      if (video_socket_ == socket) {
        closesocket(video_socket_);
        video_socket_ = INVALID_SOCKET;
      }
    }
    if (!stop_ && !fatal) {
      SetStatus("Reconnecting video after a stream change…");
      Sleep(150);
    }
  }
  if (fatal && !stop_) connected_ = false;
  if (SUCCEEDED(co_result)) CoUninitialize();
}

void ExperimentalPhoneCamClient::CloseSocket(SOCKET* socket) {
  if (!socket || *socket == INVALID_SOCKET) return;
  shutdown(*socket, SD_BOTH);
  closesocket(*socket);
  *socket = INVALID_SOCKET;
}

void ExperimentalPhoneCamClient::SetStatus(const std::string& status) {
  std::lock_guard<std::mutex> lock(state_mutex_);
  status_ = status;
}

bool ExperimentalPhoneCamClient::SetupAdbForwarding(std::string* error) {
  const std::wstring adb = ExecutableDirectory() + L"\\platform-tools\\adb.exe";
  if (GetFileAttributesW(adb.c_str()) == INVALID_FILE_ATTRIBUTES) {
    if (error) *error = "Bundled ADB was not found. Reinstall PhoneCam Link.";
    return false;
  }
  if (!RunHiddenProcess(adb, L"get-state", 12000)) {
    if (error) {
      *error = "ADB device unavailable. Enable USB debugging, unlock the phone, "
               "and accept the computer authorization prompt.";
    }
    return false;
  }
  if (!RunHiddenProcess(adb, L"forward tcp:27183 tcp:27183", 8000) ||
      !RunHiddenProcess(adb, L"forward tcp:27184 tcp:27184", 8000)) {
    if (error) *error = "ADB could not create the PhoneCam port forwards";
    return false;
  }
  return true;
}

void ExperimentalPhoneCamClient::RemoveAdbForwarding() {
  const std::wstring adb = ExecutableDirectory() + L"\\platform-tools\\adb.exe";
  if (GetFileAttributesW(adb.c_str()) == INVALID_FILE_ATTRIBUTES) return;
  RunHiddenProcess(adb, L"forward --remove tcp:27183", 3000);
  RunHiddenProcess(adb, L"forward --remove tcp:27184", 3000);
}

std::vector<ExperimentalPhoneCamDevice> ExperimentalPhoneCamClient::DiscoverPhones(int timeout_ms) {
  std::lock_guard<std::mutex> discovery_lock(discovery_mutex_);
  std::vector<ExperimentalPhoneCamDevice> devices;
  SOCKET discovery = socket(AF_INET, SOCK_DGRAM, IPPROTO_UDP);
  if (discovery == INVALID_SOCKET) return devices;
  BOOL broadcast = TRUE;
  BOOL reuse = TRUE;
  setsockopt(discovery, SOL_SOCKET, SO_BROADCAST,
             reinterpret_cast<const char*>(&broadcast), sizeof(broadcast));
  setsockopt(discovery, SOL_SOCKET, SO_REUSEADDR,
             reinterpret_cast<const char*>(&reuse), sizeof(reuse));
  sockaddr_in local{};
  local.sin_family = AF_INET;
  local.sin_addr.s_addr = htonl(INADDR_ANY);
  local.sin_port = htons(kDiscoveryPort);
  if (bind(discovery, reinterpret_cast<sockaddr*>(&local), sizeof(local)) ==
      SOCKET_ERROR) {
    local.sin_port = 0;
    if (bind(discovery, reinterpret_cast<sockaddr*>(&local), sizeof(local)) ==
        SOCKET_ERROR) {
      closesocket(discovery);
      return devices;
    }
  }

  std::vector<IN_ADDR> destinations;
  IN_ADDR universal{};
  universal.s_addr = htonl(INADDR_BROADCAST);
  destinations.push_back(universal);

  ULONG adapter_size = 16 * 1024;
  std::vector<BYTE> adapter_buffer(adapter_size);
  auto* adapters = reinterpret_cast<IP_ADAPTER_ADDRESSES*>(adapter_buffer.data());
  ULONG adapter_result = GetAdaptersAddresses(
      AF_INET, GAA_FLAG_SKIP_ANYCAST | GAA_FLAG_SKIP_MULTICAST |
                   GAA_FLAG_SKIP_DNS_SERVER,
      nullptr, adapters, &adapter_size);
  if (adapter_result == ERROR_BUFFER_OVERFLOW) {
    adapter_buffer.resize(adapter_size);
    adapters = reinterpret_cast<IP_ADAPTER_ADDRESSES*>(adapter_buffer.data());
    adapter_result = GetAdaptersAddresses(
        AF_INET, GAA_FLAG_SKIP_ANYCAST | GAA_FLAG_SKIP_MULTICAST |
                     GAA_FLAG_SKIP_DNS_SERVER,
        nullptr, adapters, &adapter_size);
  }
  if (adapter_result == NO_ERROR) {
    for (auto* adapter = adapters; adapter; adapter = adapter->Next) {
      if (adapter->OperStatus != IfOperStatusUp) continue;
      for (auto* unicast = adapter->FirstUnicastAddress; unicast;
           unicast = unicast->Next) {
        if (!unicast->Address.lpSockaddr ||
            unicast->Address.lpSockaddr->sa_family != AF_INET ||
            unicast->OnLinkPrefixLength > 32) continue;
        const auto* address = reinterpret_cast<const sockaddr_in*>(
            unicast->Address.lpSockaddr);
        const std::uint32_t value = ntohl(address->sin_addr.s_addr);
        const std::uint32_t prefix = unicast->OnLinkPrefixLength;
        const std::uint32_t mask = prefix == 0 ? 0 : 0xffffffffu << (32 - prefix);
        IN_ADDR destination{};
        destination.s_addr = htonl((value & mask) | ~mask);
        destinations.push_back(destination);
      }
    }
  }

  const ULONGLONG deadline =
      GetTickCount64() + static_cast<ULONGLONG>(std::max(timeout_ms, 250));
  ULONGLONG next_request = 0;
  std::map<std::string, ExperimentalPhoneCamDevice> discovered;
  while (GetTickCount64() < deadline) {
    const ULONGLONG now = GetTickCount64();
    if (now >= next_request) {
      for (const IN_ADDR destination : destinations) {
        sockaddr_in target{};
        target.sin_family = AF_INET;
        target.sin_port = htons(kDiscoveryPort);
        target.sin_addr = destination;
        sendto(discovery, kDiscoveryRequest,
               static_cast<int>(std::strlen(kDiscoveryRequest)), 0,
               reinterpret_cast<const sockaddr*>(&target), sizeof(target));
      }
      next_request = now + 700;
    }
    fd_set readable;
    FD_ZERO(&readable);
    FD_SET(discovery, &readable);
    timeval timeout{0, 250000};
    if (select(0, &readable, nullptr, nullptr, &timeout) <= 0) continue;
    std::array<char, 4096> response{};
    sockaddr_in source{};
    int source_length = sizeof(source);
    const int received = recvfrom(
        discovery, response.data(), static_cast<int>(response.size() - 1), 0,
        reinterpret_cast<sockaddr*>(&source), &source_length);
    if (received <= 0) continue;
    const std::string text(response.data(), received);
    if (text.rfind("PCL2 ", 0) != 0) continue;
    std::array<char, INET_ADDRSTRLEN> address{};
    if (inet_ntop(AF_INET, &source.sin_addr, address.data(),
                  static_cast<DWORD>(address.size()))) {
      const std::string host = address.data();
      const std::string json = text.substr(5);
      ExperimentalPhoneCamDevice device;
      device.address = host;
      device.name = JsonString(json, "deviceName", "Android phone");
      device.status = JsonString(json, "status", "Available");
      discovered[host] = std::move(device);
    }
  }
  closesocket(discovery);
  for (auto& entry : discovered) devices.push_back(std::move(entry.second));
  return devices;
}

bool ExperimentalPhoneCamClient::DiscoverPhone(std::string* host, std::string* error) {
  if (!host) return false;
  const auto devices = DiscoverPhones(8000);
  if (!devices.empty()) {
    *host = devices.front().address;
    return true;
  }
  if (error) {
    *error = "No PhoneCam host responded. On Android, confirm the Wi-Fi Direct group is connected and tap Start Camera, then refresh Available devices.";
  }
  return false;
}

bool ExperimentalPhoneCamClient::ConnectWifiDirect(const std::string& ssid,
                                       const std::string& passphrase,
                                       std::string* error) {
  if (ssid.empty() || passphrase.size() < 8) {
    if (error) *error = "Enter the Wi-Fi Direct SSID and passphrase shown by the phone";
    return false;
  }
  HANDLE client = nullptr;
  DWORD negotiated = 0;
  if (WlanOpenHandle(2, nullptr, &negotiated, &client) != ERROR_SUCCESS) {
    if (error) *error = "Windows WLAN service is unavailable";
    return false;
  }
  PWLAN_INTERFACE_INFO_LIST interfaces = nullptr;
  if (WlanEnumInterfaces(client, nullptr, &interfaces) != ERROR_SUCCESS ||
      !interfaces || interfaces->dwNumberOfItems == 0) {
    if (interfaces) WlanFreeMemory(interfaces);
    WlanCloseHandle(client, nullptr);
    if (error) *error = "No Windows Wi-Fi adapter is available";
    return false;
  }

  const std::wstring profile_name = Utf8ToWide(ssid);
  for (DWORD index = 0; index < interfaces->dwNumberOfItems; ++index) {
    const WLAN_INTERFACE_INFO& info = interfaces->InterfaceInfo[index];
    if (info.isState != wlan_interface_state_connected) continue;
    DWORD size = 0;
    PVOID data = nullptr;
    WLAN_OPCODE_VALUE_TYPE type{};
    if (WlanQueryInterface(client, &info.InterfaceGuid,
                           wlan_intf_opcode_current_connection, nullptr,
                           &size, &data, &type) == ERROR_SUCCESS && data) {
      const auto* attributes =
          static_cast<const WLAN_CONNECTION_ATTRIBUTES*>(data);
      const bool already_connected =
          profile_name == attributes->strProfileName;
      WlanFreeMemory(data);
      if (already_connected) {
        WlanFreeMemory(interfaces);
        WlanCloseHandle(client, nullptr);
        return true;
      }
    }
  }
  const std::wstring profile =
      L"<?xml version=\"1.0\"?><WLANProfile xmlns=\"http://www.microsoft.com/networking/WLAN/profile/v1\"><name>" +
      XmlEscape(profile_name) + L"</name><SSIDConfig><SSID><name>" +
      XmlEscape(profile_name) + L"</name></SSID></SSIDConfig><connectionType>ESS</connectionType><connectionMode>manual</connectionMode><MSM><security><authEncryption><authentication>WPA2PSK</authentication><encryption>AES</encryption><useOneX>false</useOneX></authEncryption><sharedKey><keyType>passPhrase</keyType><protected>false</protected><keyMaterial>" +
      XmlEscape(Utf8ToWide(passphrase)) +
      L"</keyMaterial></sharedKey></security></MSM></WLANProfile>";

  bool connected = false;
  for (DWORD index = 0; index < interfaces->dwNumberOfItems && !connected; ++index) {
    const WLAN_INTERFACE_INFO& info = interfaces->InterfaceInfo[index];
    WlanScan(client, &info.InterfaceGuid, nullptr, nullptr, nullptr);
    Sleep(1200);
    DWORD reason = 0;
    if (WlanSetProfile(client, &info.InterfaceGuid, WLAN_PROFILE_USER,
                       profile.c_str(), nullptr, TRUE, nullptr,
                       &reason) != ERROR_SUCCESS) continue;
    WLAN_CONNECTION_PARAMETERS parameters{};
    parameters.wlanConnectionMode = wlan_connection_mode_profile;
    parameters.strProfile = profile_name.c_str();
    parameters.dot11BssType = dot11_BSS_type_infrastructure;
    if (WlanConnect(client, &info.InterfaceGuid, &parameters, nullptr) !=
        ERROR_SUCCESS) continue;
    for (int attempt = 0; attempt < 30 && !connected; ++attempt) {
      Sleep(300);
      DWORD size = 0;
      PVOID data = nullptr;
      WLAN_OPCODE_VALUE_TYPE type{};
      if (WlanQueryInterface(client, &info.InterfaceGuid,
                             wlan_intf_opcode_current_connection, nullptr,
                             &size, &data, &type) == ERROR_SUCCESS && data) {
        const auto* attributes =
            static_cast<const WLAN_CONNECTION_ATTRIBUTES*>(data);
        connected = attributes->isState == wlan_interface_state_connected &&
                    profile_name == attributes->strProfileName;
        WlanFreeMemory(data);
      }
    }
  }
  WlanFreeMemory(interfaces);
  WlanCloseHandle(client, nullptr);
  if (!connected && error) {
    *error = "Windows could not join the phone-created Wi-Fi Direct group. Recreate the group on Android, refresh the credentials, and verify the PC Wi-Fi adapter supports WPA2.";
  }
  return connected;
}

bool ExperimentalPhoneCamClient::JoinWifiDirectGroup(const std::string& ssid,
                                         const std::string& passphrase,
                                         std::string* error) {
  if (!ConnectWifiDirect(ssid, passphrase, error)) return false;
  {
    std::lock_guard<std::mutex> lock(wifi_direct_mutex_);
    wifi_direct_support_known_ = true;
    wifi_direct_supported_ = true;
    wifi_direct_active_ = true;
    wifi_direct_ssid_ = ssid;
    wifi_direct_passphrase_.clear();
    wifi_direct_status_ = "Joined the Android-hosted Wi-Fi Direct group";
  }
  if (error) *error = "Joined the Android-hosted Wi-Fi Direct group";
  return true;
}

bool ExperimentalPhoneCamClient::LeaveWifiDirectGroup(const std::string& ssid,
                                          std::string* message) {
  HANDLE client = nullptr;
  DWORD negotiated = 0;
  if (WlanOpenHandle(2, nullptr, &negotiated, &client) != ERROR_SUCCESS) {
    if (message) *message = "Windows WLAN service is unavailable";
    return false;
  }
  PWLAN_INTERFACE_INFO_LIST interfaces = nullptr;
  bool disconnected = false;
  if (WlanEnumInterfaces(client, nullptr, &interfaces) == ERROR_SUCCESS &&
      interfaces) {
    for (DWORD index = 0; index < interfaces->dwNumberOfItems; ++index) {
      const auto& info = interfaces->InterfaceInfo[index];
      if (info.isState != wlan_interface_state_connected) continue;
      DWORD size = 0;
      PVOID data = nullptr;
      WLAN_OPCODE_VALUE_TYPE type{};
      if (WlanQueryInterface(client, &info.InterfaceGuid,
                             wlan_intf_opcode_current_connection, nullptr,
                             &size, &data, &type) == ERROR_SUCCESS && data) {
        const auto* attributes =
            static_cast<const WLAN_CONNECTION_ATTRIBUTES*>(data);
        const bool matches = Utf8ToWide(ssid) == attributes->strProfileName;
        WlanFreeMemory(data);
        if (matches && WlanDisconnect(client, &info.InterfaceGuid, nullptr) ==
                           ERROR_SUCCESS) {
          disconnected = true;
        }
      }
    }
    WlanFreeMemory(interfaces);
  }
  WlanCloseHandle(client, nullptr);
  {
    std::lock_guard<std::mutex> lock(wifi_direct_mutex_);
    wifi_direct_active_ = false;
    wifi_direct_ssid_.clear();
    wifi_direct_passphrase_.clear();
    wifi_direct_status_ = "Wi-Fi Direct inactive";
  }
  if (message) {
    *message = disconnected ? "Left the Wi-Fi Direct group"
                            : "No joined Wi-Fi Direct group was active";
  }
  return true;
}

bool ExperimentalLaunchPhoneCamVirtualCameraHost() {
  const std::wstring executable =
      ExecutableDirectory() + L"\\PhoneCamVirtualCameraHost.exe";
  if (GetFileAttributesW(executable.c_str()) == INVALID_FILE_ATTRIBUTES) {
    return false;
  }
  std::wstring command = L"\"" + executable + L"\" --parent " +
                         std::to_wstring(GetCurrentProcessId());
  STARTUPINFOW startup{};
  startup.cb = sizeof(startup);
  PROCESS_INFORMATION process{};
  BOOL created = CreateProcessW(
      executable.c_str(), command.data(), nullptr, nullptr, FALSE,
      CREATE_NO_WINDOW | CREATE_UNICODE_ENVIRONMENT, nullptr,
      ExecutableDirectory().c_str(), &startup, &process);
  if (!created) return false;
  CloseHandle(process.hThread);
  CloseHandle(process.hProcess);
  return true;
}
