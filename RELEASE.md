# TakaCam 1.1.31+35

## Running this preview

For Android builds, see [SIGNING.md](SIGNING.md). This repository includes a blank configuration template. Keep all keystores and local credentials private.

The package ID, native channel names and saved preferences are retained. The approved TakaCam logo and the website corner wordmark are in assets/brand. The light and dark colours are recorded in THEME.json. The app, repository and store destinations are defined in lib/branding.dart. Google Play uses the Android application ID. Microsoft Store opens a name search unless a product ID is configured.

## Release checks

Flutter analysis completed cleanly and 67 tests passed. The build environment includes package integrity checks and test logs. Tests use simulated platform channels. Physical installation, device operation, external browser and store availability still need live verification.

The main APK uses the development certificate from PhoneCam Link 1.1.30. The optional Aditusan test APK has a different development certificate and is for a clean install on a separate device or test profile with no other installation of the package. The Windows installer lists Aditusan as manufacturer. No trusted Windows code-signing certificate was supplied.

Wide screens use two columns above a 900 logical pixel breakpoint, with status and connections on the left and camera controls and quality on the right. The original 1.1.30 virtual camera and its system device name are retained.
