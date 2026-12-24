# High-speed capture callback correction

Application version discovered from source remains1.1.29+33. This Android update uses the existing Windows1.1.29 companion. It includes the preceding recovery correction without changing its lens > resolution > FPS priority.

## Evidence from Pasted text(5).txt

The journal retains127 events with no truncation:69 older events from the previous report plus58 new events. Only the rear main selection in Standard capture was tested in the new portion.

| Main selection test | Encoded output on logical camera0 | Result in the tested APK |
| --- | --- | --- |
| FHD120, fixed120 range |906 frames;119.382 measured FPS | Rejected because selected physical lens was not verified |
| HD120, fixed120 range |909 frames;119.328 measured FPS | Rejected for the same reason |
| Automatic FHD60 fallback |59.465 measured FPS | Camera ready again |
| Automatic HD60 fallback |59.642 measured FPS | Camera ready again |
| Later FHD60 selection |60.000 measured FPS | Camera ready;60 remains in the final menu |

The logical120 streams had zero *accepted* capture callbacks, so the preceding diagnostic report could not establish the active physical sensor. It does establish high-rate encoded output; the app should not interpret that as no video. Physical-output high-speed attempts still caused camera error4. Automatic recovery completed after these failures and both HD60/FHD60 remained available, consistent with the user's observation. All120 variants were hidden for that capture session after rejection.

## Root cause and change

The old callback handler returned immediately unless the callback's session object was identical to the public configured session. Android's constrained-high-speed implementation delegates repeating bursts to an internal CameraCaptureSessionImpl. That inner implementation passes itself to capture callbacks; the public wrapper is passed to the session state callbacks. The exact-object comparison therefore discarded legitimate high-speed capture results before the app could inspect the active physical ID.

Both Standard and Advanced capture now create a callback bound to the configured session, CameraDevice object and pipeline generation. A high-speed callback can refer to the inner session when its device matches the current owner. Normal sessions keep their exact session comparison. Old generations, replaced sessions, reopened devices—even with the same string camera ID—and stopped services are rejected.

This does not bypass lens verification: logical routes still need the expected active physical ID, and the measured encoder rate must pass. The first accepted result records both session classes and whether their objects match, making the Android wrapper behavior visible in the next device log. Actual physical IDs are retained in the active measurements for explicitly routed sessions too.

This also explains why an unpinned front120 route could already work: it did not require the missing rear logical-route identity gate. No front120 cap or stock-camera chart override was introduced.

## Validation and limits

90 native release unit tests passed, including8 new cases for direct and high-speed callback ownership, stale generations/sessions, device replacement, stopped services and closure. The preceding82 recovery/capability tests remain passing. Dart/Windows code is unchanged; the preceding58 Flutter tests and clean analysis remain applicable. See VALIDATION.md and validation/callback-fix for package verification.

A physical device run of this correction is still required. The latest log confirms automatic recovery and high-rate logical output, but not physical-ID acceptance in the corrected build. UHD60/120 discovery is unchanged and remains unconfirmed. No unsupported mode or device-specific workaround was added.

Targeted check: install the updated APK, start a fresh camera session to reset prior failed-mode exclusions, and select mainFHD120 followed by mainHD120. Check that120 stays selected and video continues. Export diagnostics afterward if either selection falls back; no full all-lens matrix is needed for this correction.

Primary Android implementation references:
- https://android.googlesource.com/platform/frameworks/base/+/fb4fab4fa333222b7b66bc88eeeb261b960e01f3/core/java/android/hardware/camera2/impl/CameraConstrainedHighSpeedCaptureSessionImpl.java
- https://android.googlesource.com/platform/frameworks/base/+/master/core/java/android/hardware/camera2/impl/CameraCaptureSessionImpl.java
