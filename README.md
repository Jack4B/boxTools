# Leelbox Pilot

[Polski](README.pl.md)

An Android phone app that manages a Leelbox L1 box (Google TV 12, 32-bit system) over ADB on your home network. It also works with other Android TV boxes. No ads, payments, accounts or telemetry.

| Dashboard | Remote | Keyboard | Debloat |
|---|---|---|---|
| ![Dashboard](docs/screenshots/pulpit.png) | ![Remote](docs/screenshots/pilot.png) | ![Keyboard](docs/screenshots/klawiatura.png) | ![Debloat](docs/screenshots/debloat.png) |

The app is in Polish and English. The screenshots show the Polish version.

## Features

- **Remote**: D-pad with real long press, touchpad, live typing, paste, custom shortcuts, screen preview, screenshots and recordings of up to 3 minutes.
- **Install**: APK, XAPK, APKS and APKM from the phone, from the TV or through Share. **ABI Guard** checks a package before sending it and blocks one that cannot run, such as a 64-bit-only build.
- **Apps and files**: disable, permissions, save APK, two-way file copy, text editor.
- **Debloat**: a snapshot first, then a preview of the exact commands, then a change you can undo with one tap.
- **Developer options** and settings screens that the box menu does not show.
- **Tools**: QA console (logcat, crashes, report), macros, backup, memory and processes, network, codecs, launcher, private DNS, screensaver, terminal.
- Widgets, a Quick Settings tile, themes including AMOLED.

## Install with Obtainium

1. Install [Obtainium](https://github.com/ImranR98/Obtainium).
2. Add an app with the URL `https://github.com/Jack4B/boxTools`.
3. Install it. Obtainium finds later versions by itself.

You need a phone with Android 12 or newer. Each release includes a `SHA256SUMS` file.

## Connect to a Leelbox L1

1. Put the phone and the box on the same network. A fixed IP address set in the router works best.
2. Turn on debugging on the TV: Settings → System → About, click "Android TV OS build" 7 times, then turn on "USB debugging" in "Developer options".
3. Enter the IP address of the box in the app. The port is usually 5555.
4. On the TV, tick "Always allow from this computer" and choose "Allow". Pressing down may highlight "Cancel", so press left as well.

After that the app connects by itself. If the box menu has no developer options, go straight to step 3, because many boxes ship with debugging already on. Once connected, you can turn developer options on from the phone: Tools → System.

**Note:** turning off the main switch on the TV's developer options screen also turns off ADB and disconnects the phone.

## TV helper

Android 12 cannot type characters outside its key map or use the clipboard through plain ADB. You can turn on a small helper that the app sends to the TV for the duration of the connection. It is off by default, it is not an installed app, and one button in Settings removes it.

## Safe debloat and recovery

- Nothing can be disabled without a base snapshot. The app never touches the home screen, keyboard, WebView, settings or system services.
- Packages are disabled by default, not removed. "Restore snapshot" returns to the saved state.
- Save a **rescue script** before you change anything. Run on a computer with `adb`, it enables the packages again even if the phone cannot connect: `sh restore_leelbox.sh 192.168.1.50`.
- If the TV does not start, a factory reset from the recovery menu brings the disabled packages back.

## Privacy

The app connects only to addresses on the local network and rejects public ones. Details: [PRIVACY.md](PRIVACY.md).

## Build

```sh
./gradlew test testDebugUnitTest lint :app:checkPrivacy assembleDebug
```

You need JDK 21 and the Android SDK. Design documents are in Polish: [concept](docs/00-konspekt.md), [decisions](docs/adr), [mockups](docs/ux), [releases](docs/wydania.md).

This project is not affiliated with Leelbox or Google.
