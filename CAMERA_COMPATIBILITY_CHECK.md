> Historical development notes: the in-app tests and export actions described here have been removed. See TEST_UI_REMOVAL.md.

# Camera compatibility checks and saved recipes

Application version: **1.1.29+33**.

This update adds a foreground compatibility checker and a persistent device profile.
It does **not** establish a working ultra-wide 120 FPS or UHD120 capture route.
The supplied Samsung report exposes UHD120 in vendor metadata for the ultra-wide
and main sensors, while the public constrained-high-speed table omits that size/rate.
Those additional entries now appear in diagnostics and the checker as requiring a
supported capture method. They are not added to selectable streaming modes.

## On the phone

1. Install the updated APK over the existing installation and open PhoneCam Link.
2. The first-launch checker offers **Start / resume checks** and a back button.
   It can also be reopened with **Check camera compatibility** under camera controls.
3. Stop the camera service, keep all lenses uncovered, and point the phone at a
   well-lit scene. Tap Start and grant camera permission if requested.
4. The app tests recording recipes automatically. Each run is limited to 24 attempts
   and about two minutes; a final capture/close may extend that slightly. Resume
   checks any remaining recipes. **Retry unverified modes** retries unsuccessful
   recipes without retesting profiles that already have a verified recipe.
5. Use **Share diagnostics** after returning to the main screen. The report includes
   discovered vendor entries, saved recipes and each check's outcome, measured FPS,
   frame count, duration and failure reason. No scene images or videos are stored
   by this checker. The separate four-shot lens visual test remains available.

Camera capture cannot run during APK installation. Setup is shown in the foreground
and capture starts only after the user taps Start and camera permission is granted.
Skipping setup is supported; it is not shown on every launch. Home/back pauses the
run, and the shared camera gate stays held until the camera and encoder close.

## Discovery and verification

The existing portable discovery paths remain: Camera2 stream/AE/high-speed tables,
recording profiles, supported parameterized session queries and bounded runtime
probes. A typed Samsung vendor reader supplements these paths without hardcoded
camera IDs or model-specific mode tables. Unknown vendor metadata remains available
in the existing inventory; unknown layouts are not interpreted as capture recipes.

The automatic check uses one consumed H.264 encoder surface and the same regular
or high-speed route, FPS range, physical-output mapping, zoom/priming settings and
default automatic controls as streaming. It uses 6 Mbps and the currently selected
compatible encoder/bitrate mode; it does not exhaust every codec, bitrate, focus,
preview layout or manufacturer-private capture path.

The checker compares the selected lens with live physical-result/active-ID or unique
optical evidence, including logical siblings of directly opened auxiliary cameras.
Contradictory optical evidence fails the check. After lens settling, verification
requires output geometry, a keyframe, no capture failures and sustained distinct
encoder timestamps within 90–110% of the target rate. Both media time and real
delivery time constrain the measured rate. A 60 FPS capture cannot verify a 120 FPS
recipe. No network client, preview image export or video file is attached.

One HD30 baseline per lens is prioritized first, followed by 60 FPS modes
(UHD first), other 30/24 FPS modes, then 120 FPS probes. This ordering applies
across all lenses, with lenses interleaved within each stage. A short catalogue
on one lens cannot start 120 FPS probes before other lenses' normal modes.
Attempts have a nine-second timeout; camera/capture faults and disconnection
pause the scan immediately after camera closure so the user can resume after
recovery. These outcomes remain retryable. Runs also stop after three consecutive failures,
severe thermal status, changed inventory, camera disappearance or user cancellation.
An unresponsive HAL may delay closure; ownership is retained instead of overlapping
another camera open. Temporary failures remain retryable, not permanently unsupported.

Android's public high-speed request list must use a size-specific range from its
standard high-speed table. Merely reading an additional vendor entry does not provide
the session/request controls needed to activate it. References:

- https://developer.android.com/reference/android/hardware/camera2/CameraDevice
- https://developer.android.com/reference/android/hardware/camera2/params/StreamConfigurationMap
- https://developer.android.com/reference/android/hardware/camera2/CaptureResult

## Persistent profile

Results are atomically saved in the app's no-backup directory, scoped to OS build,
device/API, pipeline revision, lens/sensor signatures, discovered routes, vendor
entries and encoder capabilities. Up to three inventory profiles preserve a recent
working profile when camera enumeration temporarily shrinks. Each profile has at
most 256 recipes. Clearing app data/uninstalling clears the evidence; backups do
not transfer it to another device. Increment `CameraCompatibilityPolicy.PIPELINE_VERSION`
when a later change alters the meaning of a capture recipe or its verification.

A recipe key includes lens, resolution/FPS range, session type, camera/physical IDs,
zoom, priming, H.264 surface layout, encoder, bitrate and bitrate mode. Saved success
only changes the preferred route within an otherwise matching selection. Lens >
Resolution > FPS remains authoritative. Both Standard and Advanced keep their live
verification and Lens > Resolution > FPS fallback logic. Within one settings edit
or recovery cycle, device errors on two distinct >60 FPS recipes for the same
lens/resolution/FPS defer the remaining recipes for that profile. Normal modes
and other lenses remain eligible; a new edit/recovery cycle resets this limit.
This temporary limit does not delete saved successes or mark a mode permanently
unsupported. A live wrong-lens rejection revokes saved success
for the matching recipe; transient failures do not erase historical success.

The saved profile avoids repeating the full capture scan on each launch. Lightweight
metadata discovery and live stream checks still run. Settings other than the tested
encoder/bitrate recipe do not inherit its verified status. The cache makes no claim
that all advertised modes, all devices, or proprietary stock-camera routes work.

## Validation

Current test/build evidence is recorded in `validation/compatibility-cache` and at
the top of `VALIDATION.md`. Physical-device camera execution, first-launch UI and
cross-process persistence still require a phone run; host tests cannot establish
camera/HAL behavior. The existing Windows companion remains compatible.
