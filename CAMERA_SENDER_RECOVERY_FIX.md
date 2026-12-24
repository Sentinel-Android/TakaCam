# Recovery after an encoded queue overflow

The application version stays 1.1.29+33 from source. Main UHD60, HD120/FHD120, the diagnostics copy/share update, bitrate controls and lens > resolution > FPS fallback are retained. The current change is limited to the phone's existing overflow recovery; Windows native code and the protocol are unchanged.

## Reported behavior and evidence

The user reports that increasing H.264 bitrate solved poor detail, but mild stutters and additional latency remain at both32 and50Mb/s over USB ADB. Wi-Fi was not tested in that comparison.

Pasted text(7).txt is a clipboard summary with605 omitted events. Its latest Standard stream reports3840x2160, main physicalID5 verified from a reported ID, sensor60.030FPS, startup-verified encoder59.042FPS, target50Mb/s and latest encoded throughput49.922Mb/s over1007ms. Capture failures are0 in the active UHD60 run. The32Mb/s attempt also reached ready, with startup encoder59.804FPS and an early output window33.221Mb/s. Those output rates are before transport. They are not PC receive rates or end-to-end latency measurements, and startup verification is not a steady-state frame-pacing trace.

The summary also records mainFHD120 andHD120 ready, and ultra-wide FHD120 failing with Camera error4 on pinned and direct routes. Variable30-120 requests failed too; the direct route recorded35 capture failures and no encoded frames. Ultra-wideFHD60 subsequently reached ready. That HAL/session failure remains unresolved and is distinct from encoded queue recovery. No lens cap or stock-camera workaround is hard-coded from this evidence.

## Confirmed source defect

When the sender queue was full, both Android experiences cleared it and entered a wait-for-keyframe state. If the incoming packet was itself a keyframe, the code retained it in the queue but still set waiting=true and requested another keyframe. Valid interframes following the retained keyframe were then discarded until that second keyframe arrived. This can introduce an avoidable pause under load.

A shared CameraEncodedQueue helper now retains the keyframe and keeps its following interframes eligible. No redundant keyframe is requested when that incoming keyframe already recovered the queue. Overflow on an ordinary predictive frame still discards the broken chain and requests a new keyframe. Codec configuration alone does not end recovery. Advanced clients retain independent queues and recovery state. A transport reset during key insertion is not overwritten by a second unconditional flag clear.

The queue remains at6 packets. Its overflow/drop policy is otherwise retained; payloads, timestamps, camera modes, bitrate, orientation, codec settings, transport and decoder selection are unchanged. This introduces no new network-adaptive quality or frame-dropping feature. The PC already handles this keyframe-overflow case correctly.

## Validation and limits

Eight native regression cases cover keyframe overflow, predictive-frame overflow, codec configuration, repeated dependent frames, FIFO/capacity, normal recovery completion, independent clients and a transport reset during insertion. Full results and packaging checks are in VALIDATION.md and validation/sender-recovery.

The source defect is reproducible from the queue state, but the phone report contains no queue-overflow/send-duration or PC timing trace. It does not prove this defect caused the observed stutters or explain all additional latency. The app still has phone/PC buffering and GPU-to-CPU frame-copy costs. No queue-size reduction or decoder rewrite is made without evidence.

Next device check: use main UHD60 at32Mb/s over ADB with the same PC decoder and compare the brief hitches. If they persist, the useful PC evidence is %LOCALAPPDATA%\\PhoneCam Link\\decoder.log immediately after the test. Share diagnostics on the phone provides the full report, including the older events omitted from clipboard summaries. No claim of an ultra-wide120 fix or complete latency elimination is made.
