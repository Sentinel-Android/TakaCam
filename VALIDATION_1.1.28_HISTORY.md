# PhoneCam Link 1.1.28 validation

Follow-up from preserved 1.1.27, itself rebuilt from the preserved 1.1.25 source.
Current source declares 1.1.28+32 in pubspec.yaml and 1.1.28 in
Windows Product.wxs. Android and runner version values derive from the source.
The separate VALIDATION_1.1.27_HISTORY.md is historical, not current evidence.

## Fresh checks

- Offline Dart dependency resolution passed; no dependency upgrade.
- Flutter analysis: no issues. All 58 Flutter tests passed, including Standard
  and Advanced Android/Windows controls, connected product-only resolutions,
  UHD60 remaining UHD, per-resolution FPS choices, lens changes, pending locking,
  stale polls, bitrate rejection and Mbps-to-bits/s command wiring.
- All 34 Kotlin JVM tests passed: strict resolution-before-FPS policy, fixed and
  variable high-speed ranges, no invented 120 from 240 ranges, distinct physical
  routes, bounded recovery and no rollback to another lens, nested settings reply
  encoding, and actual-rate verification against wall time and codec timestamps.
- All 13 Java transport tests and portable C++17 header/reconnect tests passed.
- All Android Kotlin source compiled against API36. Final Flutter/Gradle Android
  release build passed on 44 frozen application/native/version source files.
  APK versionName 1.1.28, versionCode 32, signature matching 1.1.25,
  ZIP CRC, 16-KB native ZIP alignment and 64-bit ELF LOAD alignment passed.
  ARMv7, ARM64 and x86-64 app/Flutter libraries are included.
- Windows precache, generated embedding/header/wrapper/import library/ICU files
  and debug asset generation passed. Windows runner cross-build passed.
  MSI ProductVersion 1.1.28 and runner 1.1.28.32 verified; all
  49 extracted payloads match the bundle. PE files are x86-64.
  Required non-system runtime imports are bundled. Matched Flutter debug engine
  DLL is 46,622,208 bytes and byte-identical to the verified SDK engine cache.
- Retained native virtual-camera DLL/host and support libraries match the 1.1.25
  bundle byte-for-byte. Nine transport/host source files match 1.1.27 unchanged.
- Original 1.1.27 source/APK/MSI remain unchanged. Build logs, hashes, package
  verification and Android R8 mapping are included under validation/.

## Toolchain and limits

Existing selected toolchain reused: Gradle8.14.3, AGP8.11.1, Kotlin2.2.20,
OpenJDK17.0.20.1, Android API36/build-tools36.0.0/NDK27.0.12077973/CMake3.22.1,
MinGW GCC13-posix and wixl/msitools0.103. No toolchain upgrade or download.
Framework contents match 6655482ec06e547f90abf8ae7590466f4415978d and the bundled
engine 5d531788691ec3404cac0cee66ead4007b177363; Dart3.13.1. Reconstructed Git
metadata displays 3.50.0-0.1.pre, not verified official stable provenance.
Existing tool deprecation/SDK-schema warnings remain nonfatal.

No Android phone or Windows runtime is available here. These tests establish
policy, metadata rules, frame-rate checking logic, command wiring and package
integrity. They do not prove S24 Ultra public-API UHD60/120 exposure, physical
session acceptance, encoder throughput, measured bitrate or long-run stability.
Use Copy camera diagnostics and the reference-device checks in
CAMERA_CAPABILITIES.md if the available menu still differs from Samsung Pro Video.
The production code does not hardcode the S24 chart or silently change codec.

The MSI is a Linux cross-built preview with the matched debug Flutter engine,
not a native Windows MSVC/AOT release build. The unchanged optional C# Wi-Fi
Direct host test could not run because Mono mcs is unavailable.
