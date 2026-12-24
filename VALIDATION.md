# TakaCam 1.1.31+35

This branded preview starts from the original PhoneCam Link 1.1.30+34 Android and Windows source archive. The starting archive has SHA-256 abbfb78dbdd006ab8be07e8736d93476485c86af1d6fd18bccf0aab1336aee5f.

The camera capture, encoder, connection and streaming logic are from 1.1.30. The Windows preview retains the original 1.1.30 virtual-camera binary and device registration. A camera picker can still show the legacy virtual camera name.

Settings opens from the gear in both Standard and Advanced mode. It includes the app website, repository, saved System, Light and Dark appearance, Google Play, Microsoft Store and open-source licences. Select the switch itself to change Advanced mode or Mirror horizontally. Tap or click during the introduction to skip it.

The Windows publisher and file metadata are Aditusan. The preview MSI has no trusted Authenticode signature. The Android update package uses the original development signing key. For Android builds, see [SIGNING.md](SIGNING.md). This repository includes a blank configuration template. Keep all keystores and local credentials private.

The application website is https://takacam.aditusan.dev/ and the repository link is https://github.com/Sentinel-Android/TakaCam. Google Play uses the original Android application ID. Microsoft Store uses name search until MICROSOFT_STORE_PRODUCT_ID is set at build time. No listings or websites are published by the app.

## Reference notes from the 1.1.30 source archive

# Current validation: in-app development tools removed

PhoneCam Link remains **1.1.30+34** with its existing branding and signing identity.
Compatibility scans, covered-lens recordings, automatic setup presentation and
camera-diagnostics copy/share actions are removed from Standard and Advanced.
Normal discovery, lens/FPS verification, encoder setup, fallback and saved camera
preferences retain the previous implementation.

- Flutter analysis is clean; **60 Flutter tests** pass.
- **170 Android unit tests** pass with zero failures, errors or skips.
- Android release build and vital lint pass. APK signature continuity, ZIP CRC,
  six native libraries and 16KB alignment pass.
- Removed test activities, diagnostic provider and test labels are absent from
  the compiled APK. No physical-device execution was performed on this host.
- Developer tests for remaining behavior are retained. Tests exclusive to the
  deleted tools are no longer counted. Windows native source is unchanged.

See TEST_UI_REMOVAL.md and validation/test-ui-removal for the audit and checks.
The following sections describe historical builds.

---

# Current build: 1.1.30 — fix 14 baseline restored

All 130 saved fix 14 source input hashes matched before the version update. This release changes the package version to 1.1.30+34 and excludes later camera modifications. Flutter analysis is clean; 71 Flutter tests and 18 diagnostic tests pass. Android release build, APK signature/integrity/alignment checks, Windows cross-build and MSI payload validation pass. See RELEASE_1.1.30.md and validation/1.1.30. Device behavior has not been re-tested on this host.

The records below are historical and describe earlier experimental builds.

---

# Current validation: UHD60 regression candidate

This controlled rollback suspends live-stream compatibility learning in both
Android services while retaining existing saved records, portable discovery,
lens verification and FPS checks. UHD60 recovery is not confirmed on the phone.
See UHD60_REGRESSION.md and validation/uhd60-regression.

220 Android tests pass. The unchanged Dart and diagnostic code passes 71 Flutter
tests, clean analysis and 18 diagnostic-core checks. Offline release build and
vital lint pass; APK signing continuity, ZIP CRC, six native libraries and 16 KB
alignment are verified. The packaged diagnostic identifier is
uhd60_observer_rollback_1. App version remains 1.1.29+33.

The 21 tests for the removed live observer are absent with that feature; they
were not counted as passing tests in this candidate. The following sections
describe earlier builds.

---

# Current validation: automatic foreground compatibility-check recovery

Application version remains **1.1.29+33**. The checker no longer demands a
manual resume after each camera fault or every two minutes. A user-started
foreground pass permits up to 96 attempts over about eight minutes, waits for
camera settling/availability after confirmed closure, and continues automatically.
Two distinct device-error routes temporarily defer the same high-speed profile.
Twelve camera faults, a 20-second unrecovered device, thermal/inventory changes,
user pause or lifecycle exit still stop the pass. HAL closure can extend timing.
See CAMERA_AUTOMATIC_CHECK_RECOVERY.md and CAMERA_COMPATIBILITY_CHECK.md.

- **198 Android unit tests, 71 Flutter tests and 18 diagnostic-core tests pass.**
  Flutter analysis is clean; release compilation/build and vital lint pass offline.
- APK version/signature continuity, ZIP CRC, 16 KB alignment and all six native
  libraries pass. Flutter engine libraries match the preceding verified engine.
  New scan lifecycle/recovery messages are present in the packaged DEX.
- Changes are limited to checker orchestration/policy and tests/documentation.
  Actual capture recipes and verification, persistent profile pipeline version,
  camera catalogue, both streaming services, front-view choices, Windows code,
  protocols, source version, locks and Gradle configuration are unchanged.
- The latest supplied device report has 55 saved successes. These remain valid
  for matching recipes; no cache reset is required. Front wide/group views are
  retained. 8K remains out of scope. No ultra-wide120 or UHD120 unlock is claimed.
- New automatic recovery/lifecycle/thermal behavior requires phone execution.
  This host validation does not guarantee a faulty HAL will recover or close.
  Full Android lint was not rerun; earlier baseline findings remain open.

Evidence: validation/automatic-check. APK SHA-256: `9ab76c577b47f8a0c99d77f077ed25e26b4755a1fbc141e12f4a66703a817c96`.

Historical validation follows and describes preceding source versions.

---

# Current validation: scan ordering, bounded high-speed recovery, lens-wide stutter review

Version remains **1.1.29+33**. Normal camera modes now precede high-speed probes
across all lenses; setup pauses after camera/capture faults. Both Android
streaming services defer remaining high-speed recipes for a lens/size/FPS after
two distinct device-error routes in one edit/recovery cycle. Saved successes,
lens identity verification and Lens > Resolution > FPS remain in force.
See CAMERA_SCAN_RECOVERY.md and CAMERA_COMPATIBILITY_CHECK.md.

- **193 Android tests, 71 Flutter tests and 18 diagnostic-core tests pass.**
  Flutter analysis is clean. The existing NV12 test passes all 94 pixel cases.
- Release build and release-vital lint pass. The first offline build lacked
  lint-gradle 31.11.1 in the cache; the normal online build fetched the matching
  lint dependencies and succeeded without source/build-configuration changes.
  Full Android lint was not rerun; prior baseline findings below remain open.
- APK version/signature continuity, ZIP CRC, 16 KB alignment and all six native
  libraries pass. The Flutter engine matches the previous delivered APK.
- Existing Windows NV12 and Android sender-queue stutter fixes are shared across
  all lenses and both experiences. Windows source and sender-queue logic are
  unchanged. No MSI rebuild is needed. Source version/locks/build config remain
  unchanged; new source and matching APK are packaged together.
- The supplied report verifies ultra-wide UHD60 startup at 32/50 Mbps, but has
  no PC timing evidence for the reported intermittent stutter. No stutter fix
  or working ultra-wide120/UHD120 capture method is claimed by this update.
- Installation, revised scan ordering and recovery on the physical phone remain
  unverified. Existing compatibility results are retained; no pipeline-version
  invalidation is introduced because verification semantics did not change.

Evidence: validation/scan-recovery. APK SHA-256: `7305a867b1caf1db5bd5e874e33204d91ffb88d64be4023e40c7e9216cd6ae7d`.

Historical validation follows and describes earlier source versions.

---

# Current validation: persistent camera compatibility checks

Version remains **1.1.29+33**. The APK adds a foreground, resumable local camera checker,
a bounded atomic device profile, verified recipe preference in Standard and Advanced,
and typed Samsung vendor discovery. Camera permissions refresh every cached catalogue.
Additional vendor-only UHD120 entries remain pending a usable capture method; this is
not a verified ultra-wide120 or UHD120 fix. See `CAMERA_COMPATIBILITY_CHECK.md`.

- **188 Android unit tests, 71 Flutter tests and 18 diagnostic-core tests pass.** Flutter
  analysis reports no issues. Final Android Kotlin/Java compilation and release build pass.
- APK version/signing continuity, ZIP CRC, 16 KB alignment, all six ELF libraries and
  packaged checker fields pass independent verification. Flutter engines match the
  preceding verified APK. Intermediate native-strip warnings were checked against the
  final intact package; a stale generated-symbol packaging failure was recovered by
  regenerating those build intermediates. No dependency or build-version changes.
- Android lint ran and reported **40 errors on statements already in the baseline**
  (Wi-Fi permission/API checks, existing camera API checks and manifest location setup).
  No errors were reported in the new checker. Full Android lint is not clean; its report
  and baseline statement audit are retained, without suppressions or a lint baseline.
- Lens > Resolution > FPS, live stream verification, network frame-dropping behavior,
  Windows code and protocol remain unchanged. The cache prefers matching tested
  recipes; temporary failures remain retryable. Confirmed live wrong-lens outcomes
  revoke matching saved success.
- Installation, camera/HAL execution, the native setup screen and persistence across
  process restarts still require a physical phone run. No hardware success is claimed.

Evidence: `validation/compatibility-cache`. APK SHA-256: `1ac911fbb6d6ef46d073ffed368cf42de197b60c16f9c5ffad4e186550ab0049`.
The source archive includes the matching app/build/test inputs and test/integrity logs.

Historical validation follows and describes earlier source versions.

---

# Current validation: camera metadata/access APK

The release APK includes the metadata/access inventory and nonblank lens-check encoder errors. Version remains **1.1.29+33**. **18 portable Java diagnostic-core tests**, **173 Android unit tests**, and **69 Flutter tests** pass; Flutter analysis is clean. Android Java/Kotlin compilation uses the real SDK. See `CAMERA_METADATA_ACCESS_CHECK.md` and `validation/metadata-access`.

**The updated APK was built successfully** with the restored Flutter 3.47.1, Gradle 8.14.3, JDK 17.0.20, Android API 36, and build-tools 36.0.0. Version/signature continuity, ZIP CRC, 16 KB native alignment, all six ELF libraries, and packaged diagnostic fields pass independent verification. The Flutter engine libraries match the preceding verified APK. Intermediate native-strip warnings were checked against the final package; its libraries are intact. No application code, version, dependency, or build-configuration change was required to build it. Installation and device behavior are unverified; lint was not run. Earlier APK hashes and build/test records below describe earlier source versions.

Source comparison confirms changes are limited to diagnostic collection and lens-check error evidence, plus their tests/documentation. Dart, Windows, both streaming services, camera mode/identity policy, dependency locks, Gradle configuration, and version remain unchanged. Metadata candidates are never registered as usable capture modes.

---

# Alternate preview high-speed route diagnostic

Source version remains1.1.29+33.173 native unit tests and69 Flutter tests passed; Flutter analysis clean. APK offline v2 signature/content, identity, ZIP CRC,16KB native alignment and all6 native images verified against preceding recorded hashes. See validation/alternate-preview and CAMERA_ALTERNATE_PREVIEW_ROUTES.md. Physical-device execution is required; no ultra-wide120 fix or UHD120 support is claimed. Production camera catalogue, both streaming services, Dart, Windows and lockfiles match the baseline.

# Current validation: visual reference timestamp correction

Step 1 could report "No image from the requested capture phase" because its
sensor-time boundary was compared directly with the default monotonic encoder
Surface clock. Diagnostic outputs now explicitly use sensor/exposure timestamps
on API33+, consistently across normal reference, warmup and high-speed sessions.
Known REALTIME sensors on API30–32 use a measured monotonic offset; unknown clocks
fail explicitly. The failed-step archive has not been supplied, so the corrected
code defect is consistent with the symptom but not a measured device diagnosis.

169 native release unit tests pass (4 new clock/phase regressions), all69 Flutter
tests pass, and analysis is clean. Offline dependency resolution succeeds and the
lock is unchanged. Normal streaming services, Dart, Windows, version and build
configuration are byte-identical to the preceding build. The startup helper adds
an optional diagnostic output configuration; production callers keep the default.

The normal reference still requires verified lens identity and an extracted image
before enabling later captures. Missing frames, phase mismatch and decoder errors
have distinct reports; share the ZIP after a failed step if needed. No arbitrary
startup-frame fallback, mode promotion or UHD120 unlock is included. Phone-camera
execution remains unverified. Keep the current Windows MSI with its latency fix.

Release APK and source integrity evidence is recorded in validation/visual-timing.
Historical validation follows; its claims apply to the preceding builds.

---

# Current validation: local visual lens comparison

The latest device report verifies ultra-wide during normal startup, while the
high-speed lens metadata again matches main optics despite the requested/result
zoom remaining0.6. The current addition distinguishes actual routing from incorrect
metadata through local normal/uncovered/covered-lens videos and images. See
CAMERA_VISUAL_LENS_CHECK.md. This is diagnostic instrumentation, not a claim that
ultra-wide120 or UHD120 is fixed.

- 165 Android unit tests pass (9 new);69 Flutter tests pass (3 new); analysis clean.
- Offline dependencies succeed; source-controlled versions, dependency locks and
  Gradle configuration unchanged. Application remains1.1.29+33.
- Production camera discovery, optical verification, mode priorities and fallback
  are unchanged. Services only gain a guard against starting during a diagnostic
  capture. The test does not publish video or register any mode as supported.
- Normal reference is required before probe shots. Probe images are explicitly
  unverified; covered-lens instructions do not prove correct physical occlusion.
- Duration, byte/frame, keyframe and timestamp bounds plus ownership-token behavior
  are unit-tested. Actual Android camera/muxer/retriever/UI execution still needs
  physical-device validation. No emulator or physical phone was available here.
- APK integrity/source version/signature/native checks are recorded in the current
  validation directory. Windows source remains byte-identical; keep the current MSI.

Stop service > Camera controls > Lens visual test. Choose0.6 and FHD, hold the phone
fixed and perform all four captures, following cover cues. Share comparison ZIP.
Repeat at HD if needed. The ZIP includes images, clips, timing and camera reports.

---

Historical validation follows; earlier statements describe preceding builds.

# Current validation: establish the physical lens before high-speed capture

The supplied post-build report demonstrates that the unprimed logical optical
probe stayed on the main lens while ultra-wide120 was selected. The pipeline
correctly rejected the wrong lens and restored ultra-wide HD/FHD60. Direct
ultra-wide120 measured about60FPS; pinned routes failed with Camera error4.

Current change: normal-session optical startup on the same CameraDevice and
encoder Surface, target lens verified before normal-session closure, then a
fresh high-speed session with independent lens/FPS verification. The uniquely
widest member uses the discovered zoom-out boundary. Supported API36 zoom-method
requests are explicit. New request/result/batch diagnostics capture what the
platform actually applies. See CAMERA_LENS_PRIMING.md.

- All156 Android release unit tests pass (12 new regressions);66 Flutter tests
  pass and Flutter analysis is clean. Offline project dependency resolution
  succeeds after restoring missing cache packages; locks remain unchanged.
- Release APK integrity/signature/version/native verification results are in
  validation/lens-priming/apk-verification.json.
- Source version1.1.29+33 and Gradle configuration unchanged; no version overrides.
- Windows source is byte-identical to the accepted NV12 fix; keep the current MSI.
- The new primed route is unverified on phone. UHD120 remains unexposed/unresolved.
- Test ultra-wide FHD120 and HD120; share the complete diagnostics TXT, including
  any fallback. Look for lensPrimingStarted/Verified/Failed and highSpeedRequestBatch.

The runtime reset removed the preceding toolchain. Flutter3.47.1 with its bundled
engine, Gradle8.14.3 and Android SDK packages were restored and verified. The system
JRE17.0.20 lacked javac and failed initial native task creation; full matching
JDK17.0.20 was restored, and the final native test build passes. No application
change was needed for that environment failure. No Windows tools/build required.

---

Historical validation follows; earlier claims describe preceding builds.

# Current validation: logical high-speed camera lens route

Full device diagnostics show main HD/FHD120 and UHD60 working, direct ultra-wide
HD/FHD120 delivering about60FPS, and pinned ultra-wide high-speed outputs failing
with Camera error4. See CAMERA_LOGICAL_HS_ROUTE.md and the compact report evidence
in validation/logical-hs/device-evidence.json.

This patch adds an unpinned logical-camera optical routing probe for non-default
physical lenses using discovered optics and zoom limits. It requires the actual
physical lens and measured encoded FPS to pass before the pipeline becomes ready.
Wrong-lens settling is bounded to500ms for new probes only. Existing routes and
lens > resolution > FPS fallback remain. Both Standard and Advanced are covered.
UHD120 remains unexposed and unresolved; it is not added speculatively.

- Offline dependencies succeed with unchanged lockfile; Flutter analysis clean.
- All66 Flutter tests and144 Android release unit tests pass (13 new cases).
- Release APK identity/signature/ZIP/native results are saved alongside this note.
- Version1.1.29+33 unchanged; no build version overrides.
- Windows source and the working MSI are retained with the accepted NV12 fix.
- New route remains unverified on the physical phone; test ultra-wide FHD120/HD120
  and share the complete diagnostics TXT, including automatic fallback if any.

---

Historical validation follows; older statements describe preceding builds.

# Current validation: Windows NV12 processing fix

The new decoder(1).log identifies CPU orientation/visible-frame processing as
a bottleneck: ADB receives approximately 60 video packets/s at UHD60, but the
PC publishes approximately 29–31 frames/s and repeatedly overflows its encoded
queue. See PC_NV12_COPY_FIX.md and validation/nv12-copy/device-evidence.json.

The current native clients bypass unnecessary packing/transformation of tight
landscape frames, reuse scratch buffers, and accelerate right-angle rotation
and mirroring. No camera/quality/recovery policy, Android/Dart, virtual-camera
component or source-controlled version change was made. Current phone APK is
retained; a new APK was not needed.

- 94 pixel/reference cases pass on both SIMD and forced scalar implementations,
  including every orientation/mirror pair, partial tiles and HD/FHD/UHD.
- Address/undefined sanitizers pass with leak detection disabled because the
  known runtime tracing/proc restriction prevents LeakSanitizer.
- Seven existing timing scenarios and two video-policy test executables pass.
- Offline pub get succeeds without lock changes; Flutter analysis is clean;
  all 66 Flutter tests pass. Android checks below are historical, not rerun.
- MinGW preview cross-build succeeds for both native clients and the runner;
  fresh Windows assets use the matched Flutter3.47.1 debug engine.
- All 52 MSI payload files match extracted contents;10 PE files pass integrity
  checks. No missing runtime dependencies. Retained engine, virtual-camera,
  host and support DLLs match the preceding verified MSI. Application version
  declarations remain1.1.29+33 / MSI1.1.29; no overrides.
- Local processing benchmark shows a large improvement; it is a Linux CPU
  microbenchmark, not a Windows-device FPS/latency measurement. See the saved
  benchmark source/results. The measured CPU bottleneck is addressed in code;
  post-fix playback and remaining end-to-end latency are unverified.

Install the new MSI, keep the phone APK, and collect a UHD60 landscape/90-degree
run for about a minute per orientation before disconnecting and sharing the log.
New Pipeline begin lines include nv12_copy=2. Timings end at the shared-memory
producer; virtual-camera consumer/display behavior remains outside that scope.

---

Historical validation follows. Its statements describe the preceding builds.

# Current validation: PC pipeline timing diagnostics

The current diagnostic Windows MSI adds periodic timing/counter summaries to
Standard and Advanced clients and fixes the misleading shutdown saturation
warning. Android/Dart/camera behavior, application version declarations and
virtual-camera components remain unchanged from the saved sender-recovery
source. The current phone APK is retained; no new APK build was necessary.

- Seven deterministic timing/policy scenarios pass, including cancellation,
  source PTS regression, cross-window stalls, and actual bitrate/rate math.
- Two existing C++ video policy test executables pass.
- Address/undefined sanitizers pass. LeakSanitizer cannot inspect /proc under
  this runtime's tracing restrictions; its unsupported-run log is retained.
- Offline dependency resolution succeeded; Flutter analyze is clean and all
  66 Flutter tests pass. Android tests from the preceding section are historical
  checks; unchanged Android code was not rebuilt/retested in this PC-only update.
- Both native clients and the runner cross-build successfully with MinGW13
  POSIX, matched Flutter3.47.1 debug engine and fresh Windows assets.
- All51 MSI payload files match extracted contents;10 PE files have valid
  bounds/architecture. Version resources derive from pubspec1.1.29+33; MSI1.1.29
  derives from its existing matching source declaration. No missing external
  runtime imports. Virtual-camera/host/support DLLs match the preceding MSI.
- This is a Linux cross-built preview. Installation, hardware runtime and the
  actual stutter cause remain unverified. Timing ends at shared-memory writing;
  it does not measure the virtual-camera consumer or display.

See PC_PIPELINE_TIMING.md and validation/pc-timing for metric definitions,
collection instructions, logs, and integrity reports. The validation history
below describes preceding builds and is not a claim of additional current tests.

---

# Encoded queue recovery validation

Version remains1.1.29+33 from source, with Android name/code derived from Flutter and no overrides. See CAMERA_SENDER_RECOVERY_FIX.md. This update changes only the Android queue recovery path in both experiences through a shared helper. Queue capacity stays6 and camera/bitrate/transport/protocol/Windows behavior remains unchanged. The previous diagnostics copy/share and bitrate/output-size telemetry are retained.

131 native release unit tests passed with zero failures/errors/skips, including8 new recovery regressions plus all123 preceding cases. All66 Flutter tests passed again and analysis found no issues. New cases exercise keyframe overflow and valid following frames, predictive-frame overflow, headers versus keyframes, repeated waits, FIFO/capacity, normal recovery, independent clients and a transport reset during insertion. A retained keyframe no longer incorrectly starts another wait or redundant sync request. Fresh reset requests are not overwritten.

The release APK passed source version identity, signing continuity, ZIP CRC,16KB native ZIP alignment,64-bit LOAD alignment and all6 ELF section bounds. All3 Flutter engine binaries match the SHA256-verified preceding diagnostics-fix APK, whose retained audit matches the original1.1.25 engine/certificate checks. All105 frozen application/test inputs match the source ZIP. Reports, logs, mapping, patch and checksums are under validation/sender-recovery.

Pasted text(7).txt confirms main3840x2160 output, sensor60.030FPS, startup encoder59.042FPS, target50Mb/s and latest encoded49.922Mb/s, with0 active UHD60 capture failures. The32Mb/s attempt reached ready too. The user confirmed compression quality improved but mild stutters/latency occur at32 and50 overADB. This clipboard summary omits605 earlier events and supplies no send-duration, PC decode timing or end-to-end latency trace. It does not establish that the corrected queue edge case caused those observed stutters. Its FPS check is startup verification, not a continuous frame-pacing guarantee.

The summary also shows ultra-wideFHD120 Camera error4 on pinned/direct routes (including variable30-120), with0 encoded frames, and recovery toFHD60. That camera/HAL problem remains unresolved. MainHD/FHD120 andUHD60 remain confirmed on the preceding build. The new queue path still needs phone execution; complete latency elimination and an ultra-wide120 fix are not claimed.

Dart and Windows sources are unchanged; the existing Windows1.1.29 companion remains compatible and no MSI build is needed. If hitches persist, the useful PC trace is %LOCALAPPDATA%\PhoneCam Link\decoder.log after an ADB UHD60 test. Phone Share diagnostics supplies the full report instead of a clipboard summary.

Temporary/home/tool caches were absent again, including the previously selected workspace tool folder. The same verified Flutter/engine/Gradle/JDK/SDK versions were restored without changing versions, deleting source/deliverables, or selecting an unverified newer version. Windows tools/artifacts remain absent in this Android-only environment; historical evidence stays historical. Exact current selections and provenance are in PHONECAM_TOOLCHAIN_MANIFEST.txt and PHONECAM_ENV.sh.
