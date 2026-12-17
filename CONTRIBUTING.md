# Contributing

Thank you for helping. SyncDecK is small on purpose: one Go app for Windows, one Kotlin app for Android phone and TV.

## Before you start
- Look at the open issues first, so nobody does the same work twice.
- Keep it simple and local: no cloud, no accounts, no ads, no tracking.

## Run the checks
```
cd pc-windows
gofmt -l .            # prints nothing when the format is fine
go vet ./core/
go test ./core/
```
The Android app is built by GitHub Actions on every push. To build it yourself: `cd android-app && gradle assembleMobileRelease assembleTvRelease`.

## Pull requests
1. One change per pull request, with a short description of what and why.
2. Add or update a test when you change how something behaves.
3. Wait for the green check from GitHub Actions.

## Design rules
- Flat solid cards. No glass or see-through cards.
- Wi-Fi only. Same look and same names on PC, phone and TV.
- Nothing is deleted without asking first.
