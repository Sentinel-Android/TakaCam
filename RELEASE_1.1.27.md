# PhoneCam Link 1.1.27

Base: PhoneCam-Link-Source-1.1.25.zip, SHA256
`a1f95b317eeac67d5b67aa66a87a00744c4935b13de19219252b783bcb635795`.
The 1.1.25 and 1.1.26 source/deliverables remain preserved.

- Retains 1.1.25 Standard/Advanced transport, Wi-Fi Direct and decoder behavior.
- Reapplies dynamic camera discovery, focal-length labeling, real physical camera
  IDs/output routing and per-lens size/FPS checks. No device-specific lens tables.
- Removes Auto/system lens selection. Keeps a selected explicit physical lens;
  a lens switch preserves UHD and reduces only FPS whenever supported.
- Filters both connected and idle menus to HD/FHD/UHD and advertised product FPS.
- Corrects phone settings replies that previously passed JSON objects through a
  Flutter codec that cannot serialize those objects.
- Applies validated H.264 bitrate targets through supported CBR/VBR encoders.
- Retries runtime-rejected session/encoder variants, watches first video output,
  restores the last working capture after failure, and bounds recovery attempts.
- Closes old camera/codec resources before replacing capture; waits for readiness
  before attaching PC video clients. Truncated headers during reconfiguration
  cause reconnection instead of permanent video shutdown.

Physical-device validation is still needed: S24 Ultra UHD/120 on main/ultra-wide
where public Camera2 and H.264 expose it; telephoto/front UHD/60; physical 3x
sensor cover test; repeated connected phone/PC controls and bitrate changes.
Stock Pro Video capabilities do not establish third-party Camera2 availability.

Windows MSI is a Linux cross-built preview with the matched debug Flutter engine,
not a native MSVC/AOT release. Hardware decoder/camera timing cannot be validated
in this Linux container.
