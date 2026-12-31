<p align="center">
  <img src="docs/banner.png" alt="SyncDecK" width="640">
</p>

<h3 align="center">Your PC, phone and TV as one deck. Over your own Wi-Fi.</h3>

<p align="center">
  Free · Open source · No cloud · No account · No ads
</p>

<p align="center">
  <a href="https://github.com/sahahridoy95/SyncDecK/actions/workflows/build.yml"><img src="https://github.com/sahahridoy95/SyncDecK/actions/workflows/build.yml/badge.svg" alt="Build"></a>
  <a href="LICENSE"><img src="https://img.shields.io/badge/license-MIT-blue" alt="MIT license"></a>
  <img src="https://img.shields.io/badge/Windows%20%C2%B7%20Android%20%C2%B7%20Android%20TV-555" alt="Platforms">
</p>

---

## Download

<p align="center">
  <a href="https://github.com/sahahridoy95/SyncDecK/releases/latest/download/SyncDecK-Setup.exe"><b>Windows installer</b></a> &nbsp;·&nbsp;
  <a href="https://github.com/sahahridoy95/SyncDecK/releases/latest/download/SyncDecK-phone.apk"><b>Android phone</b></a> &nbsp;·&nbsp;
  <a href="https://github.com/sahahridoy95/SyncDecK/releases/latest/download/SyncDecK-tv.apk"><b>Android TV</b></a>
</p>

<p align="center">
  <sub>Smaller downloads (about half the size) if you know your device: phone
  <a href="https://github.com/sahahridoy95/SyncDecK/releases/latest/download/SyncDecK-phone-arm64.apk">64-bit</a> /
  <a href="https://github.com/sahahridoy95/SyncDecK/releases/latest/download/SyncDecK-phone-arm32.apk">32-bit</a>, TV
  <a href="https://github.com/sahahridoy95/SyncDecK/releases/latest/download/SyncDecK-tv-arm64.apk">64-bit</a> /
  <a href="https://github.com/sahahridoy95/SyncDecK/releases/latest/download/SyncDecK-tv-arm32.apk">32-bit</a>.
  Not sure? Use the main buttons above. In-app updates pick the small file by themselves.</sub>
</p>

These links always give the newest version. After the first install the apps update themselves.

**Windows:** run `SyncDecK-Setup.exe` and follow the steps. It sits in the tray; click the icon to open the dashboard. Allow it on private networks when Windows asks. The installer is not code-signed, so SmartScreen may ask: choose *More info*, then *Run anyway*.

**Android 5.1 or newer** is needed, on phones and TVs.

**Android:** open the APK. If Play Protect warns about an app it does not know, choose *More details* then *Install anyway*. The app is open source.

## Screenshots

| Windows | Android phone | Android TV |
|---|---|---|
| <img src="docs/screens/pc-home.png" alt="SyncDecK on Windows" width="420"> | <img src="docs/screens/phone-home.png" alt="SyncDecK on a phone" width="180"> | <img src="docs/screens/tv-home.png" alt="SyncDecK on Android TV" width="320"> |

## What it does

| | |
|---|---|
| **Find and pair** | Devices on the same Wi-Fi find each other. Pair once with a 6-digit code. |
| **Files** | Browse another device's shared folders, send files or a whole folder, play media straight from there, or make a guest link with a QR code. |
| **Transfers** | Progress and speed, pause, resume and cancel. A broken download continues where it stopped. |
| **Control** | Trackpad, keyboard, media keys, volume, brightness, power, sleep timer, apps and clipboard. |
| **Screen** | See another device live and control it: tap, drag, scroll, type, Back and Home. Show your own screen on a PC, phone or TV, and take screenshots. A TV only watches. |
| **Safety** | Access level per device, security log, one-tap lock. |
| **Updates** | Every app updates itself from inside the app. |

Everything travels inside your home network. There is no server and no sign-in. The internet is used only to look for and download updates.

The PC, phone and TV apps use the same four tabs: **Devices, Files, Control, Settings**.

## Use it

1. Start SyncDecK on two devices on the same Wi-Fi.
2. Tap a device, choose **Pair**, and type the 6-digit code shown on the other one.
3. Pick what to do: files, remote, screen.

## Good to know

- You hear the watched device too. A phone or TV needs Android 10 or newer for that, and asks to "record audio" (the microphone is not used). Some apps block their own sound from being shared.
- Traffic on your Wi-Fi is not encrypted. Use it only on a network you trust.
- To control a phone or TV, turn on *SyncDecK Remote* in its Accessibility settings. On Android 13 and newer you may first need *Allow restricted settings* on the app's info page. A phone also has to tap *Share screen* each time before it can be seen.
- Android 7 and newer replay taps and drags. Android 5.1 and 6 can tap, hold and scroll, but not drag freely.
- Screen sharing mirrors the screen. It does not add a second monitor to your PC.
- Changing brightness on Android needs *Modify system settings* allowed once (Settings, then Allow brightness control).
- Updates install from inside the apps. On Android you tap *Update now* once and confirm Android's install screen.

## Build it yourself

GitHub Actions builds everything on every push. To build locally:

```
cd pc-windows   && go build -ldflags "-H=windowsgui" -o SyncDecK.exe .
cd android-app  && gradle assembleMobileRelease assembleTvRelease
```

## Project layout

| Folder | What it is |
|---|---|
| `pc-windows/` | Windows app in Go: tray, dashboard, discovery, pairing, file API, remote control, screen capture |
| `android-app/` | Android app in Kotlin (phone and TV flavours from one code base) |
| `brand/` | Logo |
| `docs/` | The project web page |
| `.github/workflows/` | Automatic builds and releases |

## Protocol (v1)

- UDP discovery on port 45454, HTTP on 45455, UDP trackpad input on 45457.
- Pairing: `POST /api/pair/request` shows a code on the target, `POST /api/pair/confirm` saves a shared random token on both sides. Later calls send `X-Peer-Id` and `X-Token`.
- Remote control: `POST /api/ctl`. Live screen: `GET /api/screen` (MJPEG).

## Contributing

Ideas and fixes are welcome. Read [CONTRIBUTING.md](CONTRIBUTING.md) first. For a security problem see [SECURITY.md](SECURITY.md). Every change is listed in [CHANGELOG.md](CHANGELOG.md).

## License

[MIT](LICENSE). Free to use, change and share.

## Credits

Developer: **Hridoy Saha**. Made with **Claude** and **GitHub**.
