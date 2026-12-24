> Historical development notes: the in-app tests and export actions described here have been removed. See TEST_UI_REMOVAL.md.

# Alternate high-speed lens session layouts

The SM-S928B comparison ZIP SHA256 is recorded in validation/alternate-preview/results.json.
Its normal reference identifies ultra-wide physical ID 2 at 2.2 mm / f2.2.
The primed logical FHD120 recordings deliver about119.38 encoded FPS but report
6.3 mm / f1.7, matching main physical ID5. Covering the selected ultra-wide leaves
the scene visible; covering the main lens blocks the image. This rules out that
tested route as a correct ultra-wide120 route, subject to the user's cover placement.
The previous direct route delivers approximately60 FPS; pinned high-speed output fails.
None of those results justify weakening the production identity or cadence gates.

## New local experiment

Camera controls > Lens visual test > Test alternate120FPS routes automatically
records a fresh verified normal reference, then the exposed direct, pinned and
primed logical fixed120 recipes at the selected HD/FHD size. Each new recipe adds
a continuously consumed SurfaceTexture preview beside the encoder output.
Both outputs have the same size. The public high-speed request-list API creates
the preview/recording interleave. Fixed120 is required for this two-target layout.
The test requests only modes already exposed in the selected lens's raw discovery.
There is no invented UHD120, variable-rate or different-lens route.

The preview is consumed using updateTexImage on the diagnostic camera thread with
an EGL pbuffer context; it does not copy pixels to the CPU or send them to a PC.
The preview is closed on that thread only after CameraDevice.onClosed. The encoder
and camera are also closed before the next recipe, with a1.5second recovery interval.
A camera ID temporarily missing after a HAL error gets up to5seconds to reappear
before the next capture attempts configuration; this wait is cancellable.
One ownership token excludes streaming and concurrent diagnostics across the batch.
Leaving the screen cancels the current capture and prevents subsequent recipes.
The existing per-capture12second deadline,16MB and1200frame limits remain.
If a device/native component never completes closure, ownership remains held rather
than releasing outputs still in use; there is no promise that a broken HAL can close.

Every attempt exports a short MP4, an image when available and JSON, including:
route key, request batch size/capture intents, configured output count, preview consumption count,
requested/result zoom, physical-result presence, focal/aperture, timing, encoded FPS,
verified/wrong/unknown lens sample counts and bounded failure events. Pinned output
uses its physical result when available; direct routes compare optical metadata
against all members of the reference logical camera, not only the requested lens.
Failed attempts stay in the ZIP and do not stop the remaining recipes once closed.
If the normal reference cannot be verified and decoded, the batch stops.

The on-screen table is evidence, not an automatic support decision. All alternate
recordings remain UNVERIFIED and streamingModeAccepted=false. A promising combination
of lens identity and encoded FPS requires visual/covered-lens confirmation before
integrating the working recipe into normal streaming. Existing four-step buttons
still exercise the original one-output logical route. They do not automatically
switch to a route from the scan.

Production catalogue, streaming services, selection/fallback, network behavior,
Windows sources, bitrate controls and application version1.1.29+33 are unchanged.
This is a device-test build, not a confirmed ultra-wide120 fix. UHD120 is unresolved.

Public API references checked23October2026:
- https://developer.android.com/reference/android/hardware/camera2/CameraDevice
- https://developer.android.com/reference/android/hardware/camera2/CameraConstrainedHighSpeedCaptureSession#createHighSpeedRequestList(android.hardware.camera2.CaptureRequest)

Android documents both single-output and same-size preview+encoder high-speed
layouts. That permits this test; it does not prove a Samsung driver will select the
ultra-wide or produce120 unique images. Encoded timestamp cadence is reported
precisely as encoded FPS, and is not proof that consecutive pictures are unique.

## Device check

Install the new APK over the existing1.1.29 test build, stop service, open Lens
visual test and choose ultra-wide FHD. Keep every lens uncovered and the phone
steady, tap Test alternate120FPS routes and let the batch finish, then Share
comparison ZIP. Repeat at HD only if requested after reviewing the first result.
Keep the current Windows MSI. Automated validation is saved with this source;
physical-device execution remains required.
