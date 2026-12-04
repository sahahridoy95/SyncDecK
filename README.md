# SyncDecK

Free, open-source, zero-cloud ecosystem for Windows PC, Android phone and Android TV.
Devices find each other on the same Wi-Fi (UDP broadcast, port 45454) and pair with a 6-digit code.
No internet, no Bluetooth, no paid services.

| Folder | What it is |
|---|---|
| `pc-windows/` | Windows app (Go): system tray + local dashboard, UDP discovery, pairing, HTTP API (port 45455) |
| `android-app/` | Android app (Kotlin, API 22+): one APK for phone and TV, ForegroundService, same discovery + pairing |
| `brand/logo.svg` | Logo |
| `.github/workflows/build.yml` | Builds `.apk` and `.exe` automatically; a tag like `v0.1.0` publishes a GitHub Release |

## Status
Milestone 0+1: discovery, 6-digit pairing, saved trusted devices, background service/tray, unified dark UI skeleton.
Next: files + streaming + speed cap (M2), launcher/remote/clipboard (M3), gamepad + in-app updater (M4).

## Pairing protocol (v1)
1. UDP broadcast `{"t":"probe|hello","v":1,"id","name","type":"pc|phone|tv","port":45455}` on port 45454 every 2 s.
2. `POST /api/pair/request` -> target shows a 6-digit code (valid 120 s, 5 attempts).
3. `POST /api/pair/confirm {code}` -> both sides save the same random token.
4. Later: `GET /api/ping` with `X-Peer-Id` + `X-Token` reconnects automatically.
