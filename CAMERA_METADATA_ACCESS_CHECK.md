> Historical development notes: the in-app tests and export actions described here have been removed. See TEST_UI_REMOVAL.md.

# Camera metadata and access check

This source update adds evidence to the existing **Share diagnostics** report. It does not establish a working ultra-wide or main-camera 4K120 route. Application version remains **1.1.29+33**.

## Why this check exists

The supplied Samsung stock-camera reports identify camera 56 for main and camera 58 for ultra-wide. Their static metadata, and the corresponding physical-camera metadata, include 3840 × 2160 at 120–120 FPS in `samsung.android.scaler.availableHighSpeedVideoConfigurations`. The standard high-speed tables omit that combination. The reports do not contain a complete live stream/request configuration that PhoneCam can reproduce.

A table in a system dump does not establish that the same metadata or capture route is accessible to this application. The new check records the application-side result instead of assuming that a missing standard configuration means either hardware incapability or a usable hidden route.

## Report contents

`capabilityInventory` is a separate diagnostic section. The common collector queries enumerated cameras and their physical members on every manufacturer. It records:

- Camera lists before and after inspection, each camera's origin, readable metadata, and exact query failures.
- Characteristics, capture-request, capture-result, session, and physical-request key names, with explicit size limits.
- Standard high-speed size/FPS combinations, optics, and bounded values for listed vendor characteristics.
- Whether a camera was enumerated. Metadata readability is separate from camera-open access, which remains `not_tested`.

The Samsung adapter additionally reads six named characteristics using public Camera2 APIs, including the high-speed table and sensor identity. A missing value, a thrown query error, and a security exception remain separate outcomes. Named checks still run when key enumeration fails or omits the characteristic. On API levels below 29, only already-enumerated keys can be read; unavailable named lookups produce an explicit error.

Only the reported Samsung SM-S928B receives the observed camera-ID metadata hints 20, 56, and 58. These are read-only metadata queries; they are not registered as selectable cameras or attempted recording routes. Other Samsung models use the same named-key inspection without those hints. Other manufacturers use the generic collector without Samsung-specific parsing.

The observed Samsung table is decoded as five-integer records: width, height, minimum FPS, maximum FPS, and an uninterpreted trailing field. Malformed, oversized, or unexpected value types produce no candidates. Every decoded entry remains `vendor_advertised_unverified`, including entries that match a standard table. A failed standard-table query yields an unknown comparison, not a negative match.

The inventory does not open cameras, create sessions, set vendor requests, change mode selection, or weaken lens/cadence verification. This update does not change Dart, Windows, network behavior, capture priorities, dependency locks, or application version.

## Encoder error evidence

The lens-check encoder now reports the failing operation and exception class even when the message is null or blank. Its per-shot JSON includes `encoderErrorDetails`: a bounded stack, cause chain, suppressed cleanup failures, and CameraAccessException/MediaCodec.CodecException details where applicable. A buffer-release error no longer replaces an earlier sample-processing error.

## Validation and build status

Run the independent diagnostic-core checks from the project root:

```bash
python3 tools/test_camera_capability_probe.py
```

The runner compiles the actual portable Java classes with Java 11 compatibility, all compiler warnings enabled, and warnings treated as errors. Eighteen host test scenarios pass, including the real report's Samsung table, malformed tables, absent/denied keys, unlisted cameras, device scoping, physical-ID deduplication, report limits, enumeration changes, and blank/cyclic exception chains.

The existing toolchain was restored, and the Android adapter and Kotlin integration compile against the real Android SDK. All **173 Android unit tests** and **69 Flutter tests** pass, and Flutter analysis is clean. The release APK was built with `flutter build apk --release --no-pub`, retaining version **1.1.29+33**, dependency locks, and the existing signing certificate.

Final APK verification passes for version, signature continuity, ZIP CRC, 16 KB native alignment, and all six ELF libraries. The three Flutter engine libraries match the preceding verified APK. The final DEX contains `capabilityInventory`, `encoderErrorDetails`, and `vendor_advertised_unverified`; these fields were absent from the preceding APK. Evidence and the build log are in `validation/metadata-access`. Intermediate native-strip warnings occurred during packaging; the final packaged native libraries passed the independent integrity checks. Installation and camera behavior still require the physical phone; lint was not run for this build.

Install the updated APK, then use **Share diagnostics** and retain the full `.txt` file. A large clipboard copy can contain only a summary and may omit this section. No lens-cover sequence is needed for this metadata check.

The resulting inventory will show whether the stock-camera IDs and named vendor metadata are accessible to PhoneCam. That evidence determines whether the next capture investigation can use an accessible route or needs a different API integration. It will not itself prove 4K120 recording support.

## API references

- Public typed characteristic keys (API 29): https://developer.android.com/reference/android/hardware/camera2/CameraCharacteristics.Key
- Camera characteristics and key enumeration: https://developer.android.com/reference/android/hardware/camera2/CameraCharacteristics
- Camera enumeration and characteristics access: https://developer.android.com/reference/android/hardware/camera2/CameraManager
- Codec error details: https://developer.android.com/reference/android/media/MediaCodec.CodecException
