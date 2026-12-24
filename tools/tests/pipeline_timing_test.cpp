#include "../../windows/runner/pipeline_timing.h"

#include <cassert>
#include <cmath>
#include <iostream>
#include <string>

using namespace phonecam;

static bool Has(const std::string& text, const std::string& part) {
  return text.find(part) != std::string::npos;
}

int main() {
  // A two-second input window produces rates from actual bytes/video packets,
  // not the selected settings. Codec headers count as bytes, not video frames.
  {
    PipelineTiming t("test", "receive", 60, 0);
    t.Received(0, 5000000, 1000, true);
    for (int i = 0; i < 120; ++i) {
      t.Received(i * 16667, 5000000 + i * 16667, 100000, false);
    }
    assert(t.Report(1999999).empty());
    const auto r = t.Report(2000000);
    assert(Has(r, "session=test stage=receive final=0"));
    assert(Has(r, "received_fps=60.000"));
    assert(Has(r, "received_mbps=48.004"));
    assert(Has(r, "packets=121 video_packets=120 bytes=12001000"));
    assert(Has(r, "receive_gap_ms[n/avg/max/over_frame_budget]=119/16.667/16.667/0"));
  }
  // Slow decode, queue overflow, and publication stalls remain separately
  // attributable. Peaks cannot accidentally be summed across packets.
  {
    PipelineTiming t("slow", "decode", 60, 0);
    t.Measure(PipelineMetric::queue_wait, 70000);
    t.Measure(PipelineMetric::decode_call, 3000);
    t.Measure(PipelineMetric::decode_call, 31000);
    t.Peak(PipelineCounter::queue_peak, 6);
    t.Peak(PipelineCounter::queue_peak, 2);
    t.Count(PipelineCounter::queue_overflows);
    t.Count(PipelineCounter::queue_discarded, 6);
    t.Published(1000);
    t.Published(101000);
    auto r = t.Report(2000000);
    assert(Has(r, "queue_peak=6 queue_overflows=1 queue_discarded=6"));
    assert(Has(r, "queue_wait_ms[n/avg/max/over_frame_budget]=1/70.000/70.000/1"));
    assert(Has(r, "decode_call_ms[n/avg/max/over_frame_budget]=2/17.000/31.000/1"));
    assert(Has(r, "publish_gap_ms[n/avg/max/over_frame_budget]=1/100.000/100.000/1"));
  }
  // Reset window counters, but retain cadence across window boundaries: a
  // stall spanning a report must not disappear from the next report.
  {
    PipelineTiming t("boundary", "decode", 120, 0);
    t.Published(1000);
    assert(!t.Report(2000000).empty());
    t.Published(2401000);
    auto r = t.Report(4000000);
    assert(Has(r, "published=1"));
    assert(Has(r, "publish_gap_ms[n/avg/max/over_frame_budget]=1/2400.000/2400.000/1"));
    assert(!Has(r, "nan"));
  }
  // Source timestamps may use an entirely different epoch, may start at zero,
  // and may regress. No unsigned underflow or false end-to-end age is allowed.
  {
    PipelineTiming t("pts", "receive", 30, 0);
    t.Received(100, 0, 20, false);
    t.Received(200, 33333, 20, false);
    t.Received(300, 10000, 20, false);
    const auto r = t.Report(2000000);
    assert(Has(r, "source_timestamp_regressions=1"));
    assert(Has(r, "source_gap_ms[n/avg/max/over_frame_budget]=1/33.333/33.333/0"));
    assert(!Has(r, "latency="));
  }
  // An idle/final interval reports its real duration and zero rate. A final
  // zero-duration snapshot must also stay finite (short/failed session).
  {
    PipelineTiming t("idle", "receive", 60, 100);
    t.Received(100, 500, 1000, false);
    auto r = t.Report(10000100, true);
    assert(Has(r, "final=1 uptime_ms=10000 window_ms=10000"));
    assert(Has(r, "received_fps=0.100"));
    r = t.Report(10000100, true);
    assert(Has(r, "received_fps=0.000"));
    assert(Has(r, "packets=0"));
    assert(!Has(r, "nan"));
    assert(!Has(r, "inf"));
  }
  // Reporting one worker must not reset another worker's metrics.
  {
    PipelineTiming rx("same", "receive", 60, 0);
    PipelineTiming dx("same", "decode", 60, 0);
    rx.Count(PipelineCounter::packets, 3);
    dx.Count(PipelineCounter::published, 2);
    assert(Has(rx.Report(2000000), "packets=3"));
    assert(Has(dx.Report(2000000), "published=2"));
  }
  // Shutdown previously logged saturation because it skipped enqueue even
  // when the ring had a free slot. Only a genuinely full, active ring counts.
  assert(ShouldReportReadbackSaturation(false, false));
  assert(!ShouldReportReadbackSaturation(true, false));
  assert(!ShouldReportReadbackSaturation(false, true));
  assert(!ShouldReportReadbackSaturation(true, true));
  std::cout << "pipeline_timing: 7 scenarios passed\n";
}
