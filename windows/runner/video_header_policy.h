#pragma once
#include <cstdint>

namespace phonecam {
enum class VideoHeaderStatus { incomplete, unsupported, ready };
inline VideoHeaderStatus EvaluateVideoHeader(bool complete, std::uint32_t magic,
    std::uint32_t version, std::uint32_t width, std::uint32_t height,
    std::uint32_t fps, std::uint32_t expected_magic, std::uint32_t max_version) {
  if (!complete) return VideoHeaderStatus::incomplete;
  if (magic != expected_magic || version < 1 || version > max_version ||
      width == 0 || height == 0 || width > 3840 || height > 2160 ||
      (width & 1u) || (height & 1u) || fps < 1 || fps > 120)
    return VideoHeaderStatus::unsupported;
  return VideoHeaderStatus::ready;
}
}  // namespace phonecam
