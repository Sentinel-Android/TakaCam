# Optical identity fallback for high-speed capture

The application version remains1.1.29+33. This Android update includes the prior camera recovery and callback corrections. The existing Windows1.1.29 companion is unchanged.

## What the latest device log establishes

Pasted text(6).txt retains212 events without truncation:127 earlier events plus85 new events, all on the main selection in Standard capture. The callback correction is confirmed: high-speed results arrive from CameraCaptureSessionImpl while the configured owner is CameraConstrainedHighSpeedCaptureSessionImpl.

| Requested mode on logical rear route | Sensor timing | Encoded cadence | Accepted capture results before timeout |
| --- | --- | --- | --- |
| FHD120 |119.380 FPS |119.266 FPS |456 |
| HD120 |119.380 FPS |119.028 FPS |456 |

Both logical streams supplied video and capture results. The active physical-ID key was absent from the253 returned keys, so the previous build's ID-only gate still rejected the route. Explicitly pinned high-speed output then failed with camera error4. Automatic recovery returned toFHD60/HD60 and preserved60 in both menus. MainUHD30 also became ready later. Other lenses were not runtime-tested in this new portion.

## Change in both capture services

A reported active physical ID remains authoritative. If it conflicts with the selected lens, optical metadata cannot override it.

When the ID is absent on an eligible logical high-speed route, the app can infer the active physical ID by matching the live focal length AND aperture against the physical cameras discovered under that logical camera. Eligibility is still limited to the uniquely matching default optical route from CameraCatalog; this does not add zoom-based routes for telephoto lenses.

The inference is accepted only when one physical member matches, at least three observations agree, and at least100ms have elapsed. That time requirement prevents a batch of results received together from being mistaken for sustained evidence. Unknown focal metadata, ambiguous optics, absent/invalid live values and unsupported apertures cannot identify a lens. Unknown aperture metadata is kept as a possible match rather than silently excluding a candidate. Once a verified stream loses evidence or identifies another lens, it is rejected. The existing measured-FPS gate is retained.

This is optical inference from camera-reported metadata, not a HAL-reported physical ID. Diagnostics keep actualPhysicalId null when the HAL omitted it, and separately show opticallyMatchedPhysicalId, verifiedPhysicalId, lensVerificationMethod, focalLengthMm, aperture and stable sample count. The first capture event also records lens pose translation. Static apertures and all physical candidates are recorded to explain the match. No manufacturer names, camera IDs, zoom labels or S24-specific capability table are hard-coded.

The static candidate map is read once per capture attempt. Per-frame work uses a few scalar comparisons; no image processing or additional preview stream is introduced. Explicit physical outputs and direct cameras, including the working front120 route, retain their established selection behavior.

Rejected-event measurements now keep fresh callback counts instead of overwriting them with an older timing snapshot. Diagnostic formatVersion is4; previous journal events remain intact.

## Validation and limits

107 native release unit tests pass, including17 new optical-identity cases and all90 preceding tests. New cases cover unique/ambiguous matches, incomplete static metadata, invalid live values, narrow numeric tolerance, batch timing, authoritative ID conflicts, proof loss and preservation of direct front120. Dart and Windows code are unchanged; the earlier58 passing Flutter tests and clean analysis remain applicable. Package details are in VALIDATION.md and validation/optical-fix.

This implementation has not yet run on the phone. The latest attachment lists the focal/aperture keys but does not contain their values; the next device run must establish whether they uniquely identify the selected lens. Incorrect or synthetic driver metadata can limit any optical inference. Missing or ambiguous data continues to fall back. UHD60/120 discovery is unchanged and is not claimed to be fixed.

Targeted check: install the updated APK, start a fresh camera session, and select mainFHD120 and mainHD120. Check whether120 remains selected with live video, then export diagnostics if it falls back. A full all-lens matrix is unnecessary for this change.

## Basis for the inference

Android describes CaptureResult as the final configuration used for a capture, and exposes runtime lens focal length/aperture. Its logical-camera compatibility test checks that the returned focal length is among those supported by the active physical camera. Mapping a unique focal/aperture pair back to discovered IDs is the app's inference; the report distinguishes it from an explicit ID.

- https://developer.android.com/reference/android/hardware/camera2/CaptureResult
- https://android.googlesource.com/platform/cts/+/14b651dce31a04f54e59604e710494cc2df2daa6/tests/camera/src/android/hardware/camera2/cts/LogicalCameraDeviceTest.java
