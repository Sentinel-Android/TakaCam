> Historical development notes: the in-app tests and export actions described here have been removed. See TEST_UI_REMOVAL.md.

# Diagnostics copy/share and UHD quality evidence

The user confirmed main-lens UHD60 working with the preceding runtime-trial build, alongside main HD/FHD120. Ultra-wide120 remains unresolved pending diagnostics. The user reported poor UHD60 detail over both Wi-Fi and USB ADB while the selected H.264 bitrate was 6 Mb/s. A higher-bitrate comparison is still needed; neither a cable fault nor a decoder fault is established.

## Clipboard/export changes

The earlier button transferred the complete pretty-printed report, including up to 2,048 retained events and 512 per-mode results, through Flutter and into a single Android clipboard transaction. Growing reports can exceed Binder's shared transaction buffer. That is a likely failure mechanism, not a confirmed exception from the user's phone. Export errors were also shown in a connection-status field which routine polling could replace.

Both Standard and Advanced modes now use a shared native export path. Report generation happens on a background worker. Small reports copy in full as compact JSON. Larger reports copy a valid JSON summary, explicitly marked as a summary, with active measurements and recent complete events. Selection is bounded to 65,536 UTF-16 code units; JSON and surrogate pairs are never cut. This is a conservative budget, not a guarantee that every device will accept every clipboard write. Native copying reads back the just-written plain text before acknowledging success; a denied, missing or mismatched clipboard write produces an explicit error. Native copy failures remain visible and direct the user to sharing.

Share diagnostics writes the complete report to an app-cache UTF-8 .txt file and opens Android's sharesheet. A FileProvider exposes only the diagnostics cache subdirectory, with temporary read permission. No large report body is put in the sharing Intent or Flutter reply. The chooser acknowledgement says to choose an app; it does not claim a recipient received the file. No external storage permission is added. The diagnostic history itself is not shortened or cleared by copying.

Shared Flutter controls disable both actions while preparing, catch platform and unexpected errors, survive parent status refreshes, and ignore completion after disposal. Existing Wi-Fi credential copying is unchanged.

## Bitrate and image quality

The bitrate control is functional: the UI converts Mb/s to bits/s, native stream reconfiguration passes the selected value into CameraEncoder.Plan, and MediaFormat.KEY_BIT_RATE receives plan.bitrate. Both Android services prefer a supported CBR plan, then VBR. Choosing a decoder on the PC does not change this encoder setting.

No bitrate default, resolution/FPS policy, encoder profile or transport behavior is changed here. A focused comparison is UHD60 at 32 Mb/s and then 50 Mb/s, with the same lens, lighting and scene. Those are test values already present in the selector, not guaranteed requirements or proof that USB 2.0 is the bottleneck. The current source has no transport-strength-based resolution or bitrate adjustment.

Both capture services now record requestedBitrateBps, encodedBitrateBps and encodedBitrateWindowMs. The latter measures emitted encoded bytes over the existing approximately one-second rate window, before transport; it is not PC receive throughput or a quality score. Encoder output-format width/height and its reported bitrate are recorded separately; the reported format bitrate is not presented as measured throughput. These fields are reset on each new pipeline and included in runtime diagnostic measurements. No per-frame journal writes or new frame processing are added.

## Device check

Install the updated APK, reproduce the UHD60 quality issue, then use Share diagnostics to attach the full .txt report. Copy camera diagnostics can be checked by pasting into a text field; a large report will clearly say it is a summary. Actual clipboard and receiving-app behavior still need phone testing.

The application version stays 1.1.29+33 from source. Existing Windows 1.1.29 remains compatible; no Windows native source or MSI changes are needed. Build/test evidence is in VALIDATION.md and validation/diagnostics-export.

## Primary references

- Android Binder transaction limits: https://developer.android.com/reference/android/os/TransactionTooLargeException
- Content URI sharing and temporary access: https://developer.android.com/training/secure-file-sharing/share-file
- Encoder bitrate units: https://developer.android.com/reference/android/media/MediaFormat#KEY_BIT_RATE
