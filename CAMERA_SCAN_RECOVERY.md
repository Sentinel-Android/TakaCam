> Historical development notes: the in-app tests and export actions described here have been removed. See TEST_UI_REMOVAL.md.

# Camera scan/recovery update and ultra-wide stutter review

Application version remains 1.1.29+33.

## Existing stutter fix covers every lens

The earlier main-camera UHD60 improvement is implemented in the shared Windows
NV12 receive/decode/publish pipeline, in both Standard and Advanced clients.
It bypasses redundant visible-frame packing and landscape transforms and reuses
buffers for fast rotation/mirroring. Neither the writer nor the transform helper
branches on camera identity. Ultra-wide, main, telephoto and front streams use
the same code. The existing updated Windows MSI remains applicable; this update
does not require another Windows installer.

The earlier Android sender-queue recovery fix is also shared by both experiences
through CameraEncodedQueue, with no lens condition. An incoming keyframe that
recovers a full queue keeps subsequent interframes eligible on every camera.

In PhoneCam-camera-diagnostics-1978086436180421163.txt, three ultra-wide UHD60
startups at 32/50/32 Mbps measured 58.53/58.88/56.89 encoded FPS, sensor timing
about 60 FPS and zero capture failures at the ready checkpoints. These startup
measurements do not establish continuous frame pacing or identify the cause of
the user's intermittent stutter. A PC decoder.log covering a stuttering UHD60
run is needed to inspect receive/decode/publish pacing. `nv12_copy=2` in its
Pipeline begin line identifies the existing Windows optimization.

## Changes

- Compatibility checks prioritize an HD30 baseline on each lens, then normal
  60 FPS modes (UHD first), remaining 30/24 FPS modes, then 120 FPS probes.
  Global stage ordering preserves lens interleaving even for uneven catalogues.
- Camera/capture faults or disconnection pause the scan after resources close.
  Results remain retryable; saved successes and lens verification are preserved.
- Both Android streaming services limit high-speed recovery after device errors
  on two distinct routes for one lens/resolution/FPS during the current edit or
  recovery cycle. Remaining routes for that profile are temporarily deferred.
  Normal fallback remains available on the same lens and uses the existing
  resolution-before-FPS priority. New edits/recovery cycles reset the limit.

No manufacturer/model/camera-ID allowlist was added. Slow networks still retain
the selected camera settings and use the existing frame-dropping policy.
The change does not provide a new ultra-wide 120 FPS or UHD120 capture method.

## Phone check

Install the updated APK over the current app and keep the existing Windows MSI.
Open Check camera compatibility and use Start / resume checks. Existing verified
results should remain; untested normal modes should precede high-speed probes.
If a camera fault occurs, let the camera recover before resuming. Retry unverified
modes explicitly when needed. Share diagnostics after testing.

For the separate stutter investigation, run ultra-wide UHD60 for about one minute
with the same bitrate, decoder and orientation as a smooth main-lens run, then
disconnect and share the PC decoder.log. No repeat covered-lens test is needed.

Host tests cannot verify physical camera recovery or eliminate device stutters.
Validation records for this update are in validation/scan-recovery.
