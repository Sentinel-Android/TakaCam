# PhoneCam Link 1.1.27 validation

This release was rebuilt in a new directory from the preserved
PhoneCam-Link-Source-1.1.25.zip (SHA256
`a1f95b317eeac67d5b67aa66a87a00744c4935b13de19219252b783bcb635795`).
The version was changed to 1.1.27+31 at the user's request. Android version values
are derived from pubspec.yaml; Windows installer version 1.1.27 matches it.
The prior 1.1.25 validation is retained separately as historical evidence.

## Fresh checks

- Offline Dart dependency resolution: passed; no dependency upgrade requested.
- Flutter analysis: no issues.
- Flutter tests: all 54 passed, covering Standard/Advanced on Android/Windows,
  connected HD/FHD/UHD menus, removal of automatic lens entries, pending-edit
  locking and polling recovery, stale polls, minimal lens/FPS adjustments,
  bitrate rejection and Mbps-to-bits/s wiring, plus baseline transport tests.
- Kotlin JVM tests: all 24 passed. Includes real Flutter StandardMethodCodec
  encode/decode of nested settings replies, bounded retry/rollback/commit policy,
  size/FPS discovery, separate regular/high-speed variants and fixed/variable
  request ranges, and the user-provided S24 Ultra fixture (not runtime constants).
- Java transport/disconnect tests: all 13 passed.
- Native Windows header recovery test executable: passed (host C++17). It checks
  incomplete/EOF headers reconnect while invalid complete headers are rejected,
  including UHD120 and protocol boundary cases.
- Final Android release APK: Flutter/Gradle build passed on frozen application
  sources. AGP 8.11.1, Kotlin 2.2.20, Gradle 8.14.3, OpenJDK 17.0.20.1, API 36.
  Tool deprecation warnings were retained; the established toolchain was reused.
- APK: versionName 1.1.27/versionCode 31; valid signature matching the 1.1.25
  development certificate, ZIP CRC pass, 16-KB native ZIP and 64-bit ELF LOAD
  alignment pass. ARMv7, ARM64 and x86-64 Flutter/app libraries included.
- Windows Flutter ephemeral embedding files and debug assets generated successfully
  from the selected paired framework/engine. Full Windows runner cross-compilation
  passed; MSI ProductVersion 1.1.27 and runner 1.1.27.31 checked. Every extracted
  MSI payload matches the prepared bundle. PE files are x86-64.
- Selected Windows debug Flutter DLL: 46,622,208 bytes; equals the verified engine
  cache. Import library, Flutter headers/C++ wrapper, ICU and kernel assets present.
- Baseline Wi-Fi Direct controllers, control connection/network scope classes,
  PC group roster and native virtual-camera sources were retained byte-for-byte.

## Limits

The Windows MSI is a Linux cross-built preview with the matched debug Flutter
engine. The existing 1.1.25 virtual-camera DLL, host and support dependencies are
retained byte-for-byte. This is not a full native Windows MSVC/AOT release build.

The optional unchanged Wi-Fi Direct C# host test was not executed successfully:
this runtime lacks Mono's mcs compiler. Host script/source remains unchanged from
1.1.25. This does not affect Windows PowerShell's on-device Add-Type compilation.

The selected Flutter SDK contents match canonical framework revision
6655482ec06e547f90abf8ae7590466f4415978d and its bundled engine
5d531788691ec3404cac0cee66ead4007b177363. Reconstructed Git metadata displays
3.50.0-0.1.pre; that label is not verified official release provenance.

No Android phone or Windows runtime was available. Tests establish policy,
serialization, command wiring, build and package integrity; they do not establish
S24 Ultra Camera2/vendor session acceptance, actual UHD120 throughput, sensor
routing on hardware, measured bitrate, Windows decode timing or long-run stability.
Use the reference-device checks in CAMERA_CAPABILITIES.md. Stock Pro Video modes
are never fabricated as public third-party camera capabilities.

MSI verification: all 48 extracted payloads match; non-system runtime imports are bundled.

Android release R8 mapping is included as validation/android-r8-mapping.txt for retracing phone crash logs.
