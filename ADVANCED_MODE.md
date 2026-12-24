# Advanced mode — 1.1.25

Advanced mode has a switch inside each Wi-Fi and Wi-Fi Direct connection
section. The two choices are independent within the running app. ADB always
uses the standard backend. Standard mode is the initial default; Android
remembers the selected transport and currently active mode on later launches.
No camera is started automatically after process death. There is no separate
Advanced features section in this release.

Enable Advanced mode on both phone and PC on the same transport. Switching
backends stops streams and closes/leaves an app-managed Direct group. It does
not disconnect a normal LAN association. Internal experimental package/channel
names remain for compatibility; user-visible controls say Advanced mode.

## Wi-Fi Direct

Create a group on the PC and scan its QR on Android, or use the phone-hosted
group with manual credentials on Windows. All enabled group members are listed
as phones or PCs, including phones whose cameras are stopped. The group owner
only creates the network; stream controls are independent of ownership.
Disconnect stream leaves the group intact. Leave group (client) and Close group
(owner) are separate controls. Native nearby Wi-Fi Direct peer discovery has
not been added; this list is compatible applications already in the group.

## LAN Wi-Fi

Use the same ordinary Wi-Fi/LAN network and enable Advanced mode on both ends.
The device list and stream controls work without creating a Direct group.
Discovery is scoped to attached Wi-Fi interfaces on Android and physical LAN
adapters/subnets on Windows. LAN and Direct roster contexts are distinct; entries
from an old transport are cleared, and delayed results cannot replace a new list.
Client isolation, multicast/broadcast restrictions and firewalls can prevent
communication. This is network-scoped discovery, not authenticated identity.
Normal Wi-Fi retains its existing automatic/manual address connection flow.

## Multiple streams and settings

A PC can connect several phones, and several PCs can view one phone. Each phone
encodes once with a bounded queue per viewer. Only the selected phone feeds the
existing single Windows virtual camera and camera-settings panel. Selecting a
phone changes the output/settings target; it does not create extra Windows
virtual-camera devices. Camera/lens/profile changes affect every viewer of that
phone. Phone controls manage outgoing viewers; PCs initiate incoming streams.

Refresh probes for devices without clearing good entries or using a continuous
scanning animation. Entries tolerate missed packets for 30 seconds. Per-device
connection progress blocks duplicate operations; errors remain visible.

## Disconnect and recovery changes

Both Android camera services now use the tested control-socket registry. EOF,
reset and locally closing sockets are ordinary disconnects rather than uncaught
worker exceptions. Closing the PC group must not terminate the Android process.
The normal sender no longer holds its connection lock across blocking writes;
an old sender failure cannot close a replacement connection.

Both QR controllers retain their app-owned request across activity recreation,
request a local-only network, and ignore obsolete callbacks/networks. After a
successful PC-group rejoin, a running camera service closes stale sockets and
reopens its transport on the new process-bound network, while preserving capture.
New viewers receive codec configuration and a keyframe request. An inactive or
stalled encoder is reopened separately from network/group/service lifetime,
with at most two automatic recovery attempts per camera start and a visible
error if recovery fails. This is bounded recovery, not a guarantee that every
OEM camera/driver can recover.

The Windows helper accepts incoming Wi-Fi Direct requests and retains accepted
session objects until peers leave or the host closes. It uses typed CLR event
delegates rather than PowerShell WinRT event subscriptions. No fixed session
expiry was added. These lifecycle fixes are relevant to the reported group loss,
but the exact device crash/group-drop cause is unconfirmed without device logs.

## Physical acceptance checks

1. Test standard and Advanced mode separately, with PC-hosted QR and phone-hosted
   groups. Run longer than the previously observed failure interval.
2. Close the PC group while streaming: the phone stays open in Direct mode,
   shows group loss and remains usable. Its camera service may continue running.
3. Recreate/rejoin the PC group while camera is still running, reconnect the
   stream and verify decoded frames resume without Stop/Start on the phone.
4. Disconnect/reconnect only a stream; group membership remains intact.
5. Recreate the Android activity; the selected transport/profile and live native
   group/service remain represented. Killing the process does not auto-start a camera.
6. Enable LAN Advanced mode independently and verify idle phones and PCs appear.
7. With additional devices, view one phone on two PCs; connect a PC to two phones,
   select each settings target, and disconnect one viewer without stopping others.

No hotspot, tethering, UsbDk or extra pairing protocol is introduced.
