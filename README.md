<p align="center">
  <img src="docs/banner.png" alt="SyncDecK" width="640">
</p>

<h3 align="center">Your PC, phone and TV as one deck. Over your own Wi-Fi.</h3>

<p align="center">
  Free · Open source · No cloud · No account · No ads
</p>

---

## What it does

| | |
|---|---|
| **Find and pair** | Devices on the same Wi-Fi find each other by themselves. Pair once with a 6-digit code and they stay trusted. |
| **Play without downloading** | Open a video, song or photo that sits on another device and play it right away. Seek anywhere, no copy is saved. |
| **Send files** | Fast transfers with a speed limit you choose. Browse another device's shared folders. |
| **Watch a screen** | See your PC or phone screen live on another device. Tap on the picture to click there. |
| **Remote control** | Trackpad, keyboard text, arrows and OK, media keys, volume, brightness, lock, sleep, open apps, clipboard. |
| **Game pad** | Six touch layouts (Xbox, PlayStation, Nintendo, Shooter, Racing, Action). Every button can be remapped. Works on any PC game that takes keyboard and mouse. |
| **Quick actions** | Pause or mute every device in one tap. |
| **Look** | Flat, clean design. Dark, light or auto. Five colours. |
| **Power** | Switch the whole app on or off, or set quiet hours. |

Everything travels inside your home network. There is no server, no sign-in and no internet use.

## Get it

Download from the **Releases** page:

| File | For |
|---|---|
| `SyncDecK-phone.apk` | Android phone or tablet (Android 5.1 and newer) |
| `SyncDecK-tv.apk` | Android TV (Android 5.1 and newer) |
| `SyncDecK.exe` | Windows 10 / 11 |

**Windows:** run `SyncDecK.exe`. Allow it on private networks when Windows asks. It sits in the tray; click the icon to open the dashboard.

**Android:** open the APK and allow installs from your file manager or browser. If Play Protect warns about an app it does not know, choose *More details* then *Install anyway*. The app is open source and signed with a fixed key.

## Use it

1. Start SyncDecK on two devices on the same Wi-Fi.
2. Tap a device, choose **Pair**, and type the 6-digit code shown on the other one.
3. Pick what to do: files, remote, screen, game pad.

## Good to know

- Screen sharing sends the picture only, without sound.
- Phone to PC control is full. Phone to Android TV needs the TV app's *SyncDecK TV Remote* turned on in the TV's Accessibility settings. A phone cannot press keys on another phone.
- Changing brightness on Android needs *Modify system settings* allowed once (Settings, then Allow brightness control).
- The game pad sends keyboard and mouse input. Games that only accept a real controller need a virtual controller driver, which is not included yet.
- In-app update check works when the repository's releases are public.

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
| `.github/workflows/` | Automatic builds and releases |

## Protocol (v1)

- UDP discovery on port 45454, HTTP on 45455, UDP input on 45457.
- Pairing: `POST /api/pair/request` shows a code on the target, `POST /api/pair/confirm` saves a shared random token on both sides. Later calls send `X-Peer-Id` and `X-Token`.
- Remote control: `POST /api/ctl`. Live screen: `GET /api/screen` (MJPEG).

## Credits

Developer: **Hridoy Saha**. Made with **Claude** and **GitHub**.
