# Camera recovery correction after Pasted text(4).txt

Source application version remains 1.1.29+33. This updates the Android camera-fix APK; the existing Windows 1.1.29 companion is unchanged.

The supplied log has 69 retained events with no truncation. It tests the rear main lens. FHD60 produced 59.642 encoded FPS before the FHD120 failures; HD60 later produced 59.761 encoded FPS. Rear main120 never reached verified readiness. After camera error4, camera0 temporarily disappeared and subsequent metadata lookups failed. All remaining fallback attempts—including valid FHD60—were consumed in less than one second. Those failures incorrectly removed FHD60 from the menu. HD60 was later retried after hardware recovery and succeeded, explaining why its menu still contained60.

Changes in both Standard and Advanced capture:

- Probe the selected, previously discovered camera route before allocating its encoder. Missing IDs/metadata, disconnected devices, resource contention and open-time failures use bounded recovery with 250ms to2s backoff. They preserve the exact settings, encoder plans and mode fallback budget. A configured camera-device error still rejects that exact failed recipe and adds1.5s settling time before the next open. Repeated unavailability has a20s deadline. Shutdown or pipeline replacement cancels delayed work through the generation guard.
- Modes already verified by real encoded video remain selectable within the process. The failed route can still be skipped for the current edit, so fallback does not loop. A temporary change in enumerated IDs no longer clears attempted variants.
- Readiness still requires both sufficient encoded FPS and the expected physical lens identity for unpinned logical routes. Diagnostics now record encoded frame count, measured rate/status independently of the identity gate, capture starts/results/failures, and the first result's actual metadata keys. Timeouts distinguish no encoded output from missing lens proof. No per-frame disk writes are added.
- A stale encoder worker cannot publish an old-generation buffer after capture replacement.

The policy remains lens > resolution > FPS. HD/FHD/UHD menus, H.264 bitrate handling, manual PC connection and transport behavior are unchanged. No stock-camera chart or device-specific cap is introduced; previously working front1x120 is retained.

Limits: this is a targeted recovery fix with improved evidence for the unresolved rear120 issue. No device run is available here. This patch does not establish UHD60/120 support; this device's current public metadata advertises UHD30 and lacks the frame-rate-aware CameraDeviceSetup query. No claim is made that stock-camera modes are universally inaccessible to other apps.

Targeted device check: use the main lens at FHD60, select120, and check that video returns after fallback and60 remains selectable. Repeat with HD. Export diagnostics immediately afterward. The new measurements distinguish camera output failure, encoded-rate failure and missing physical-lens verification without requiring a full all-lens matrix.

Android camera-device error reference: https://developer.android.com/reference/android/hardware/camera2/CameraDevice.StateCallback#ERROR_CAMERA_DEVICE
