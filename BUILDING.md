# TakaCam 1.1.31+35

This branded preview starts from the original PhoneCam Link 1.1.30+34 Android and Windows source archive. The starting archive has SHA-256 abbfb78dbdd006ab8be07e8736d93476485c86af1d6fd18bccf0aab1336aee5f.

The camera capture, encoder, connection and streaming logic are from 1.1.30. The Windows preview retains the original 1.1.30 virtual-camera binary and device registration. A camera picker can still show the legacy virtual camera name.

Settings opens from the gear in both Standard and Advanced mode. It includes the app website, repository, saved System, Light and Dark appearance, Google Play, Microsoft Store and open-source licences. Select the switch itself to change Advanced mode or Mirror horizontally. Tap or click during the introduction to skip it.

The Windows publisher and file metadata are Aditusan. The preview MSI has no trusted Authenticode signature. The Android update package uses the original development signing key. For Android builds, see [SIGNING.md](SIGNING.md). This repository includes a blank configuration template. Keep all keystores and local credentials private.

The application website is https://takacam.aditusan.dev/ and the repository link is https://github.com/Sentinel-Android/TakaCam. Google Play uses the original Android application ID. Microsoft Store uses name search until MICROSOFT_STORE_PRODUCT_ID is set at build time. No listings or websites are published by the app.

## Reference notes from the 1.1.30 source archive

# Building PhoneCam Link 1.1.29

## Prerequisites

- Flutter 3.35 or newer with Android and Windows desktop enabled.
- JDK 17, Android SDK 36, and a compatible Android NDK for the APK.
- Windows 11 SDK 10.0.22621 or newer and Visual Studio C++ tools for the
  Media Foundation virtual-camera API.
- Current Windows Android Platform Tools for ADB mode.
- WiX Toolset 3 or `wixl` to rebuild the MSI.

## Android

```powershell
flutter pub get
flutter analyze
flutter test
flutter build apk --release
```

For Android builds, see [SIGNING.md](SIGNING.md). This repository includes a blank configuration template. Keep all keystores and local credentials private.

Android QR scanning uses Google Code Scanner and the PC QR is rendered by the
pure-Dart `qr_flutter` package. Resolve those dependencies before an offline
build.

The catalogue intentionally validates each size/rate against Camera2 and the
device's available H.264 encoders. Do not replace this with a hard-coded list of
Samsung camera IDs: Camera2 IDs and logical-camera topology vary by vendor and
even by firmware release.

## Windows application and virtual-camera source

From a Windows developer prompt:

```powershell
flutter pub get
flutter analyze
flutter test
flutter build windows --release
```

The CMake project builds `PhoneCamLink.exe`, `PhoneCamSource.dll`, and
`PhoneCamVirtualCameraHost.exe`. The host links `mfsensorgroup.lib` and calls
`MFCreateVirtualCamera`, so this build targets Windows 11 x64.

Copy these runtime components beside `PhoneCamLink.exe` before harvesting the
installer:

- `wifi_direct_host.ps1`
- `README.md`, `BUILDING.md`, `PROTOCOL.md`, `EXPERIMENTAL.md`, and `ADVANCED_MODE.md`
- `platform-tools/adb.exe`
- `platform-tools/AdbWinApi.dll`
- `platform-tools/AdbWinUsbApi.dll`
- the Flutter Windows runtime and `data` directory produced by the build

Include all applicable third-party notices and the full corresponding source
for the modified GPL virtual-camera component.

## MSI

The WiX sources are under `windows/installer`. `Files.wxs` is a harvested
snapshot of the complete runnable bundle. Regenerate it whenever bundle
contents change, then compile it with `Product.wxs` for x64. For example:

```powershell
heat dir bundle -cg PhoneCamFiles -dr INSTALLDIR -var var.BundleDir -srd -out Files.wxs
candle -arch x64 -dBundleDir=bundle -dAppIcon=..\runner\resources\app_icon.ico Product.wxs Files.wxs
light -out PhoneCam-Link-Windows-x64-<source-version>.msi Product.wixobj Files.wixobj
```

The installer is per-machine because it registers the media-source CLSID under
`HKLM\Software\Classes\CLSID`. Its Start-menu folder includes a direct
`msiexec /x` uninstall shortcut.

Do not use `VersionNT64 >= 1000` as the Windows 11 launch condition. Windows
Installer reports compatibility values for `VersionNT64`; `Product.wxs` reads
`CurrentBuildNumber` and requires build 22000 or newer.

## Verification checklist

- Run `flutter analyze` and `flutter test`.
- Install the APK and check each lens's advertised profile list on at least one
  standard Camera2 device and one logical multi-camera device.
- Exercise ADB and LAN Wi-Fi independently.
- Exercise both Wi-Fi Direct roles: PC-hosted QR scanning and the phone-hosted
  manual-credential fallback. Verify the PC path reports unsupported adapters
  cleanly and asks for Windows Mobile Hotspot to be disabled when it conflicts.
- Check orientation/mirror with text in the scene; note that Chrome mirrors its
  local preview independently.
- Confirm **PhoneCam Link** appears in Chrome at each requested media type.
- Test Auto, each named GPU, and CPU decode options; measure glass-to-glass
  latency rather than relying only on network kb/s.
- Install, upgrade, and remove the MSI from the Start-menu uninstall shortcut.

## Test signing and Linux preview packaging

For Android builds, see [SIGNING.md](SIGNING.md). This repository includes a blank configuration template. Keep all keystores and local credentials private.

The 1.1.25 preview MSI uses the selected Flutter 3.47.1 framework/engine pair,
with its matching debug Windows engine, import library, ICU data and freshly
generated Flutter assets. It uses a newly compiled MinGW runner and retains the
verified 1.1.23 bundle's virtual-camera DLL/host and their sources and notices.
This is a test/preview Windows bundle, not an MSVC release/AOT build.
`tools/build_windows_preview.py` reproduces that runner build when given the
extracted original 1.1.19 bundle. For a native Windows release build, use the
Windows command above; the CMake source includes both isolated implementations.

### 1.1.23 experimental disconnect fix

The APK uses the same retained development signing certificate as 1.1.22 and can
update 1.1.22 directly. The uninstall note above applies to the original 1.1.19 /
1.1.21 APKs signed by other keys.

The eight plain-JVM control lifecycle tests are in
`android/app/src/test/java/com/adityavarma/phonecam_link/experimental` and can be
run using `gradlew :app:testDebugUnitTest` from `android` with JUnit 4.13.2.
They use real loopback TCP sockets and do not require an Android device.


### 1.1.25 Advanced mode and reconnect validation

Application version is derived from `pubspec.yaml` (1.1.25+29); Android uses
Flutter's versionName/versionCode and Windows receives Flutter version macros.
The installer ProductVersion is 1.1.25. Updates require the same signing identity.

Run `flutter analyze --no-pub`, `flutter test --no-pub`, and from `android`,
`gradle :app:compileDebugKotlin :app:compileDebugJavaWithJavac :app:testDebugUnitTest`.
The JVM tests include real TCP reset/disconnect/stop cases used by both services.
`python3 tools/test_wifi_direct_host.py` compiles the embedded C# helper and runs
its lifecycle tests using `mcs`/`mono` on Linux. Those are development test tools;
the Windows app only needs its existing Windows PowerShell and WinRT runtime.
Actual WinRT acceptance, device/driver lifetime, Android Camera2/MediaCodec,
and network-loss recovery must be tested on the laptop and phone.

The 1.1.25 APK and Windows preview MSI are built from this matching source.
See VALIDATION.md for package checks and remaining physical-device tests.


### 1.1.27 rebuilding from 1.1.25

This source was extracted into a new directory from the preserved 1.1.25 source
archive, then the camera features and stability corrections were applied.
The 1.1.27 version declarations were pubspec.yaml (1.1.27+31) and Product.wxs
(1.1.27). Older sections above describe historical builds, not this validation.
Android's version values continue to be derived through Flutter.

The retained SDK has framework contents matching revision
6655482ec06e547f90abf8ae7590466f4415978d with its bundled engine
5d531788691ec3404cac0cee66ead4007b177363, Dart 3.13.1. Its reconstructed Git
metadata reports 3.50.0-0.1.pre; this is not proof of an official stable release.
Use the paired artifacts and the actual paths in PHONECAM_ENV.sh.

The Linux Windows preview workflow is:

```sh
flutter assemble --output=build -dTargetPlatform=windows-x64 -dBuildMode=debug debug_bundle_windows-x64_assets
python3 tools/build_windows_preview.py PATH_TO_VERIFIED_1_1_25_BUNDLE OUTPUT_DIR
python3 tools/package_msi.py OUTPUT_DIR/bundle DELIVERABLES_DIR
```

The runner and Flutter UI/embedding are rebuilt; the verified 1.1.25 virtual-camera
DLL/host and support dependencies remain byte-for-byte unchanged. For a full
native MSVC/AOT build use the Windows release instructions above.

### 1.1.29 follow-up

Current source version is 1.1.29+32 in pubspec.yaml, MSI 1.1.29 in Product.wxs.
This follows the preserved 1.1.27 source, adding the lens > resolution > FPS policy
and discovery/runtime validation changes described in RELEASE_1.1.29.md.
Use the same verified framework/engine and cross-build workflow above.
The optional unchanged C# host test still requires Mono mcs, unavailable here.

## Recovered 1.1.29 environment

Source `/tmp/phonecam-toolchains/PHONECAM_ENV.sh` on the prepared Linux host. The selected Flutter 3.47.1 archive restores its original framework Git metadata and matching engine. The JDK17 compiler is in a temporary prefix because the system Java install contains only the runtime. Gradle 8.14.3 uses the verified binary distribution; its wrapper cache reuses that installation. Android application versions are generated by Flutter from pubspec.yaml. No SDK/framework/engine upgrade was made. See the current toolchain manifest for paths and archive hashes.
