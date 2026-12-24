> Historical development notes: the in-app tests and export actions described here have been removed. See TEST_UI_REMOVAL.md.

# Local visual check for high-speed lens routing

## Reference-image timestamp correction

The user reported step 1 finishing with "No image from the requested capture
phase". The previous implementation compared sensor timestamps with default
MediaCodec Surface timestamps. Android's documented default encoder output uses
MONOTONIC, while a REALTIME sensor uses a different clock (the accumulated sleep
offset can be large). That comparison can discard every frame in a valid MP4.
The exact failing phone archive has not been supplied, so this is a confirmed
code defect consistent with the symptom, rather than a measured device diagnosis.

The diagnostic now explicitly requests SENSOR timestamps on Android 13+ for
reference, high-speed and normal warmup output. Android 14+ explicitly retains
exposure timestamps, matching SENSOR_TIMESTAMP rather than readout timestamps.
MP4 time is still normalized to its first written keyframe. The same converted
phase boundary feeds frame selection and FPS measurement. On Android 11/12, a
known REALTIME sensor is mapped to the default monotonic video clock with the
measured clock offset. An unknown sensor clock on these older releases fails
clearly instead of guessing a phase or using a startup image.

Missing encoded frames, no frame in the requested phase, and decoder exceptions
now have distinct messages and exported details. A failed step can be shared
immediately using Share comparison ZIP; steps 2–4 still require a verified normal
reference image. Successful reference capture explicitly invites step 2. Startup
callback exceptions also produce a report rather than escaping the camera thread.
No production streaming timestamp, lens, capability or fallback policy is changed.
Physical-phone execution of this correction remains necessary.

Reference: https://developer.android.com/reference/android/hardware/camera2/params/OutputConfiguration

## Original diagnostic scope and interpretation

The latest report (SHA25687c5c3e25b7dda82f3788bdcf243fa9895a3be25cf97c7478949e6f6180acd06)
verified the selected ultra-wide physical ID nine times in normal startup, but
high-speed results again matched the main lens optics. Both request batches and
results retained0.6 zoom. Main FHD120 still delivered approximately119.4 encoded
FPS. The remaining ambiguity is actual lens routing versus incorrect high-speed
lens metadata; another metadata-only startup change would not distinguish them.

The phone now has Camera controls > Lens visual test in both experiences. Stop
service and wait for camera closure before opening it. Keep the phone fixed and
capture the normal reference, uncovered120, selected-lens-covered120 and
main-lens-covered120. All lenses must be uncovered during startup; covered tests
give an on-screen/haptic cue after high-speed capture begins, then allow time to
cover the indicated lens and hold it covered. Identify the physical lenses before
testing. The app cannot verify that the user covered the intended lens.

The normal reference must independently verify the requested lens. High-speed
recordings deliberately retain unverified local output for inspection. They are
not streamed, are not registered as supported modes, and do not change normal
streaming identity/FPS gates or lens > resolution > FPS recovery. The diagnostic
uses advertised fixed120 logical physical-lens routes at HD/FHD only; it does not
invent UHD120. It uses the same encoder selection/format, optical startup helper,
zoom controls and high-speed request batching as the production route. Reference
capture uses the advertised normal rate at the same size. This independent screen
does not start any network transport or reconnect the PC.

Every recording has a12second overall deadline,16MB encoded-byte limit and1200
frame limit. Typical normal/reference capture is about1second after verification;
uncovered high-speed capture is2.5seconds after the first result; covered tests
run4.5seconds with a cue at1second. Switching away cancels. CameraDevice.onClosed
must precede encoder shutdown and Surface release; a late completion cannot release
another capture's ownership token. Streaming starts are blocked during diagnostic
capture. A driver that fails to close retains ownership until its close callback
arrives, rather than releasing a Surface still in use. Native codec/drain stalls
likewise defer cleanup safely. No camera/encoder object is shared with streaming.

The drain worker writes keyframe-starting MP4 with timestamps normalized to the
first encoded sample. The selected phase's sensor timestamp bounds image selection
and diagnostic FPS measurement, excluding normal startup from high-speed statistics.
JPGs use the closest decoded frame from the requested part of the clip. High-speed
images carry a visible UNVERIFIED label. Short MP4s and per-shot JSON preserve the
timeline for review, including requested/result zoom, physical ID/focal/aperture,
sensor timing, cover cue, encoded counts and FPS. No FPS estimate or image alone
promotes support. Reordered/duplicate PTS are skipped by the diagnostic MP4 writer;
that measurement limitation must be considered when reviewing unusual codecs.

Share comparison ZIP includes the latest recording/image/report for each shot,
the camera report, device metadata and a read-me. Images are displayed on the
phone after each completed capture. Only explicit Share opens Android's chooser;
the app does not upload or send the archive itself. Recapturing a reference starts
a new comparison group; recapturing another shot replaces its preview/export
selection without deleting earlier cache files.

Interpretation requires visual review. If covering only the selected lens blocks
the high-speed view, that supports incorrect lens metadata; if covering only the
main lens blocks it, that supports actual main-lens capture. Changing views during
occlusion, covering the wrong lens, or inconclusive images require further review.
The recorded metadata and clip timeline help identify source changes. No automatic
classification or relaxation of production identity checks is included.

The app version remains1.1.29+33. Keep the current Windows MSI with its accepted
NV12 latency improvement. UHD120 remains unexposed/unresolved.

Primary API references used:
- https://developer.android.com/reference/android/media/MediaCodec
- https://developer.android.com/reference/android/media/MediaMuxer
- https://developer.android.com/reference/android/media/MediaMetadataRetriever

Validation and device-test limits are recorded in validation/visual-lens-check.
