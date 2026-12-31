# Changelog

Newest first. Every push to `main` becomes a numbered build; the build number is shown in Settings.

## Screen control
- Control another device's screen from a phone or PC, and show your own screen on another device. A TV only watches.
- Update button with progress bars, clearer dark colours, developer card.
- Fixed the thick white frame around the logo while the app opens.
- Removed unused code.

## Lighter app
- Removed the game pad and game controller. The mouse, keyboard and media remote stay.
- Calmer PC home page: no empty counters, one colour per theme, menu stays on narrow windows.
- Update is offered on the home page; phone and TV check every time the app is opened.
- Removed: Easy, Play (PC games), Board, Routines, Library, Live room, Draw, FTP, WebDAV and DLNA, plus charts, cleaner, health card, daily backup and voice features.
- PC: fixed high CPU use (a Windows command was started every second).
- Update check no longer uses the GitHub API, so it does not run into its hourly limit.
- PC: one Theme setting instead of separate theme and colour.

## Build 56
- Smaller downloads: one APK per processor type. In-app updates choose the right one.

## Build 54
- A PC can now ring and show a message (routines and reminders reach PCs too).
- Slide buttons appear only when controlling a PC.
- Games you play most come first. Game key layouts can be shared as a file.

## Build 53
- Phone: play buttons for a PC or TV on the lock screen.
- PC: continue a video or song on your other devices from the same second.

## Build 52
- Phone remote: say play, pause, next, louder or mute, in English or Bangla.

## Build 51
- Phone: copy the newest photos and videos to a new phone, one after another.
- Live room: music pads.

## Build 50
- PC Library: edit text and lyric files (the old copy is kept).
- Drawings on empty pages.

## Build 49
- PC: ask another device for a file; its upload page opens by itself.
- Live room: buzzer, dice and coin buttons for party games.

## Build 48
- Live room video wall: put 2 or 4 screens side by side, each shows its part of one video.

## Build 47
- Phone remote: bring a PC window forward, fill the screen with it, or hide it.

## Build 46
- Phone: send a voice note to any device (a simple intercom). The microphone is used only while you record.

## Build 45
- PC Library: read PDF and text files, make a PDF from photos, lyrics that follow the song (.lrc).
- PC: your own colour, device pictures, demo mode.

## Build 44
- PC Library: photo clean-up. Keep or set aside; set-aside photos move to a hidden folder, nothing is deleted.

## Build 43
- PC: drag home cards into your own order, save your week as a picture, a flying file when you send.
- Phone remote: slide buttons for presentations.

## Build 41
- PC: a picture map of your Wi-Fi with signal bars, one box to share text, links or files, a moving-transfer bar, and an Easy page with big buttons and a Bangla guide.
- Every build is now checked to run on Android 5.1 and newer (phone and TV).

## Build 40
- Phone and TV home show the same big numbers and time-of-day colour as the PC.
- Remote: picture buttons for play, volume and power; mouse-shaped touchpad buttons.

## Build 39
- New look: icons in the menu, cards that lift and move, press feedback on phone and TV, greeting colour by time of day.
- Channels: play M3U TV and radio lists from a shared folder.
- One-time download QR for a file.
- If the PC cannot play a video, make an MP4 copy with one press.

## Build 38
- Live room: scan a QR code to draw on the shared board, chat, and watch or listen together on every screen.

## Build 37
- Draw together: draw on the phone, see it on the PC and TV; save as a picture.
- Drag a file onto the PC window to send it to a device.
- The PC is told when a phone is fully charged or low.
- Monthly statement shows busiest day and active days.

## Build 36
- Routines: one button or automatic actions (time of day, device comes home, low disk space). Phones and TVs can press them.
- Library on the PC: video wall of your files, photos by month, music player, resumes where you stopped.

## Build 35
- Reminders now pop up on connected phones and TVs when they are due.
- Make a video smaller on the PC.
- PC: activity timeline with CSV export, new-device notice, large text choice.
- Removed the shared to-do and shopping lists from the board.

## Build 34
- Home board: notices, to-dos, shopping list, family calendar and reminders, shared by the PC, phones and TVs.
- Daily folder backup on the PC that keeps the newest 5 copies.
- Paste a web link and the PC downloads it.

## Build 33
- New logo (the open door) on the PC app, phone and TV.
- PC: theme packs, including a festival look on national days.
- PC: Ctrl+K command search.
- PC: Security Center with per-device access and a panic lock.
- PC: monthly transfer statement that prints or saves as PDF.

## Build 32
- Security: the PC dashboard refuses other host names (stops a web page from reaching it by DNS rebinding).
- Security: an update without a matching checksum is never installed, and it downloads into a private folder.
- Slow-connection limits on the built-in servers.
- "Open link" and "Sleep timer" on the phone's device screen.

## Build 30
- Sleep timer for a PC (waits while a transfer is running) and "open this link" on a PC or phone, both from the dashboard Control page.
- One "Manage" button on the phone for name, colour, access and forgetting a device.
- The PC app is now built with the newest Go release, which fixes dozens of known flaws in the Go standard library that the older build still had.
- Automatic security checks on every push (known vulnerabilities, CodeQL, short fuzz tests).

## Build 28
- Access levels per paired device: Full, Files only, View only (PC dashboard and phone "Access").
- Pairing protection: a device that asks too often or guesses the code is locked out for 10 minutes.
- Pairing tokens in a web address work only for plain reads, never for actions.
- Security log on the PC shows blocked pairing tries and denied requests.
- Sharing-service passwords are longer, and an address that keeps guessing the FTP or WebDAV password is locked out for 10 minutes.

## Build 26 and later
- Phone and TV menu is now five groups: Devices, Files, Play, Control, Settings.
- Nicknames and colours for paired devices on the phone.
- Android downloads continue from the same byte after a dropped connection.
- Build no longer hangs when the game-engine download is slow.

## Build 24 to 25
- Guest link with a QR code.
- Pinned texts, screenshot from a shared screen, send a folder as a zip, free the app's own memory.
- Downloads on the PC continue after a dropped connection.
- Nicknames and colours on the PC dashboard, control test, cleaner, weekly report.
- Safe mode on Android after two crashes in a row.

## Build 23
- Dashboard with live rings, a weekly chart and an app health check.
- Transfer center: speed, time left, pause, resume, cancel.
- Last-good copy of the settings file, restored automatically if it breaks.

## Build 22
- Release page shows only three files; the game engine moved to its own release.
- Update progress inside the apps, with SHA-256 check.
- Forget a paired device from either side; old duplicate pairings are removed.

## Build 21
- FTP, WebDAV and DLNA sharing, one-time links, game on TV, share menu, quick tile.

## Earlier
- Pairing, file browsing, streaming, screen watching, remote control, game pad, game streaming, Wake-on-LAN, Bangla interface.
