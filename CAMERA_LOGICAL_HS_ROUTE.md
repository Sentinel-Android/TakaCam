> Superseded by CAMERA_LENS_PRIMING.md after the unprimed route failed on the phone.

# Logical camera high-speed lens routing

The full SM-S928B report separates two issues. Main HD/FHD120 is already
verified at approximately119.4 encoded frames/s, and main UHD60 is verified at
approximately59.2 frames/s. Ultra-wide direct HD/FHD120 instead produces about
60 frames/s. Pinned high-speed physical outputs fail with Camera error4.
The report contains no unpinned logical-camera attempt requesting ultra-wide
through the logical zoom control. That is the additional route in this patch.

The route is generic. It requires complete discovered physical sensor metadata,
an unambiguous logical camera anchor, an advertised high-speed size/FPS mode,
and a supported logical zoom control/range. Focal length divided by sensor width
supplies an optical routing hint relative to the logical camera. The hint is
clamped to the discovered range; it is never proof of physical lens selection.
There are no manufacturer, model, physical-ID or lens-ratio constants.

Existing direct/pinned routes remain preferred within an equivalent FPS range.
The existing default-member logical route is unchanged. New optical probes are
distinct variants, so a failed direct route does not remove this untried route.
Both Standard and Advanced apply the routing hint to the capture request.

The new route becomes ready only after the existing live physical-identity and
encoded-frame-rate checks pass. Reported active physical ID is authoritative;
when absent, the existing unique focal-length/aperture verifier requires three
stable samples spanning at least100ms. A new optical probe has at most500ms of
initial lens-settling grace: a wrong lens remains unverified during the grace,
and is rejected afterward. Once the target is verified, a subsequent wrong lens
is rejected immediately. Clients cannot attach before the pipeline is ready,
and attachment discards pre-readiness encoded frames and awaits a keyframe.
Failure uses the existing recovery path and lens > resolution > FPS policy.

UHD120 remains unresolved. None of this report's public high-speed tables lists
3840x2160; regular AE ranges stop at60, and session queries return "HAL has no
CameraDeviceSetup". Global codec FPS limits are not per-resolution support.
This patch adds per-size H.264 codec diagnostics but does not invent a UHD120
camera mode or infer public support from the stock app. It also does not cap
front/tele cameras solely from a stock-app chart: actual route verification is
still required for every high-speed mode.

Validation: offline dependencies succeed, Flutter analysis is clean,66 Flutter
tests and144 Android release unit tests pass (13 new regression cases). APK
integrity results are in validation/logical-hs/apk-verification.json. The new
route has not been exercised on the physical phone and may still be rejected
by its HAL. Test ultra-wide FHD120 and HD120, then share the complete diagnostics
TXT, including any automatic restoration. Newly reported modes include the
routeZoomRatio; camera tables include physical IDs and zoom control metadata.

Source-controlled application version remains1.1.29+33. The current Windows MSI
is retained; its tested NV12 performance fix is preserved in this source.
Bitrate, transport and network adaptation policies are unchanged.
