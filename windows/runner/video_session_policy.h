#pragma once
#include <string>
#include <cstdint>
namespace phonecam {
inline bool ValidVideoServiceIdentityLength(std::uint32_t bytes) { return bytes > 0 && bytes <= 128; }
inline bool CanResumeVideoSession(bool control_alive,bool phone_running,
    const std::string& expected,const std::string& actual) {
  return control_alive && phone_running && expected==actual;
}
}
