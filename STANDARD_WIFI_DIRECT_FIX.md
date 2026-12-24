# Standard Wi-Fi Direct group controls — 1.1.25

Application version: 1.1.25+29, explicitly requested by the user.

## Changes

- Normal Wi-Fi Direct on Android offers Close group for phone-hosted groups,
  and Leave group when joined through the PC QR.
- Create group / Scan PC QR on Android and Create on this PC / Join Android
  group on Windows both stop the current stream and close or leave the current
  group before switching. A failure keeps the previous selection and reports
  the error.
- Status polls preserve an explicit selection, discard in-flight snapshots from
  before a switch, and ignore old-role credentials and group activity.
- Phone group cleanup waits for camera service shutdown and invalidates delayed
  creation/refresh callbacks.
- PC group cleanup closes the host helper, or releases the exact WLAN profile
  and adapter that PhoneCam joined. It leaves another current Wi-Fi network alone
  and waits for the joined group to disconnect. Joined state is retained even if
  camera discovery fails, so a later mode switch can still release that network.

## Automated validation

Flutter analysis: no issues. All 18 widget tests pass, including Android and
Windows switching in both directions, active-stream cleanup, stale polling,
failed cleanup and editable join credentials. Android Kotlin/Java compilation
and all 13 JVM tests passed for the Android lifecycle changes. The modified
Windows C++ passed MinGW syntax checking; final build and package integrity
results are recorded in VALIDATION.md.

## Physical verification

On the phone, create a standard group and use Close group. Recreate it and
select Scan PC QR; the old group must close and the selection must stay put.
After a PC QR join, select Create group and check the reverse transition.

On Windows, create a PC group then select Join Android group; the host must stop
and entered credentials must stay editable across polls. Join a phone group,
then select Create on this PC; the old network must disconnect before hosting.
Repeat while streaming, and verify the next stream starts normally.

Actual Android Wi-Fi P2P / Windows WLAN behavior needs a phone and PC check.
