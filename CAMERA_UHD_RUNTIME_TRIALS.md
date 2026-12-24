# UHD recording runtime trials

The application version remains 1.1.29+33 from source. This update retains the optical identity, callback ownership and automatic recovery fixes. The user has confirmed that main-lens HD120 and FHD120 now work. Ultra-wide120 remains unresolved pending diagnostics from an actual failed attempt.

## Why UHD was limited to 30

Discovery previously accepted a regular mode only when per-size minimum frame timing, a recording profile or a supported session query established it. The supplied device characteristics advertise normal AE ranges through 60 FPS, but conservative per-size timing leaves UHD at 30 and the available query cannot establish UHD60. That is not enough evidence to guarantee UHD60, and it is also insufficient reason to prevent a measured trial.

## Change

For an already established normal recording size, discovery may now add higher advertised AE ranges at supported UI frame rates as runtime candidates. Trials retain the exact advertised minimum and maximum range. They are labelled `runtimeProbe` in diagnostics. They are not treated as successful hardware verification merely because the menu exposes them.

The existing capture pipeline must still verify actual encoded frame cadence and the selected lens before reporting ready. Trials run only when selected, with the same bounded startup/recovery handling as other capture attempts. A failed recipe is excluded for that lens and route; it does not erase another working route or another lens's modes. Lens > resolution > FPS remains the fallback order: failed UHD60 falls back to UHD30 before considering FHD60. Bitrate and transport behavior are unchanged.

A uniquely identified default physical lens may also try the logical normal-recording route when the pinned physical route fails. Unlike the existing high-speed optical inference, this normal route requires the reported active physical ID to match. No telephoto route is created from an assumed zoom ratio.

The supplied S24 characteristics advertise normal ranges only through 60 FPS and high-speed sizes only at HD/FHD. This change therefore offers UHD60 trials, not invented UHD120 support. Stock Pro Video's capability chart does not establish third-party Camera2 session availability. All decisions use discovered metadata; no Samsung model, camera ID or lens-specific cap is added.

## Device checks still needed

1. Main: select UHD60 and verify that 60 remains selected with live video. Export diagnostics if it falls back.
2. Ultra-wide: try FHD120 and HD120, then export diagnostics immediately after the failed attempts. Its failure may differ from the now-working main route; no ultra-wide fix is claimed without that evidence.

The existing Windows 1.1.29 companion is unchanged. See VALIDATION.md and validation/uhd-probe for test and packaging evidence.
