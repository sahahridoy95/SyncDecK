<p align="center">
  <img src="docs/banner.png" alt="SyncDecK" width="640">
</p>

<h3 align="center">Your PC, phone and TV as one deck. Over your own Wi-Fi.</h3>

<p align="center">
  Free · Open source · No cloud · No account · No ads
</p>

<p align="center">
  <a href="https://github.com/sahahridoy95/SyncDecK/actions/workflows/build.yml"><img src="https://github.com/sahahridoy95/SyncDecK/actions/workflows/build.yml/badge.svg" alt="Build"></a>
  <a href="https://github.com/sahahridoy95/SyncDecK/releases"><img src="https://img.shields.io/github/downloads/sahahridoy95/SyncDecK/total?color=22C55E" alt="Downloads"></a>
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

## What it does

| | |
|---|---|
| **Find and pair** | Devices on the same Wi-Fi find each other by themselves. Pair once with a 6-digit code and they stay trusted. Give any device a nickname and a colour. |
| **Dashboard** | A greeting, online devices, and live rings for battery, memory, storage and heat (CPU and disk on the PC). A weekly chart of data sent and received, average speed, and an app health check. |
| **Files** | Browse another device's shared folders, send files, or send a whole folder as one zip. Share by FTP, WebDAV or DLNA, or make a guest link with a QR code. |
| **Transfer center** | Progress, speed and time left for every transfer. Pause, resume, cancel or remove. A broken download continues from the same byte. |
| **Play** | Open a video, song or photo that sits on another device and play it right away. Watch a screen live and take a screenshot. Play PC games on a phone or TV. |
| **Control** | Trackpad, keyboard, media keys, volume, brightness, lock, sleep, apps and clipboard. Pin texts you send often. A built-in test shows the reply time of your controls. |
| **Game pad** | Six touch layouts (Xbox, PlayStation, Nintendo, Shooter, Racing, Action). Every button can be remapped. |
| **Care** | Cleans only its own temporary files and asks first. Frees its own memory. Keeps a last-good copy of your settings. Goes into safe mode if it keeps crashing. |
| **Look** | Flat, clean design. Dark, light or auto. Five colours. The same on PC, phone and TV. |
| **Automation** | Routines started by a button, a time, a device arriving or low disk space. Daily PC backup with versions. Reminders. |
| **Together** | A live room opened by QR: shared drawing, chat, watch or listen together, video wall, party buttons and music pads. |
| **Library** | Photos, videos, music with lyrics, PDF and text files, live channels. Make a PDF from photos. Set photos aside without deleting. |
| **Easy** | A page of big buttons with a Bangla guide, a map of your Wi-Fi devices, voice commands and lock-screen media buttons. |
| **Power** | Switch the whole app on or off, or set quiet hours. |

Everything travels inside your home network. There is no server, no sign-in and no internet use.

## The five groups

The PC dashboard and the phone and TV apps use the same five groups, so you always know where to look.

| Group | Inside |
|---|---|
| **Devices** | Who is online, pairing, dashboard |
| **Files** | Browse, send, share, transfers |
| **Play** | Watch a screen, games, game pad |
| **Control** | Remote, keyboard, mouse, tests, pinned texts |
| **Settings** | Look, power, speed limit, updates |

## Use it

1. Start SyncDecK on two devices on the same Wi-Fi.
2. Tap a device, choose **Pair**, and type the 6-digit code shown on the other one.
3. Pick what to do: files, remote, screen, game pad.

## Good to know

- Screen sharing sends the picture only, without sound.
- Traffic on your Wi-Fi is not encrypted. Use it only on a network you trust.
- Voice commands need a speech service on the phone.
- Phone to PC control is full. Phone to Android TV needs the TV app's *SyncDecK TV Remote* turned on in the TV's Accessibility settings. A phone cannot press keys on another phone.
- Changing brightness on Android needs *Modify system settings* allowed once (Settings, then Allow brightness control).
- The game pad sends keyboard and mouse input. Games that only accept a real controller need a virtual controller driver, which is not included yet.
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

- UDP discovery on port 45454, HTTP on 45455, UDP input on 45457.
- Pairing: `POST /api/pair/request` shows a code on the target, `POST /api/pair/confirm` saves a shared random token on both sides. Later calls send `X-Peer-Id` and `X-Token`.
- Remote control: `POST /api/ctl`. Live screen: `GET /api/screen` (MJPEG).

## Contributing

Ideas and fixes are welcome. Read [CONTRIBUTING.md](CONTRIBUTING.md) first. For a security problem see [SECURITY.md](SECURITY.md). Every change is listed in [CHANGELOG.md](CHANGELOG.md).

## License

[MIT](LICENSE). Free to use, change and share.

## Credits

Developer: **Hridoy Saha**. Made with **Claude** and **GitHub**.
