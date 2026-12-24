> Updated by the recovery correction in CAMERA_RECOVERY_FIX.md. Current validation is in VALIDATION.md and validation/recovery-fix. The description and73-test results below document the preceding camera-fix patch. Verified modes now remain selectable, and transient camera outages no longer reject modes.

# Camera FPS/restart test build

This is an Android test patch to source version 1.1.29+33. The application version is unchanged, and the previously delivered APK/MSI/source remain intact. Use this APK with the existing Windows 1.1.29 companion; the wire protocol, Dart UI and Windows runner are unchanged.

Implemented in both Standard and Advanced capture services:

- Capture retries validate the immutable selected recipe instead of depending on live camera enumeration after an error. Recovery keeps the established lens > resolution > FPS policy. Selecting the same displayed setting can restart a stopped pipeline.
- A logical high-speed route is considered for a uniquely matching physical lens based on focal lengths and sensor geometry, allowing different binned readouts. Capture results must report the selected physical ID before readiness; a different sensor stops that route. No Auto lens menu or zoom-based telephoto substitution is introduced.
- High-speed tables also require the relevant camera capability flag. Failed variants are removed from selectable modes for the current service session, with exact size/range/route/lens scope. A working front1x120 mode is not capped by another camera's failure or by the stock-app chart. A new service session can retry prior failures.
- Actual encoder-Surface session queries require frame-rate-aware CameraDeviceSetup and returned AE ranges. Legacy opened-device queries ignore FPS parameters when Setup is unavailable; they cannot justify adding UHD60/120. No missing UHD mode is invented.
- Diagnostics retain 2,048 events plus independent per-mode summaries, show dropped counts, include measured encoder FPS in readiness records, and journal configuration events across app restarts. Capture timing updates do not write to disk. Journals rotate at about4MiB per file with two files. Raw capability flags, sensor geometry and available metadata keys explain route eligibility.

Validation: Flutter analysis passed; 58 Flutter tests passed with JSON done.success=true. Native regression tests passed; see VALIDATION.md and validation/camera-fix for final package results. No physical S24 Ultra or Windows execution is available in this build environment. The alternative main route, automatic resume and any newly exposed mode still require device verification. UHD60/120 remains unconfirmed.

Device checks: repeat main/ultra-wide HD/FHD120, then front1x120 and a failing telephoto/cropped-front120 selection. Check automatic return of video after fallback. Check UHD options after opening UHD30. Copy diagnostics after the matrix; the report now retains earlier modes and survives an ordinary app restart. Existing settings and bitrate must remain valid per the selected lens.
