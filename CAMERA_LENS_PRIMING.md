# Establish the requested lens before high-speed capture

The latest SM-S928B report shows that the unprimed logical route requested zoom
0.6106123 but its live optical signature remained that of the main camera.
It reached approximately119FPS sensor timing on the wrong lens and was rejected.
Direct ultra-wide120 delivered approximately60 encoded FPS; pinned routes failed
with Camera error4. Both HD and FHD automatically recovered on ultra-wide at60.
The compact evidence is in validation/lens-priming/device-evidence.json.

The new route first creates a normal recording session on the same logical
CameraDevice and existing encoder Surface. It uses an advertised regular rate
at the same resolution, capped at30, and requests the selected optical route.
Reported physical ID, or the existing stable unique focal-length/aperture match,
must identify the requested physical lens before proceeding. The normal session
must close before the high-speed session is created; the CameraDevice stays open.
Normal startup frames are withheld from clients and the frame-rate verifier.
The normal-session verifier is separate from the subsequent high-speed verifier.
An error during the transition is rejected as a failed recipe and enters the
existing recovery path rather than repeatedly treating a configured camera as
temporarily absent.

For the uniquely widest physical lens, the hint uses the discovered logical
zoom range's lower boundary. Optical geometry is approximate and may sit above
a manufacturer's switching threshold. Other lenses retain their geometry hint.
Neither hint proves identity; live verification remains mandatory. API36+
requests explicitly select ZOOM_RATIO when that request key is exposed and
set the full active-array crop for the primed route. Earlier
devices retain the supported zoom-ratio control. These controls also accompany
session parameters; the platform applies only advertised session keys.

Normal startup is bounded to2seconds, including session closure. Initial lens
settling is at most1second in normal startup. The high-speed phase retains its
existing500ms settling bound and must independently verify both physical lens
identity and actual encoded FPS. Failure preserves the selected lens and uses
the existing lens > resolution > FPS fallback. The mode variant includes the
priming step, so an older unprimed failure cannot remove the new attempt.
Ordinary/direct/pinned recipes keep their prior priority and startup behavior.

Both Standard and Advanced use the shared primer, lifecycle gate, and zoom
request/evidence helper. New diagnostic events are lensPrimingStarted,
lensPrimingVerified, lensPrimingFailed and highSpeedRequestBatch. They include
requested/reported zoom ratio/method, batch controls, and physical identity.
Capture results retain requested/reported zoom and crop data. This distinguishes
an ineffective zoom request, an unsuccessful normal startup, and a high-speed
reconfiguration that switches back to another physical lens.

This is a device-test build. It does not establish that the driver preserves
the physical lens through high-speed reconfiguration. Test ultra-wide FHD120 and
HD120 and share the complete diagnostics TXT including any fallback. No UHD120
mode is invented: the supplied public camera tables still omit it. Main HD/FHD120
and UHD60 routes, bitrate controls, transport policy, and the accepted Windows
NV12 processing fix are retained. Application version remains1.1.29+33.

API references checked during implementation:

- https://developer.android.com/reference/android/hardware/camera2/CameraMetadata#REQUEST_AVAILABLE_CAPABILITIES_CONSTRAINED_HIGH_SPEED_VIDEO
- https://developer.android.com/reference/android/hardware/camera2/CaptureRequest#CONTROL_ZOOM_METHOD
- https://android.googlesource.com/platform/prebuilts/fullsdk/sources/+/refs/heads/androidx-constraintlayout-release/android-35/android/hardware/camera2/impl/CameraConstrainedHighSpeedCaptureSessionImpl.java

The high-speed API permits zoom-ratio control; AOSP's request-list builder copies
the input metadata. Neither statement proves the tested phone's driver follows
the requested physical route. Requested/result/batch diagnostics and the live
lens/FPS gates provide the required device evidence.
