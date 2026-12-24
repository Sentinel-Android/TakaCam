#pragma once

#include <algorithm>
#include <array>
#include <chrono>
#include <cstdint>
#include <iomanip>
#include <sstream>
#include <string>
#include <utility>

namespace phonecam {

inline std::uint64_t PipelineNowUs() {
  return static_cast<std::uint64_t>(
      std::chrono::duration_cast<std::chrono::microseconds>(
          std::chrono::steady_clock::now().time_since_epoch()).count());
}

enum class PipelineMetric : std::size_t {
  receive_gap, packet_read, source_gap, queue_wait, decode_call,
  mft_input, mft_output, extract, pack_nv12, transform_nv12,
  mutex_wait, shared_copy, publish_gap, gpu_copy_age, gpu_map, key_request, payload_read,
  count
};

enum class PipelineCounter : std::size_t {
  packets, video_packets, bytes, queue_peak, queue_overflows,
  queue_discarded, wait_key_discarded, key_requests, decode_calls,
  output_samples, published, write_failed, mutex_timeouts,
  gpu_copies, gpu_pending_peak, gpu_full_drops,
  dxgi_published, two_d_published, memory_published, decode_failures,
  shutdown_discarded, source_timestamp_regressions, publish_suppressed, count
};

struct PipelineSummary {
  std::uint64_t samples = 0;
  std::uint64_t total_us = 0;
  std::uint64_t max_us = 0;
  std::uint64_t over_budget = 0;

  void Add(std::uint64_t us, std::uint64_t frame_budget_us) {
    ++samples;
    total_us += us;
    max_us = std::max(max_us, us);
    if (us > frame_budget_us) ++over_budget;
  }
};

// A free slot skipped during cancellation is not a saturated readback ring.
inline bool ShouldReportReadbackSaturation(bool has_free_slot, bool stopping) {
  return !has_free_slot && !stopping;
}

// One instance per worker. Never shared between receive/decode threads. Hot
// paths only update fixed-size arrays; formatting/file I/O happens every 2 s
// and once on exit, outside the encoded-packet/cross-process mutexes.
class PipelineTiming {
 public:
  PipelineTiming(std::string session, std::string stage, std::uint32_t fps,
                 std::uint64_t now_us = PipelineNowUs())
      : session_(std::move(session)), stage_(std::move(stage)),
        fps_(fps ? fps : 30), started_us_(now_us), window_us_(now_us) {}

  void Count(PipelineCounter counter, std::uint64_t amount = 1) {
    counters_[static_cast<std::size_t>(counter)] += amount;
  }
  void Peak(PipelineCounter counter, std::uint64_t value) {
    auto& target = counters_[static_cast<std::size_t>(counter)];
    target = std::max(target, value);
  }
  void Measure(PipelineMetric metric, std::uint64_t duration_us) {
    metrics_[static_cast<std::size_t>(metric)].Add(
        duration_us, (1000000ULL + fps_ - 1) / fps_);
  }
  void Received(std::uint64_t now_us, std::uint64_t source_us,
                std::uint64_t bytes, bool codec_config) {
    Count(PipelineCounter::packets);
    Count(PipelineCounter::bytes, bytes);
    if (codec_config) return;
    Count(PipelineCounter::video_packets);
    if (have_received_) {
      Measure(PipelineMetric::receive_gap, now_us - last_received_us_);
      if (source_us >= last_source_us_) {
        // Differences within the phone clock only. Never subtract a phone
        // timestamp from a PC clock to claim end-to-end latency.
        Measure(PipelineMetric::source_gap, source_us - last_source_us_);
      } else {
        Count(PipelineCounter::source_timestamp_regressions);
      }
    }
    have_received_ = true;
    last_received_us_ = now_us;
    last_source_us_ = source_us;
  }
  void Published(std::uint64_t now_us = PipelineNowUs()) {
    Count(PipelineCounter::published);
    if (have_published_) {
      Measure(PipelineMetric::publish_gap, now_us - last_published_us_);
    }
    have_published_ = true;
    last_published_us_ = now_us;
  }

  std::string Report(std::uint64_t now_us, bool final = false) {
    if (now_us < window_us_ || (!final && now_us - window_us_ < 2000000)) {
      return {};
    }
    const auto elapsed_us = now_us - window_us_;
    const double seconds = static_cast<double>(elapsed_us) / 1000000;
    const auto value = [&](PipelineCounter c) {
      return counters_[static_cast<std::size_t>(c)];
    };
    std::ostringstream out;
    out << std::fixed << std::setprecision(3)
        << "Pipeline session=" << session_ << " stage=" << stage_
        << " final=" << (final ? 1 : 0)
        << " uptime_ms=" << (now_us - started_us_) / 1000
        << " window_ms=" << elapsed_us / 1000 << " target_fps=" << fps_
        << " received_fps=" << (seconds > 0 ? value(PipelineCounter::video_packets) / seconds : 0)
        << " published_fps=" << (seconds > 0 ? value(PipelineCounter::published) / seconds : 0)
        << " received_mbps=" << (seconds > 0 ? value(PipelineCounter::bytes) * 8.0 / seconds / 1000000 : 0);
    for (std::size_t i = 0; i < counters_.size(); ++i) {
      out << ' ' << kCounterNames[i] << '=' << counters_[i];
    }
    for (std::size_t i = 0; i < metrics_.size(); ++i) {
      const auto& m = metrics_[i];
      if (!m.samples) continue;
      out << ' ' << kMetricNames[i] << "_ms[n/avg/max/over_frame_budget]="
          << m.samples << '/' << m.total_us / static_cast<double>(m.samples) / 1000
          << '/' << m.max_us / 1000.0 << '/' << m.over_budget;
    }
    counters_ = {};
    metrics_ = {};
    window_us_ = now_us;
    return out.str();
  }

 private:
  inline static constexpr std::array<const char*, static_cast<std::size_t>(PipelineMetric::count)> kMetricNames{
      "receive_gap", "packet_read", "source_gap", "queue_wait", "decode_call",
      "mft_input", "mft_output", "extract", "pack_nv12", "transform_nv12",
      "mutex_wait", "shared_copy", "publish_gap", "gpu_copy_age", "gpu_map", "key_request", "payload_read"};
  inline static constexpr std::array<const char*, static_cast<std::size_t>(PipelineCounter::count)> kCounterNames{
      "packets", "video_packets", "bytes", "queue_peak", "queue_overflows",
      "queue_discarded", "wait_key_discarded", "key_requests", "decode_calls",
      "output_samples", "published", "write_failed", "mutex_timeouts",
      "gpu_copies", "gpu_pending_peak", "gpu_full_drops",
      "dxgi_published", "two_d_published", "memory_published", "decode_failures",
      "shutdown_discarded", "source_timestamp_regressions", "publish_suppressed"};
  std::string session_, stage_;
  std::uint32_t fps_;
  std::uint64_t started_us_, window_us_;
  std::array<std::uint64_t, static_cast<std::size_t>(PipelineCounter::count)> counters_{};
  std::array<PipelineSummary, static_cast<std::size_t>(PipelineMetric::count)> metrics_{};
  bool have_received_ = false, have_published_ = false;
  std::uint64_t last_received_us_ = 0, last_source_us_ = 0, last_published_us_ = 0;
};

class PipelineTimer {
 public:
  PipelineTimer(PipelineTiming& timing, PipelineMetric metric)
      : timing_(timing), metric_(metric), started_us_(PipelineNowUs()) {}
  ~PipelineTimer() { timing_.Measure(metric_, PipelineNowUs() - started_us_); }
  PipelineTimer(const PipelineTimer&) = delete;
  PipelineTimer& operator=(const PipelineTimer&) = delete;
 private:
  PipelineTiming& timing_;
  PipelineMetric metric_;
  std::uint64_t started_us_;
};

}  // namespace phonecam
