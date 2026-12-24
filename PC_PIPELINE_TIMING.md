Current native copy/rotation optimization is described in PC_NV12_COPY_FIX.md.
This document defines the retained diagnostic metrics introduced by the
preceding build.

# PC video timing diagnostics

This diagnostics build follows the saved sender-recovery source. Application
version declarations remain 1.1.29+33 (MSI 1.1.29). Android source and the APK are
unchanged. Both Standard and Advanced Windows clients record the same metrics.
The user reports similar mild stutters/latency at UHD60 over ADB and LAN Wi-Fi;
the transport/cable is not established as the cause.

## Collection

Install the matching diagnostic MSI, keep the current phone APK, and reproduce
UHD60 at the same selected bitrate/decoder. Keep one connection running for
about a minute after startup, then disconnect and attach:

`%LOCALAPPDATA%\PhoneCam Link\decoder.log`

A `Pipeline begin` line identifies the dated session, mode, requested stream
size/FPS/bitrate, decoder selection, orientation, and mirror. Separate receive
and decode workers emit `Pipeline` summaries about every two seconds while
processing, with a final partial window on exit. Existing decoder error and
adapter-selection messages remain available. Receive/decode windows start
independently; first-window rates include startup. No per-frame file logging,
new timer thread, or packet/pixel data is recorded. If a worker is blocked, its
next/final window includes that blocked time; there is no heartbeat thread.

## Reading the fields

Counters are per window; peaks are maxima, not cumulative totals. Metrics use
`[n/avg/max/over_frame_budget]`, with durations in milliseconds. Frame budget is
the selected FPS interval rounded up to the next microsecond. A single interval
slightly over budget is not by itself a dropped-frame diagnosis.

- `received_fps`, `received_mbps`: video packet rate (codec headers excluded
  from FPS) and compressed payload bitrate (headers included in bytes).
- `receive_gap`: interval between complete received video packets. It includes
  upstream pacing and PC receiver scheduling, so it is not pure network delay.
- `packet_read`: full packet read, including waiting for its header.
  `payload_read` excludes that initial header wait and the resize/allocation.
- `source_gap`: consecutive video PTS differences on the phone's own clock.
  Regressions are counted separately. A phone timestamp is never subtracted
  from a PC timestamp; these are not end-to-end latency measurements.
- `queue_wait`: local completion of packet reception to decode dequeue.
  `queue_peak`, `queue_overflows`, `queue_discarded`, `wait_key_discarded`, and
  `key_requests` identify compressed queue pressure/recovery. `key_request`
  measures the existing synchronous control command, including its wait.
- `decode_call`: entire decoder invocation, including extraction/publication.
  `mft_input` and `mft_output` isolate Media Foundation calls; their totals can
  overlap with `decode_call` and should not be added to it.
- `output_samples`: returned Media Foundation output samples. `extract`
  includes sample extraction plus publication and any existing fallback paths.
- `pack_nv12`, `transform_nv12`, `mutex_wait`, `shared_copy`: visible-plane
  packing, orientation/mirror transformation, cross-process lock wait, and the
  final copy/header publication. These are nested within extraction/decode.
- `published`, `published_fps`, `publish_gap`: actual successful shared-memory
  publications, independently of decoder output/sample success. `write_failed`
  counts unsuccessful publication attempts, `mutex_timeouts` isolates lock
  timeouts, and `publish_suppressed` marks deliberate inactive Advanced clients.
  Path counters (`dxgi_published`, `two_d_published`, `memory_published`) describe
  successful extraction/sample paths; they are not distinct capture frames
  and may include deliberately suppressed Advanced publication.
- `gpu_copies`, `gpu_pending_peak`, `gpu_full_drops`, `gpu_map`, `gpu_copy_age`:
  submitted staging copies, maximum pending slots, actual full-ring skips,
  nonblocking map duration, and copy submission to observed usable readback.
  Copy age includes polling/scheduling, not just GPU execution time. All
  full-ring skips are counted, even after the existing once-per-transform
  warning has been printed.
- `shutdown_discarded` is separate from streaming overflows. Cancellation alone
  no longer produces the misleading GPU saturation warning/count.

The measurement ends at the shared-memory producer. It does not measure the
virtual-camera consumer, browser/application rendering, display refresh, or
capture-to-display latency. Stable receive timing and low queue/decode/copy
costs would direct a later investigation toward that consumer/display path.

## Scope and validation

Quality selections, camera capability/fallback logic, encoder settings,
protocol, six-packet encoded queue, three-slot readback ring, and existing
recovery/drop policies are retained. The shutdown warning condition is the
only behavioral correction; playback policy is unchanged.

`tools/tests/pipeline_timing_test.cpp` covers measured bitrate/FPS, codec-header
filtering, independent stage counters, reset/peak handling, stalls spanning
windows, phone PTS zero/regression, finite idle/final rates, and the four
active/cancelled readback conditions. Tests use explicit clock values.

The Linux preview MSI cross-build uses the existing matched Flutter 3.47.1
framework/engine pair and fresh Windows assets. The original virtual-camera
DLL/host and support DLLs are retained and checked byte-for-byte. This is a
MinGW/debug-engine preview, as with the previous MSI; native Windows/hardware
execution and attribution of the stutter still require the device run.
