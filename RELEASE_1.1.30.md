# PhoneCam Link 1.1.30

Restores the fix 14 camera baseline. Later camera discovery, automatic-check and live-learning changes are excluded. Existing branding, camera verification, connections and PC latency improvements are retained. Version 1.1.30+34.

The Windows installer follows the existing Linux cross-built preview workflow: refreshed Flutter UI and runner, with the verified virtual-camera components retained. This is not a native MSVC release/AOT build.

## Preparation for rebranding

Removed the in-app camera compatibility checker (including the automatic launch
prompt), covered-lens/alternate-route recording tests, diagnostics copy/share
buttons and their native export endpoints. Both Standard and Advanced use the
cleaned camera controls. Removed the diagnostic FileProvider and unused capture
helpers. Normal camera discovery, encoder selection, live lens/FPS verification,
fallback and saved camera preferences retain the fix 14 implementation. The
application remains 1.1.30+34 with its existing branding and signing identity.
