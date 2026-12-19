# Glow privacy policy

Effective 24 October 2026.

Glow (package `pl.gogoad.glow`) is a free, open-source Bluetooth remote for compatible
heating devices, published by its developer at [github.com/andrzejdus/glow](https://github.com/andrzejdus/glow).
This policy covers the Android app.

## In short

Glow collects no personal data and shares nothing with anyone. It has no account, server,
advertising, analytics or crash reporting. It talks to your device over Bluetooth and keeps the
little it needs on your phone.

## What stays on your phone

Glow saves this in its own private app storage on the phone:

- **The device you last connected to**: its Bluetooth address, its name and its model, so Glow
  can reconnect to it when you open the app.
- **The "Auto-connect on open", "Temperature unit", "First day of week", "Record in the
  background" and "Debugging from a computer" settings**, and for "Record in the background" the device it records: its
  Bluetooth address, name and model, and whether it was last in range, so the recorder can carry
  on if Android restarts it.
- **Hours-of-operation history**: readings of the device's own lifetime operating counter, with
  the time of each reading (at most two an hour), kept for up to 400 days. Glow uses them to
  show the usage per month.
- **Session log**: for each time the heater was on while Glow was connected (or recording in the
  background, see below), when it started and
  ended, the target and the device's temperature every few seconds (from ten seconds before the
  heater came on until it has cooled down, for at most two minutes after), when it was ready, the heat
  level used, air on and off (VOLCANO), the battery level at the start and the end, the battery
  readings during it (its level, and on a CRAFTY its voltage, current and temperature; every 2
  seconds while heating on a CRAFTY, every 5 on the others, every 30 while cooling down), the battery capacity a CRAFTY reports at the
  start and the end, and the Glow version that recorded it. Kept until you remove it: Settings ›
  Session history shows how much it takes, and "Clean up…" removes the sessions older than a time
  you choose; clearing Glow's storage removes all of it. Glow uses it for the Stats screen.
- **Background log**, only while "Record in the background" is on: what the device reported over
  Bluetooth (temperatures, heater and battery state, battery voltage, current, temperature and
  capacity, its settings registers, its operating counter), from 15 seconds before the heater came on until two minutes after it went off, while
  Glow was closed, and the rest of a cool-down that was still running when you left Glow. The next
  time Glow is opened it turns the log into sessions and hours of operation, then deletes it.
  Switching the setting off deletes it too. When you leave Glow while the device cools down, Glow
  also keeps when the heater went off, for the recorder, until you open Glow again.
- **Background journal**, only while "Record in the background" is on: when Android reported the
  device in range or gone, when the recorder started, connected, recorded and stopped, when Glow
  came on screen or left it, and when and how Android ended Glow (as Android itself reports it).
  It holds no readings from the device. Glow keeps the newest 96 kB of it (some weeks), shows it
  on the Diagnostics screen so you can see why a session was not recorded, and copies it with
  the rest only when you tap "Copy log". Switching the setting off deletes it.
- **Reheats**: for the last 12 times the device lost Ready while heating (after a draw) and got it
  back, how long that took, and how many degrees below the target it was from the lowest point
  until Ready, about once a second. Glow uses them, and the session log, to show how long until
  the device is ready.

The device's own settings (temperatures, brightness and the rest) are read from and written to
the device itself; Glow does not keep a copy. The diagnostics change log exists only while the
diagnostics screen is open, and is copied to the clipboard only when you tap "Copy log".

"Record in the background" is off unless you turn it on in Settings. Turning it on asks Android to
associate Glow with that one device (Android's own "Allow Glow to manage …?" dialog). From then on,
Glow waits for that device in the background, even while Glow is closed and after the phone
restarts, connects to it when it is switched on nearby and records as described above, with a
notification showing for as long as it waits or records. Turning the setting off removes the
association and ends the waiting.

"Debugging from a computer" is off unless you turn it on in Settings. While it is on, a computer
that you have allowed to debug your phone (Android's USB or wireless debugging, in Developer
options) can look inside Glow, including the storage listed above, and read its log. Glow sends
nothing anywhere itself.

None of this leaves the phone through Glow. If you have turned on Android's own backup for your
phone, Android may include Glow's storage in that backup, which is kept in your Google account
under Google's terms; the developer has no access to it.

To delete it, clear Glow's storage in Android's app settings, or uninstall the app.

## No network

Glow makes no network requests. Its interface is built into the app, including its fonts, and
its Content-Security-Policy blocks every request to the internet. Android only grants the
Internet permission because the system WebView that draws the interface needs it to start.

The "Can't connect?" link on the Connect screen opens the device maker's troubleshooting page in
your web browser. That only happens when you tap it, and that website's own privacy policy then
applies.

## Permissions

| Permission | Why |
|---|---|
| Nearby devices (Bluetooth scan and connect), Android 12 and newer | To find your device and talk to it. Glow declares that it never uses Bluetooth scans to work out your location. Other Bluetooth devices seen during a scan are ignored and not kept. |
| Location (approximate and precise), Android 11 and older only | Those Android versions allow Bluetooth scans only with location access. Glow never reads your location, asks for it only while the app is open, and never in the background. |
| Companion device: device presence, running and starting in the background (Android 12 and newer) | Only after you turn on "Record in the background" and allow Android's dialog: Android then lets Glow run its recorder while Glow is closed, and on some phones tells Glow when that one device comes into range. |
| Foreground service (connected device) | The background recorder runs as a foreground service, with a notification, for as long as "Record in the background" is on and Glow is not on screen: it waits for the device and records while it is connected. |
| Run at startup | Only while "Record in the background" is on: the background recorder starts again after the phone restarts or Glow is updated. |
| Keep awake (wake lock) | Only while the background recorder records a session, from heater on until the cool-down ends (or the rest of a cool-down, when you left Glow during it), for at most 30 minutes at a time: the phone's processor stays awake so readings keep coming with the screen off. The screen is not kept on. |
| Notifications, Android 13 and newer | To show that notification. Glow asks when you turn on "Record in the background", and shows no other notifications. |
| Vibration | A short tap of feedback when you press a control. |
| Internet | Needed by the system WebView to start; Glow itself sends nothing (see above). |

## Children

Glow is meant for adults and is not directed at children.

## Changes

If this policy changes, the new version is published at this address with a new effective date.
The history of every change is in the repository.

## Contact

Questions or requests: open an issue at
[github.com/andrzejdus/glow/issues](https://github.com/andrzejdus/glow/issues).

Glow is not made, endorsed or supported by STORZ & BICKEL.
