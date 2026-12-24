#pragma once
#include <windows.h>
#include <string>
#include <stdexcept>

namespace ui_settings {
inline bool Valid(const std::string& mode) {
  return mode == "system" || mode == "light" || mode == "dark";
}
inline std::string Load() {
  wchar_t value[16]{}; DWORD bytes = sizeof(value);
  if (RegGetValueW(HKEY_CURRENT_USER, L"Software\\Aditusan\\TakaCam", L"ThemeMode",
      RRF_RT_REG_SZ, nullptr, value, &bytes) != ERROR_SUCCESS) return "system";
  const std::wstring wide(value);
  if (wide == L"light") return "light";
  if (wide == L"dark") return "dark";
  return "system";
}
inline void Save(const std::string& mode) {
  if (!Valid(mode)) throw std::invalid_argument("Choose System, Light or Dark.");
  const std::wstring wide(mode.begin(), mode.end());
  if (RegSetKeyValueW(HKEY_CURRENT_USER, L"Software\\Aditusan\\TakaCam", L"ThemeMode",
      REG_SZ, wide.c_str(), static_cast<DWORD>((wide.size()+1)*sizeof(wchar_t))) != ERROR_SUCCESS)
    throw std::runtime_error("Windows could not save the appearance setting.");
}
}
