# PhoneCam Link 1.1.29 validation

Source recovered from saved 1.1.28; unsaved 1.1.29 changes were restored and all results below rerun in this environment. Source version is 1.1.29+33. Current reports are under validation/1.1.29; older root validation files and historical documents describe earlier builds.

- Flutter 3.47.1 / Dart3.13.1, framework6655482ec0 and matching engine5d53178869. Gradle8.14.3, AGP8.11.1, Kotlin2.2.20, full JDK17.0.20.
- Dependency resolution completed without dependency upgrades. Flutter analyze: no issues. Flutter tests: 58 passed.
- Release Android native tests: 41 Kotlin and 13 Java passed, including fallback order, fixed-rate preference, frame-rate query candidates, startup/reordered/duplicate timestamp handling, cleanup and control connections.
- Two portable C++ policy binaries passed. Both standard and Advanced Windows runners compiled.
- Windows assets and all required ephemeral files verified against checksummed engine archives. The debug engine DLL is a complete 46,622,208-byte AMD64 DLL.
- APK: source version1.1.29/code33, development signature matches baseline1.1.25. ZIP CRC, all six native ELF section bounds, 16 KB ZIP/64-bit LOAD alignment passed. Flutter engine binaries match baseline25 byte-for-byte. A transient ARMv7 stripping warning in the first attempt did not affect final integrity.
- MSI: ProductVersion1.1.29 and runner1.1.29.33; extracted payloads match prepared bundle; PE section bounds and runtime dependencies verified. Virtual-camera/support components retained byte-for-byte from baseline25. Core app binaries are AMD64; Google ADB helper remains valid I386.
- Frozen application source hashes verified unchanged after build. Current logs, native XML test reports, R8 mapping, archive provenance and actual selected toolchain paths are included.

The Windows package is a Linux MinGW cross-built preview using the debug Flutter engine, rather than a native MSVC optimized release. No Android device, Windows installer or physical camera was available for execution. S24 Ultra UHD60/120 support and actual Stop/Start behavior require hardware testing. Run matching APK/MSI for video protocolv3, then copy camera diagnostics after a failed120 FPS attempt before restarting the app.
