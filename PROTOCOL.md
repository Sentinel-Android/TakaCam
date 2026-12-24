# PhoneCam Link protocol v2

All multi-byte integers are unsigned and big-endian unless noted otherwise.
ADB, Wi-Fi, and both Wi-Fi Direct group-owner roles use the network transport.

## Network transport

The Android service listens on TCP 27183 for control and TCP 27184 for video.
ADB maps those ports to `127.0.0.1` on Windows. Wi-Fi and Wi-Fi Direct also
listen for `PCL_DISCOVER_V2` UDP datagrams on port 27182 and reply with `PCL2 `
followed by the current state JSON.

### Video stream

A connection starts with eight 32-bit integers:

| Field | Value |
|---|---:|
| Magic | `0x50434C31` (`PCL1`) |
| Version | `2` |
| Encoded width | 1280, 1920, or 3840 |
| Encoded height | 720, 1080, or 2160 |
| FPS | 24, 30, 60, or 120 |
| Orientation | clockwise degrees: 0, 90, 180, or 270 |
| Mirror | 0 or 1 |
| H.264 bitrate | bits per second |

Each H.264 access unit then contains:

| Field | Type |
|---|---|
| Payload length | unsigned 32-bit |
| Presentation time | unsigned 64-bit, microseconds |
| MediaCodec flags | unsigned 32-bit |
| Payload | H.264 bytes |

The Android service sends codec configuration after the stream header and
requests a keyframe whenever a client attaches or its queue must recover.

### Control stream

Messages are UTF-8 JSON objects separated by newlines. The server first emits
`{"event":"hello","protocol":2}`. Every command receives one JSON response.

- `ping`
- `getState`
- `listCameras` — returns manufacturer-independent lens choices and each
  choice's `profiles`/`profilesCsv` capability list
- `setCamera` with `cameraId`
- `setFocusMode` with `mode` (`continuous` or `locked`)
- `tapFocus` with normalized `x` and `y`
- `requestKeyFrame`
- `setStreamConfig` with `width`, `height`, `fps`, bitrate in bits per second,
  `orientation` (`landscape`, `portraitRight`, `landscapeFlipped`, or
  `portraitLeft`), and Boolean `mirror`

## Shared-memory virtual-camera interface

Decoded NV12 frames use the `Global\\PhoneCamLink_SharedMem` mapping and
`Global\\PhoneCamLink_Mutex`. Header version 2 carries output width, height,
stride, frame size, fps, and a monotonically increasing frame index. The media
source scales to the exact media type requested by the consuming application.

## Video protocol v3 (1.1.29)

The eight uint32 header fields retain the v2 layout. Version is 3, followed by a uint32 UTF-8 service identity byte length (1–128) and that many identity bytes. Integer byte order is unchanged. The identity must match the serviceId in the original live control session's hello/state. A new phone service instance gets a new UUID. EOF, stopped service, or identity mismatch ends the PC session; a later host requires explicit Connect. PC readers retain legacy v1/v2 compatibility only while their original control session is live. Shared-memory virtual camera format remains v2.
