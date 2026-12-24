# Validation for 1.1.25+29

## Changes and tests

- Standard Wi-Fi Direct group controls and role switching fixed on Android and
  Windows. See STANDARD_WIFI_DIRECT_FIX.md.
- Flutter static analysis: no issues. All 18 widget tests pass.
- Android Kotlin/Java debug compilation and all 13 JVM tests passed for the
  Android lifecycle changes. Release APK compilation passed for version 1.1.25+29.
- Windows flutter_window.cpp and phonecam_client.cpp pass MinGW C++17 syntax
  checking. The preview runner is compiled from this source and uses the matching
  Flutter 3.47.1 debug engine and fresh Windows assets.
- Native virtual-camera source DLL and host are retained byte-for-byte from the
  supplied working 1.1.24 MSI. This is the same preview packaging approach used
  by the previous release; it is not an MSVC release/AOT Windows build.
- pubspec.yaml declares 1.1.25+29; Android derives versionName/versionCode from
  Flutter, the Windows runner derives 1.1.25.29 from Flutter version macros, and
  the installer declares ProductVersion 1.1.25. Versions were changed explicitly
  at the user's request.

## Device testing

Real Android Wi-Fi Direct and Windows WLAN group transitions require physical
retesting. Automated UI tests simulate bridge results; MinGW compilation does
not exercise Windows networking APIs on this Linux build host.

## Delivered artifact integrity

Final APK/MSI version, signature/alignment and installed-payload verification
results are appended after packaging.

- Universal release APK built successfully: versionName 1.1.25, versionCode 29.
- APK signature verified and matches the prior development certificate; ZIP CRC,
  ELF architecture checks and 16-KB native alignment passed.
- APK bytes: 50432792; SHA256: `02f47102f1daa5e42a7994f3d87a06057894c77dccedb453cc28cd055c77e8a4`.
- Windows preview MSI built successfully: ProductVersion 1.1.25; runner resource
  version 1.1.25.29. All 46 extracted payload files hash-match the prepared bundle.
- MSI bytes: 40760320; SHA256: `8ebe33d65b07853ff4d09e522029ed63ae6754732c5d2bb1a90146ffe51ffee5`.
- Windows non-system runtime imports are present; retained virtual-camera DLL/host
  hash-match the supplied working 1.1.24 MSI.
