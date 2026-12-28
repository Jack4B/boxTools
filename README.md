# Leelbox Pilot

[Polski](README.pl.md)

A universal remote for Android TV and Google TV boxes. The phone app controls the box over Wi-Fi or Bluetooth, like an ordinary remote, and manages it over ADB on your home network. No ads, payments, accounts or telemetry.

**[Download the latest APK](https://github.com/Jack4B/boxTools/releases/latest)** · [Install](#install) · [Pair the remote](#pair-the-remote) · [Turn on ADB on the box](#turn-on-adb-on-the-box) · [Troubleshooting](#troubleshooting)

**Po polsku:** [instalacja](README.pl.md#instalacja) · [włączenie ADB na boxie](README.pl.md#włączenie-adb-na-boxie)

| Dashboard | Remote | Keyboard | Debloat |
|---|---|---|---|
| ![Dashboard](docs/screenshots/pulpit.png) | ![Remote](docs/screenshots/pilot.png) | ![Keyboard](docs/screenshots/klawiatura.png) | ![Debloat](docs/screenshots/debloat.png) |

The app is in Polish and English. The screenshots show the Polish version.

## Features

- **Remote** over Wi-Fi, Bluetooth or ADB: large D-pad with real long press, touchpad, live typing, paste, custom shortcuts, screen preview, screenshots and recordings of up to 3 minutes.
- **Install**: APK, XAPK, APKS and APKM from the phone, from the TV or through Share. **ABI Guard** checks a package before sending it and blocks one that cannot run, such as a 64-bit-only build.
- **Apps and files**: disable, permissions, save APK, two-way file copy, text editor.
- **Debloat**: a snapshot first, then a preview of the exact commands, then a change you can undo with one tap.
- **Developer options** and settings screens that the box menu does not show.
- **Tools**: QA console (logcat, crashes, report), macros, backup, memory and processes, network, codecs, launcher, private DNS, screensaver, terminal.
- **Extras you can turn on in Settings**: background updates, Shizuku (updates without asking, phone terminal, battery saving off) and a Leelbox L1 module.
- Widgets, a Quick Settings tile, themes including AMOLED.

## Install

You need a phone with Android 12 or newer. You do not install anything on the TV.

1. On the phone, open the [latest release](https://github.com/Jack4B/boxTools/releases/latest) and download `leelbox-pilot-….apk`.
2. Open the downloaded file. If Android asks, allow your browser to install apps.
3. Start the app and allow local network access and notifications.

**Updates:** in the app, turn on Settings → Update in the background. Or add `https://github.com/Jack4B/boxTools` to [Obtainium](https://github.com/ImranR98/Obtainium). One of the two is enough.

## Pair the remote

The remote needs no debugging. In the app, open Remote and tap the connection icon at the top.

- **Wi-Fi (recommended):** choose the TV or enter its IP address, then type the 6 characters shown on the TV. This works on Google TV and on Android TV with the current Android TV Remote Service, the same one the Google TV app uses.
- **Bluetooth:** choose the TV and accept pairing on both devices. It works without Wi-Fi. It types basic characters only.

If neither is connected, the app sends keys over ADB. Apps, files, debloat and the other tools always need ADB.

The TV's remote service ignores some keys, such as Settings, Input, HDMI and Info. The app sends those over ADB when it is connected and greys them out when it is not.

## Turn on ADB on the box

The app cannot turn on ADB by itself. You do it once on the TV with its own remote. Menu names differ between manufacturers.

1. **Unlock developer options.** Settings → System → About. Highlight the build number (such as "Android TV OS build") and press OK 7 times.
2. **Turn on debugging.** Go back to Settings → System → Developer options and turn on "USB debugging". If there is also "Network debugging" or "ADB over network", turn that on too.
3. **Find the IP address of the box** in Settings → Network & Internet. Ideally, give it a fixed address in the router.

Then on the phone, on the same network:

4. Enter the IP address in the app. The port is usually 5555. You can also scan the network.
5. On the TV, tick "Always allow from this computer" and choose "Allow". Pressing down may highlight "Cancel", so press left as well.

After that the app connects by itself.

### The box only has "Wireless debugging"

Turn it on, open it and choose "Pair device with pairing code". In the app, choose "Pair with code" and copy the address, port and code. The connection port differs from the pairing port and may change after the box restarts.

### The menu has no developer options

The Leelbox L1 is one such box. Go straight to step 4, because some boxes ship with ADB already on. Once connected, turn developer options on from the phone: Tools → System.

### ADB works only over a USB cable

On a computer with [Android Platform Tools](https://developer.android.com/tools/releases/platform-tools), connect the box with a USB cable and run:

```sh
adb devices
adb tcpip 5555
```

After the first command, approve the question on the TV. Then unplug the cable and connect from the phone. You usually have to repeat this after the box restarts. Not every box has a USB port that supports this.

### Troubleshooting

- **The TV does not respond:** check that both devices are on the same network. A guest network or "client isolation" in the router blocks the connection.
- **No question on the TV:** turn debugging off and on, then connect again.
- **The connection stopped after a change on the TV:** the main switch on the developer options screen also turns off ADB. Turn it and debugging back on.
- **The phone drops the connection in the background:** app Settings → No battery saving.

ADB gives full control over the box. Approve only your own phone, and never forward port 5555 to the internet.

## TV helper

Android 12 cannot type characters outside its key map or use the clipboard through plain ADB. You can turn on a small helper that the app sends to the TV for the duration of the connection. It is off by default, it is not an installed app, and one button in Settings removes it.

## Safe debloat and recovery

- Nothing can be disabled without a base snapshot. The app never touches the home screen, keyboard, WebView, settings or system services.
- Packages are disabled by default, not removed. "Restore snapshot" returns to the saved state.
- Save a **rescue script** before you change anything. Run on a computer with `adb`, it enables the packages again even if the phone cannot connect: `sh restore_leelbox.sh 192.168.1.50`.
- If the TV does not start, a factory reset from the recovery menu brings the disabled packages back.

## Privacy

The app connects to boxes only on the local network and rejects public addresses. Only the app update from GitHub uses the internet, and it is off by default. Details: [PRIVACY.md](PRIVACY.md).

## Build

```sh
./gradlew test testDebugUnitTest lint :app:checkPrivacy assembleDebug
```

You need JDK 21 and the Android SDK. Design documents are in Polish: [concept](docs/00-konspekt.md), [decisions](docs/adr), [mockups](docs/ux), [releases](docs/wydania.md).

## Tested systems

Tests run on emulators with Android TV 9 and Google TV 12, 14 and 16. The Wi-Fi remote is tested against Google's own remote service on Google TV 12, 14 and 16. Bluetooth is tested only down to the Linux input layer of the TV, not between two physical devices. Menus and manufacturer add-ons on real boxes may differ. If something does not work, [report it](https://github.com/Jack4B/boxTools/issues) with the model and Android version.

This project is not affiliated with Leelbox or Google.
