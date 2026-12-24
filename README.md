# TakaCam 1.1.31+35

This branded preview starts from the original PhoneCam Link 1.1.30+34 Android and Windows source archive. The starting archive has SHA-256 abbfb78dbdd006ab8be07e8736d93476485c86af1d6fd18bccf0aab1336aee5f.

The camera capture, encoder, connection and streaming logic are from 1.1.30. The Windows preview retains the original 1.1.30 virtual-camera binary and device registration. A camera picker can still show the legacy virtual camera name.

Settings opens from the gear in both Standard and Advanced mode. It includes the app website, repository, saved System, Light and Dark appearance, Google Play, Microsoft Store and open-source licences. Select the switch itself to change Advanced mode or Mirror horizontally. Tap or click during the introduction to skip it.

The Windows publisher and file metadata are Aditusan. The preview MSI has no trusted Authenticode signature. The Android update package uses the original development signing key. For Android builds, see [SIGNING.md](SIGNING.md). This repository includes a blank configuration template. Keep all keystores and local credentials private.

The application website is https://takacam.aditusan.dev/ and the repository link is https://github.com/Sentinel-Android/TakaCam. Google Play uses the original Android application ID. Microsoft Store uses name search until MICROSOFT_STORE_PRODUCT_ID is set at build time. No listings or websites are published by the app.

## Reference notes from the 1.1.30 source archive

# PhoneCam Link 1.1.30

The in-app development tools have been removed from Standard and Advanced:
camera compatibility scans, automatic setup prompts, covered-lens capture tests,
and diagnostics copy/share actions. Camera discovery, selected-lens verification,
frame-rate verification, fallback, saved camera preferences and normal connection
controls remain unchanged. Developer regression tests remain in the source.
Branding and application version remain unchanged. See
[TEST_UI_REMOVAL.md](TEST_UI_REMOVAL.md).

Standard camera connections remain available. **Advanced mode** is now a
per-transport switch inside the Wi-Fi and Wi-Fi Direct connection sections,
with device discovery and multiple camera streams. Enable it on both ends.
The app bar no longer contains the mode switch. See [ADVANCED_MODE.md](ADVANCED_MODE.md).

Version 1.1.29 follows 1.1.28 with frame-rate-specific session queries, fixed-rate
mode preference, a rolling startup check and sensor/encoder diagnostics. Stop
Service ends the PC video session; starting the phone again hosts a new session
that requires explicit Connect on the PC. Install the matching APK and MSI.
The lens > resolution > FPS policy, physical lens routing, HD/FHD/UHD menus,
H.264 bitrate dropdown and earlier transport fixes are retained. S24 Ultra UHD60/120
still needs hardware diagnostics; stock-camera capabilities are not overrides.
See [RELEASE_1.1.29.md](RELEASE_1.1.29.md).

The retained 1.1.25 baseline also addresses control-socket disconnect crashes in standard
mode, stale network sockets after a PC-group rejoin, and encoder recovery when a
new viewer connects. The PC host now retains accepted Wi-Fi Direct sessions.
These code fixes still require a long-running test on physical Windows/Android
hardware; they do not establish the cause of every reported group drop.


PhoneCam Link turns an Android phone into a selectable Windows camera. The
Android and Windows interfaces are Flutter, Android camera/service integration
is Kotlin, and the Windows receiver, H.264 decoder, and virtual-camera
source are C++.

The app discovers Camera2 devices and logical/physical lenses at runtime. It
does not contain Samsung-specific camera IDs or zoom values, so the same lens
catalogue works across manufacturers. Android vendors decide which sensors and
high-speed modes they expose to third-party Camera2 applications; a lens hidden
by the vendor cannot be opened by PhoneCam Link.

## Implemented features

- Android foreground camera service that can continue after its UI is closed.
- Camera2 capture with hardware H.264 encoding through `MediaCodec`.
- Manufacturer-independent physical lens discovery using actual camera IDs.
  No automatic/system lens selection entry and no telephoto digital-zoom substitution.
- Lens switching, continuous/locked/off autofocus, and centre focus from either app.
- HD (1280×720), FHD (1920×1080), and UHD (3840×2160) selectors at 24, 30,
  60, and 120 fps.
- Per-lens capability validation. A combination is accepted only when both the
  camera and an H.264 encoder advertise it. Regular and constrained high-speed
  session variants are kept separately when both are advertised.
- Landscape, portrait-right, landscape-flipped, and portrait-left output.
- Optional horizontal mirroring, off by default.
- USB ADB, Wi-Fi, and Wi-Fi Direct transports.
- PC-hosted Wi-Fi Direct with a standard Wi-Fi QR code, plus the existing
  phone-hosted group and manual-credential path for adapter compatibility.
- Automatic LAN and Wi-Fi Direct discovery after the devices join the same
  network.
- Low-latency encoder/decoder settings, bounded frame queues, stale-frame drops,
  and keyframe recovery.
- Windows GPU enumeration with Auto, a named GPU adapter, or CPU selection.
  Hardware decoding uses the selected DXGI adapter through a D3D11 device
  manager, renegotiates NV12 after the H.264 SPS/PPS stream change, and honors
  synchronous or asynchronous Media Foundation sample ownership. GPU readback
  is bounded so a stalled driver cannot hang Disconnect. Auto verifies each
  physical GPU by an actual decoded frame, then uses CPU only if all adapters
  fail; if CPU also fails, the connection stops safely.
- Windows 11 Media Foundation virtual camera named **PhoneCam Link**, selectable
  in Chrome and other camera-aware applications.

All twelve capture combinations appear in both interfaces, but they are not a
promise that every phone or every lens supports every mode. UHD 120 fps is rare,
and some phones expose 60/120 fps only through their vendor camera application.
The Windows virtual camera advertises the landscape and portrait forms of all
supported output sizes and frame rates.

## Data path

ADB, Wi-Fi, and Wi-Fi Direct use newline-delimited JSON on TCP
27183 and H.264 video uses a framed TCP stream on 27184. ADB automatically
forwards both ports to `127.0.0.1`. Wi-Fi discovery uses UDP 27182.

The phone sends Camera2 output directly to a hardware `MediaCodec` input
surface. It does not run CPU filters, colour conversion, sharpening, or focus
processing on video frames. On Windows, Media Foundation decodes H.264 to NV12.
The receiver copies only the visible NV12 rows and ignores decoder stride/coded
height padding, preventing the green edge that can occur with 1080-line output.
Orientation and optional mirroring are applied before frames enter cross-session shared memory. The COM
media source then publishes those frames through `MFCreateVirtualCamera`.
Details are in [`PROTOCOL.md`](PROTOCOL.md).

## Runtime requirements

- Android 7.0 (API 24) or newer.
- Windows 11 x64, build 22000 or newer. Windows 10 does not provide the Media
  Foundation virtual-camera API used by this build.
- A camera/encoder combination that advertises the requested stream profile.

## Connecting

### USB · ADB

1. Enable Developer options and USB debugging on Android.
2. Connect and unlock the phone, then approve the PC's debugging key.
3. Start the Android camera in **USB · ADB** mode.
4. Select **USB · ADB** in Windows and click **Connect**.

The MSI includes the required Android Platform Tools files and creates the port
forwards automatically.

Disconnect is idempotent on both platforms. Android stops Camera2 input and
joins the encoder drain worker before releasing `MediaCodec`; Windows joins the
receiver/decoder worker and shuts down asynchronous MFT/D3D resources before
destroying them. Either device can therefore end a session first.

### Wi-Fi

Connect both devices to the same LAN, start the Android camera in **Wi-Fi**
mode, leave the Windows address as **auto**, and connect. If broadcast discovery
is blocked by the router or firewall, enter an address shown by Android.

### Wi-Fi Direct

The preferred flow is PC-hosted:

1. On Windows, choose **Wi-Fi Direct → Create on this PC**, then click
   **Check and create group**.
2. When the adapter starts the group, Windows displays its QR code.
3. On Android, choose **Wi-Fi Direct → Scan PC QR**, open the scanner, and scan
   the code. Approve Android's local Wi-Fi connection prompt.
4. Start the Android camera, then click **Connect** on Windows.

If the PC cannot host a group, use the phone-hosted compatibility path:

1. On Android, choose **Create group** and wait for its SSID and passphrase.
2. On Windows, choose **Join Android group**, enter those credentials, and
   click **Connect**.

PhoneCam uses true Wi-Fi Direct in both paths. It does not create or use Wi-Fi
hotspot or USB tethering. Windows Mobile Hotspot must be off because Windows
does not allow it to operate alongside a Wi-Fi Direct group owner.

On a PC with one Wi-Fi adapter, the phone-hosted fallback can
replace the normal Wi-Fi connection and temporarily interrupt Internet access.
Ethernet or a second Wi-Fi adapter avoids that limitation.

## Latency and mirroring

A cable marked **3 A** describes charging current, not USB data bandwidth. A
steady 5,000 kb/s is enough transport throughput for a 5 Mb/s FHD stream; the
earlier one-to-two-second delay was primarily consistent with buffering rather
than cable current. This release bounds both encoded and decoded queues and
drops stale frames to prevent delay from accumulating.

At higher frame rates the sensor has less time to expose each frame, so 60 or
120 fps can look darker in the same room. PhoneCam Link requests a supported AE
FPS range and leaves exposure/white balance to Camera2; it does not brighten or
post-process frames. Centre focus changes only the AF region, not the AE region.

Horizontal mirroring is off by default. Chrome can still mirror its own local
self-view while sending the unmirrored camera feed to the call. Use PhoneCam
Link's mirror switch only when the delivered frame itself should be mirrored.

## Uninstalling and packaging

Use **Start > PhoneCam Link > Uninstall PhoneCam Link** for a direct Windows
Installer removal flow, or rerun the MSI and choose removal through Windows
Installer. Windows controls the generic Start-menu right-click **Uninstall**
command and may route it through Installed apps; an application cannot override
that shell behavior.

The preview APK is installable but signed with an Android development
certificate. The MSI and Windows binaries are unsigned, so SmartScreen can show
an Unknown publisher warning. Production distribution should use a private
Android release key and an Authenticode certificate.

The Windows virtual-camera directory is a modified GPL-2.0 component. Its full
corresponding source and license are included in the source archive and MSI. See
[`windows/virtual_camera/NOTICE.md`](windows/virtual_camera/NOTICE.md).

Build instructions are in [`BUILDING.md`](BUILDING.md).
