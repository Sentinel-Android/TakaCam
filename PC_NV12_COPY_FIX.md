# Windows NV12 copy/rotation fix

The supplied decoder(1).log now demonstrates a PC processing bottleneck. Its
new timing sessions use ADB and Auto/Intel. At UHD60/32 Mb/s, landscape received
59.72 video packets/s but published29.04 frames/s over33.7s. Average frame
processing was29.60ms, including17.81ms orientation processing,6.39ms visible
packing and2.19ms shared copying. The six-packet queue overflowed114times,
discarding684 queued packets and348 more while waiting for recovery keyframes.

The129.2s portrait run received59.99 packets/s and published30.50frames/s.
Average orientation processing was20.35ms, total frame processing27.63ms and
arrival-to-dequeue delay47.77ms. It recorded403 compressed-queue overflows,
2418 queued packets discarded and1388 recovery-wait packets discarded. There
were no GPU full-ring drops or decoder failures in these new sessions.
60FPS allows16.67ms/frame: this CPU path alone exceeded that budget. These
measurements explain substantial processing pressure/stutters without proving
that every component of capture-to-display latency has been identified.

The user also reports comparable symptoms over Wi-Fi. This particular log has
no new Wi-Fi or NVIDIA timing run, so those paths are not claimed measured.
The ADB receiver is already receiving approximately60FPS in the measured run;
USB2.0/cable bandwidth is not established as the primary limiting stage here.

## Changes

- A tightly packed visible NV12 frame is passed directly to the shared writer;
  no redundant temporary visible-frame allocation, zero-fill or row copy.
- Normal landscape without mirroring skips the per-pixel transform. The single
  protected shared-memory copy still publishes the complete frame atomically.
- Rotation/mirroring use a shared transform helper. Right-angle rotations use
  small transposed blocks; x64 uses baseline SSE2 byte/word operations. No
  SSSE3/AVX requirement or new runtime DLL. A tiled scalar implementation is
  retained for targets without SSE2. UV pairs remain together throughout.
- Transformed/padded visible buffers are owned and reused by each writer or
  decoder worker. Padded source stride/storage height still uses visible-row
  packing with the original UV plane offset and validation.
- Existing pipeline timing remains. `nv12_copy=2` identifies the updated native
  path in each Pipeline begin line.

Output dimensions, rotation direction, mirroring, NV12 colors and frame pixels
match the preceding scalar implementation. There is no resampling, quality
reduction or new frame-dropping/adaptation rule. The six-packet queue and its
keyframe recovery behavior, three-slot GPU ring, transport/protocol, camera
modes, bitrate selection, Android/Dart source and application version are
unchanged. Both Standard and Advanced Windows clients use the same helper.

## Validation and limits

94 pixel/reference cases pass for SIMD and forced scalar paths. Known small
images verify rotation handedness and UV order; randomized rectangular and
partial-tile images plus HD/FHD/UHD/portrait sizes cover all orientation/mirror
pairs and buffer reuse. Address/undefined sanitizers pass with leak detection
disabled because this runtime's tracing/proc access prevents LeakSanitizer.
Existing timing/video-policy tests remain applicable.

A repeatable packed-UHD processing microbenchmark compares the old packing +
scalar transform + shared-copy chain with the new path, excluding Windows
cross-process mutex/driver overhead. Results and the benchmark source are in
validation/nv12-copy. They measure the Linux build CPU, not playback on the
laptop, and are not a guarantee of the device frame rate or final latency.

This is the same MinGW/Flutter-debug-engine Windows preview workflow as the
preceding MSI. Engine/framework remain the verified pair; virtual-camera
DLL/host and support dependencies are retained unchanged. See VALIDATION.md
for package/test results. Windows hardware execution remains pending.

## Device check

Install the new MSI and keep the current phone APK. Test UHD60 at the same
bitrate/decoder, first landscape and then the90-degree orientation previously
used. After about a minute per orientation, disconnect and send decoder.log.
Compare transform/pack cost, published FPS, queue delay and overflows against
the measured baseline. Timings stop at the shared-memory producer; the consumer
and display remain outside this measurement.
