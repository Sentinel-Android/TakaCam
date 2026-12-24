#pragma once

#include <algorithm>
#include <cstddef>
#include <cstdint>
#include <cstring>
#include <vector>

#if !defined(PHONECAM_NV12_FORCE_SCALAR) && (defined(__SSE2__) || defined(_M_X64) || (defined(_M_IX86_FP) && _M_IX86_FP >= 2))
#include <emmintrin.h>
#define PHONECAM_NV12_SSE2 1
#endif

namespace phonecam {

inline int Nv12Rotation(int orientation) {
  const int rotation = ((orientation % 360) + 360) % 360;
  // Match the existing default for non-right-angle values.
  return rotation == 90 || rotation == 180 || rotation == 270 ? rotation : 0;
}

inline bool Nv12NeedsTransform(int orientation, bool mirror) {
  return Nv12Rotation(orientation) != 0 || mirror;
}

inline bool Nv12IsPacked(std::uint32_t width, std::uint32_t height,
                         std::uint32_t stride, std::uint32_t storage_height) {
  return stride == width && storage_height == height;
}

namespace nv12_detail {

// UV is a two-byte pixel: U and V must travel together when mirrored/rotated.
template <std::size_t Bytes>
inline void CopyPixel(std::uint8_t* destination, const std::uint8_t* source) {
  std::memcpy(destination, source, Bytes);
}

#ifdef PHONECAM_NV12_SSE2
template <std::size_t Bytes>
inline __m128i ReversePixels(__m128i value) {
  if constexpr (Bytes == 1) {
    value = _mm_or_si128(_mm_slli_epi16(value, 8), _mm_srli_epi16(value, 8));
  }
  value = _mm_shuffle_epi32(value, _MM_SHUFFLE(0, 1, 2, 3));
  return _mm_or_si128(_mm_slli_epi32(value, 16), _mm_srli_epi32(value, 16));
}

template <std::size_t Bytes, bool ReverseRows, bool ReverseColumns>
inline void TransposeTile(const std::uint8_t* source, std::uint32_t width,
                          std::uint32_t height, std::uint32_t x,
                          std::uint32_t y, std::uint8_t* destination) {
  const auto load = [&](std::uint32_t i) {
    const auto sy = ReverseRows ? height - 1 - (x + i) : x + i;
    const auto sx = ReverseColumns ? width - y - 8 : y;
    const auto* data = source + (static_cast<std::size_t>(sy) * width + sx) * Bytes;
    __m128i value;
    if constexpr (Bytes == 1) {
      value = _mm_loadl_epi64(reinterpret_cast<const __m128i*>(data));
      if constexpr (ReverseColumns) {
        // Reverse only the loaded eight bytes; upper lanes are zero.
        value = _mm_or_si128(_mm_slli_epi16(value, 8), _mm_srli_epi16(value, 8));
        value = _mm_shufflelo_epi16(value, _MM_SHUFFLE(0, 1, 2, 3));
      }
    } else {
      value = _mm_loadu_si128(reinterpret_cast<const __m128i*>(data));
      if constexpr (ReverseColumns) value = ReversePixels<2>(value);
    }
    return value;
  };
  const __m128i r0=load(0), r1=load(1), r2=load(2), r3=load(3);
  const __m128i r4=load(4), r5=load(5), r6=load(6), r7=load(7);
  const auto store = [&](std::uint32_t row, __m128i value) {
    auto* data = destination +
        (static_cast<std::size_t>(y + row) * height + x) * Bytes;
    if constexpr (Bytes == 1) _mm_storel_epi64(reinterpret_cast<__m128i*>(data), value);
    else _mm_storeu_si128(reinterpret_cast<__m128i*>(data), value);
  };
  if constexpr (Bytes == 1) {
    const auto t0=_mm_unpacklo_epi8(r0,r1), t1=_mm_unpacklo_epi8(r2,r3);
    const auto t2=_mm_unpacklo_epi8(r4,r5), t3=_mm_unpacklo_epi8(r6,r7);
    const auto u0=_mm_unpacklo_epi16(t0,t1), u1=_mm_unpackhi_epi16(t0,t1);
    const auto u2=_mm_unpacklo_epi16(t2,t3), u3=_mm_unpackhi_epi16(t2,t3);
    const auto v0=_mm_unpacklo_epi32(u0,u2), v1=_mm_unpackhi_epi32(u0,u2);
    const auto v2=_mm_unpacklo_epi32(u1,u3), v3=_mm_unpackhi_epi32(u1,u3);
    store(0,v0); store(1,_mm_srli_si128(v0,8));
    store(2,v1); store(3,_mm_srli_si128(v1,8));
    store(4,v2); store(5,_mm_srli_si128(v2,8));
    store(6,v3); store(7,_mm_srli_si128(v3,8));
  } else {
    const auto t0=_mm_unpacklo_epi16(r0,r1), t1=_mm_unpacklo_epi16(r2,r3);
    const auto t2=_mm_unpacklo_epi16(r4,r5), t3=_mm_unpacklo_epi16(r6,r7);
    const auto t4=_mm_unpackhi_epi16(r0,r1), t5=_mm_unpackhi_epi16(r2,r3);
    const auto t6=_mm_unpackhi_epi16(r4,r5), t7=_mm_unpackhi_epi16(r6,r7);
    const auto u0=_mm_unpacklo_epi32(t0,t1), u1=_mm_unpackhi_epi32(t0,t1);
    const auto u2=_mm_unpacklo_epi32(t2,t3), u3=_mm_unpackhi_epi32(t2,t3);
    const auto u4=_mm_unpacklo_epi32(t4,t5), u5=_mm_unpackhi_epi32(t4,t5);
    const auto u6=_mm_unpacklo_epi32(t6,t7), u7=_mm_unpackhi_epi32(t6,t7);
    store(0,_mm_unpacklo_epi64(u0,u2)); store(1,_mm_unpackhi_epi64(u0,u2));
    store(2,_mm_unpacklo_epi64(u1,u3)); store(3,_mm_unpackhi_epi64(u1,u3));
    store(4,_mm_unpacklo_epi64(u4,u6)); store(5,_mm_unpackhi_epi64(u4,u6));
    store(6,_mm_unpacklo_epi64(u5,u7)); store(7,_mm_unpackhi_epi64(u5,u7));
  }
}
#endif

template <std::size_t Bytes, bool ReverseRows, bool ReverseColumns>
void Transpose(const std::uint8_t* source, std::uint32_t width,
               std::uint32_t height, std::uint8_t* destination) {
#ifdef PHONECAM_NV12_SSE2
  constexpr std::uint32_t tile = 8;
#else
  constexpr std::uint32_t tile = 32;
#endif
  // Output dimensions are height x width. Tiling reuses nearby source cache
  // lines instead of traversing an entire UHD column for each output row.
  for (std::uint32_t y0 = 0; y0 < width; y0 += tile) {
    for (std::uint32_t x0 = 0; x0 < height; x0 += tile) {
      const auto y_end = std::min(width, y0 + tile);
      const auto x_end = std::min(height, x0 + tile);
#ifdef PHONECAM_NV12_SSE2
      if (y_end - y0 == 8 && x_end - x0 == 8) {
        TransposeTile<Bytes, ReverseRows, ReverseColumns>(
            source, width, height, x0, y0, destination);
        continue;
      }
#endif
      for (auto y = y0; y < y_end; ++y) {
        const auto source_x = ReverseColumns ? width - 1 - y : y;
        auto* out = destination +
            (static_cast<std::size_t>(y) * height + x0) * Bytes;
        for (auto x = x0; x < x_end; ++x) {
          const auto source_y = ReverseRows ? height - 1 - x : x;
          CopyPixel<Bytes>(out, source +
              (static_cast<std::size_t>(source_y) * width + source_x) * Bytes);
          out += Bytes;
        }
      }
    }
  }
}

template <std::size_t Bytes>
void TransformPlane(const std::uint8_t* source, std::uint32_t width,
                    std::uint32_t height, int rotation, bool mirror,
                    std::uint8_t* destination) {
  if (rotation == 90) {
    if (mirror) Transpose<Bytes, false, false>(source, width, height, destination);
    else Transpose<Bytes, true, false>(source, width, height, destination);
    return;
  }
  if (rotation == 270) {
    if (mirror) Transpose<Bytes, true, true>(source, width, height, destination);
    else Transpose<Bytes, false, true>(source, width, height, destination);
    return;
  }
  const bool reverse_y = rotation == 180;
  const bool reverse_x = reverse_y != mirror;
  for (std::uint32_t y = 0; y < height; ++y) {
    const auto source_y = reverse_y ? height - 1 - y : y;
    const auto* row = source + static_cast<std::size_t>(source_y) * width * Bytes;
    auto* out = destination + static_cast<std::size_t>(y) * width * Bytes;
    if (!reverse_x) {
      std::memcpy(out, row, static_cast<std::size_t>(width) * Bytes);
    } else {
      std::uint32_t x = 0;
#ifdef PHONECAM_NV12_SSE2
      constexpr std::uint32_t group = 16 / Bytes;
      for (; x + group <= width; x += group) {
        const auto value = _mm_loadu_si128(reinterpret_cast<const __m128i*>(
            row + static_cast<std::size_t>(width - x - group) * Bytes));
        _mm_storeu_si128(reinterpret_cast<__m128i*>(
            out + static_cast<std::size_t>(x) * Bytes), ReversePixels<Bytes>(value));
      }
#endif
      for (; x < width; ++x) {
        CopyPixel<Bytes>(out + static_cast<std::size_t>(x) * Bytes,
                        row + static_cast<std::size_t>(width - 1 - x) * Bytes);
      }
    }
  }
}

}  // namespace nv12_detail

// Source and scratch must not alias. Both clients pass decoder memory and an
// independently owned reusable writer buffer. No resampling/color conversion.
inline void TransformNv12Into(const std::uint8_t* source, std::uint32_t width,
                              std::uint32_t height, int orientation, bool mirror,
                              std::vector<std::uint8_t>& scratch,
                              std::uint32_t* output_width,
                              std::uint32_t* output_height) {
  const int rotation = Nv12Rotation(orientation);
  const bool swap = rotation == 90 || rotation == 270;
  *output_width = swap ? height : width;
  *output_height = swap ? width : height;
  const auto pixels = static_cast<std::size_t>(width) * height;
  scratch.resize(pixels * 3 / 2);
  nv12_detail::TransformPlane<1>(source, width, height, rotation, mirror, scratch.data());
  nv12_detail::TransformPlane<2>(source + pixels, width / 2, height / 2,
                                rotation, mirror, scratch.data() + pixels);
}

}  // namespace phonecam
