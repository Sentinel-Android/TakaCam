# PhoneCam Link 1.1.29

Stop Service now ends the PC video session. Starting the phone service creates a new host identity; the PC must explicitly Connect again. Matching Android and Windows 1.1.29 packages are required for video protocol v3.

Camera discovery queries API 35+ session characteristics with each requested frame rate, rather than relying only on the default session rate list. Returned metadata and exact session support checks are still required. Fixed frame rate variants are preferred, and the runtime rate check tolerates startup and codec presentation reordering. Runtime diagnostics distinguish sensor timing from encoded output and retain recent failed attempts.

Lens > resolution > FPS remains the fallback order. Network congestion does not adjust selected camera settings or bitrate. Only HD/FHD/UHD and 24/30/60/120 are offered where discovered.

S24 Ultra UHD60/120 availability has not been verified on hardware. Stock Pro Video support is a reference, not a capability override. Copy camera diagnostics immediately after a failed high frame rate attempt to distinguish public camera API limits, routing, and encoder failures.

Fresh analysis, 58 Flutter tests, 41 Kotlin tests, 13 Java tests and two portable C++ policy binaries passed. See VALIDATION.md for package integrity and hardware limitations. Windows remains the Linux cross-built preview runner with retained virtual camera components, not a native MSVC release build.
