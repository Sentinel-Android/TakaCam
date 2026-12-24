# PhoneCam Link 1.1.28

Follow-up to 1.1.27, retaining its connected-setting serialization, camera/encoder
cleanup, reconnect, H.264 bitrate, explicit physical lens and transport changes.

- Apply lens > resolution > FPS to every edit. FPS choices match the selected
  resolution. UHD60 stays UHD; unsupported UHD120 chooses UHD60/30 before FHD.
- Discover high-speed-only sizes and advertised variable high-speed ranges; retain
  direct and logical/physical routes to the same exact sensor. Add exact-sensor SDR
  recording profiles and supported API35+ frame-rate-aware session queries.
- Retain camera mode evidence independently of conservative AVC rate metadata.
  Hardware encoder probes remain bounded and validate delivered high-FPS video.
- Check encoded delivery at 60/120 FPS before committing; retry by resolution
  before FPS. Transient failures do not permanently hide options. Recovery cannot
  silently restore a different lens. No Auto lens selection.
- Forward configuring state and persistent adjustment reasons to PC; provide
  phone-side camera diagnostics without Wi-Fi credentials.

No device-specific capability table is present in production code. The user-supplied
S24 Ultra chart is a fixture/reference, not proof of third-party API availability.
Actual S24 capture/throughput and Windows runtime testing remain required.
See CAMERA_CAPABILITIES.md and VALIDATION.md.
