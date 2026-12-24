# Camera capabilities and bitrate controls

## Behavior

Both Standard and Advanced mode share a Camera2 catalog and mode-selection
policy. Each lens has its own size/FPS list. Phone UI edits, PC commands, and
stream startup revalidate the complete choice. A valid setting is retained.

The priority is always **lens > resolution > FPS**, including an explicit FPS edit.
First preserve the selected physical sensor. Keep the requested resolution whenever
any mode at that resolution works, then choose the highest supported FPS at or
below the requested rate. Only reduce resolution after all modes at that size are
unavailable. Choose the largest size no larger than requested, then its closest
supported FPS. If no downgrade exists, choose the smallest available size/rate.
A valid selection remains unchanged; returning to a faster lens does not upgrade FPS.

Examples: main/UHD120 → tele/UHD60; UHD120 unavailable but UHD30 available →
UHD30, even if FHD120 exists. If UHD is absent, prefer FHD30 over HD120.
Never substitute another lens or digital zoom during recovery. If the newly
selected lens cannot capture any supported mode, stop capture and explain the
failure. A preflight rejection leaves the existing capture intact and reports it.

Resolutions and frame rates in the UI come from the selected lens. Empty
capability lists are unavailable, not unrestricted. Polling cannot overwrite
an idle selection or a selection made after the poll began. Rejected settings
restore the native configuration and display the error.

## Physical cameras

Enumerate openable camera IDs and the physical IDs of logical cameras. Prefer
an independently openable physical device when its ID is explicitly exposed, while
retaining other explicit routes to the same exact sensor as fallback variants.
Otherwise configure the logical device's encoder output using that physical
camera ID via OutputConfiguration/SessionConfiguration. Physical routing does
not apply an optical-scale multiplier as digital zoom. Different sensors are
never merged merely because their focal lengths or fields of view are close.

Focal lengths and sensor dimensions provide display labels only. Logical system-selection entries are omitted. Each offered choice identifies
an openable physical device or a routed physical output; there is no Auto lens
selection mode.

The catalog exposes per-lens modes, normal FPS ranges, high-speed session flags,
focal lengths, and sensor/routing IDs. Camera ID changes and permission-result
callbacks refresh discovery. Runtime failures are excluded only within the active
edit attempt; a transient failure never permanently removes 120 FPS from menus.
Regular/constrained sessions, fixed/variable ranges and exact physical routes remain
separate retry variants. Recovery tries up to six alternatives at the same lens,
resolution before FPS. Rollback is allowed only on the same lens; it cannot undo
an accepted lens selection. Configurations below 60 FPS commit on first video.
At 60/120 FPS a warm-up and encoded-frame sample must deliver at least 85% of
target against both codec timestamps and elapsed time before the pipeline is
announced ready. Delivery below target is rejected and follows the same fallback
order. The first-frame watchdog also catches completely stalled attempts.
There is no hidden substitution with digital zoom.

## Size and FPS evidence

Regular size/timing metadata is combined with exact-sensor SDR recording
profiles and frame-rate-aware recording-session queries on API 35+ where the HAL
supports them. Session queries and actual sessions use the same VIDEO_RECORD use
case when advertised, physical output identity, and FPS session parameters when
supported. A default physical AE table does not veto a legal parent request; per-size
physical timing, recording profiles or an exact session query establish evidence.
Missing APIs and query failures are handled with static metadata/profile fallback.

High-speed-only sizes are included, and both fixed [120,120] and advertised
variable [30,120] ranges are valid for a single encoder surface. The exact range
is retained for capture. A [30,240] range never fabricates a 120 FPS option.
Other lenses' high-speed tables and recording profiles are never borrowed.

Camera evidence and H.264 encoder rate metadata are distinct. Surface support,
geometry and bitrate bounds are mandatory. If the camera exposes a mode but a
hardware encoder's rate metadata is conservative, a bounded configure/delivery
probe is allowed; it is accepted only after the actual frame-rate check. Advertised
compatible plans are preferred. H.264 stays selected; no silent codec or bitrate
change is made to reach a mode. All high-FPS modes still need device testing.

All discovered encoder-compatible modes are retained in discoveredModes.
Selectable streaming modes are restricted to HD (1280x720), FHD (1920x1080),
and UHD (3840x2160), at advertised 24/30/60/120 FPS. This is the product menu
policy, independent of manufacturer. Other discovered sizes remain diagnostic
metadata; they never enter connected or idle resolution menus.

Stock camera applications can have capabilities not exposed to third-party
Camera2 clients. Device-specific private modes are not fabricated. Reference:
https://developer.android.com/media/camera/camera2/multi-camera

## H.264 bitrate dropdown

The existing dropdown was functional: Mbps is multiplied by 1,000,000 and sent
through the local bridge or Windows control command to MediaFormat.KEY_BIT_RATE.
Changing the value recreates the encoder, so the selected bitrate is applied
to the new encoder configuration. Runtime-rejected encoder/rate-control plans
are avoided; another compatible plan is tried at the same target bitrate. It is not a display-only control.

Encoder selection now validates the target bitrate and surface format. It
prefers supported constant bitrate (CBR), then supported variable bitrate
(VBR); it does not force unsupported CBR or silently use quality-only mode.
An unsupported target is rejected before closing the working pipeline. Phone
encoded kbps now measures approximately one-second windows rather than a
lifetime average. The Windows network kbps metric remains a connection average.
The target bitrate and measured output need not be numerically identical.

## Reference-device checks still required

User-provided Samsung S24 Ultra Pro Video baseline with HDR10+ off (3x, 5x and front never exceed 60 FPS at any resolution):

| Lens | Stock UHD maximum FPS |
| --- | --- |
| 0.6x ultra-wide | 120 |
| 1x main | 120 |
| 3x telephoto | 60 |
| 5x periscope | 60 |
| Front | 60 |

This table exists only in documentation/test fixtures. It is not production
capability data. Compare it with the modes Camera2 actually exposes.

1. Start main/UHD120 when exposed, switch to each telephoto: retain UHD and
   choose its highest supported FPS at or below 120. Switch back: retain the
   still-valid 60 FPS instead of upgrading automatically.
2. In good light, cover the physical 3x sensor while selected and confirm the
   output uses that sensor. Repeat with the other physical lenses.
3. Change resolution and FPS from phone and PC in both experiences. Verify
   the selected lens stays the same, the supported settings are retained, and
   streaming recovers after a rebuild or a rejected session configuration.
4. With a fixed size/FPS, alternate 4 and 24 Mb/s using a moving detailed scene.
   Observe recent encoded kbps on the phone and capture output samples if an
   exact hardware bitrate comparison is needed. Confirm reconnection and
   decoding remain healthy. Automated UI tests establish command wiring, not
   a particular hardware encoder's rate-control behavior.

## Connected-setting stability in 1.1.27

Local settings replies retain nested native maps and lists, rather than passing
JSONObject/JSONArray instances to Flutter StandardMessageCodec. This addresses
the phone-only serialization crash that JSON-based PC commands did not trigger.
Both Android services share the same mode, bitrate, recovery and reply policies.

A new encoder is retained for cleanup before configure/start, so exceptions cannot
leak the newly created MediaCodec. Encoder creation uses the exact validated
format and avoids optional operating-rate/decoder low-latency hints. Replacement
capture waits for the previous CameraDevice close callback and encoder cleanup.

Video connections are admitted only after the new capture produces frames, so a
viewer cannot receive an old header with new-resolution samples. Incomplete
headers during a rebuild trigger PC reconnection; invalid complete headers still
stop as protocol errors. Controls are locked during capture reconfiguration while
polling remains active to show success or rollback. Focus driver errors are
caught on the capture handler and reported without terminating that thread.

## Diagnostics in 1.1.28

On the phone, Copy camera diagnostics exports camera/sensor IDs, focal lengths,
regular sizes and timing, AE/high-speed ranges, exact-sensor recording profiles,
mode/routing evidence, session-query availability/errors, AVC encoder limits and
the last settings adjustment. It contains no network credentials. This evidence
is needed if the public API still exposes fewer modes than Samsung Pro Video.
Settings adjustments persist beneath the lens controls on both phone and PC.

## 1.1.29 discovery and runtime verification

API 35+ session queries include each requested frame rate when AE FPS is an available session parameter. Rates are accepted only when session-specific AE ranges and exact session support agree. Default 30 FPS characteristics are not assumed to describe every recording session. Fixed rate variants rank before variable ranges, with constrained high speed preferred for 120 when fixedness is equal.

The encoded-output check waits 750 ms, then uses a rolling 1200 ms window with at least 1000 ms of observations. Distinct presentation timestamps tolerate valid output reordering; both wall time and presentation span constrain the result. Failure is bounded at 5 seconds after the first frame, with an 8 second no-frame watchdog. If trustworthy sensor duration meets the target but encoded output is slow, encoder plans are retried before rejecting the camera mode. Recent attempts, session configuration, sensor duration and rejection reasons are included in Copy camera diagnostics.
