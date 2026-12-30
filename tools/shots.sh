#!/usr/bin/env bash
# Installs the app on the running emulator, fails on a crash, and saves a picture of each main tab.
# usage: shots.sh <flavour> <package> <prefix> [tabs...]
set -eu
flavour=$1; pkg=$2; prefix=$3; shift 3
apk=$(ls android-app/app/build/outputs/apk/"$flavour"/debug/*universal*.apk)
mkdir -p out
sdk=$(adb shell getprop ro.build.version.sdk | tr -d '\r')
if [ "$sdk" -ge 23 ]; then adb install -r -g "$apk"; else adb install -r "$apk"; fi
adb logcat -c
# offline, so the pictures do not show the update card of a test build
adb shell svc wifi disable || true
adb shell svc data disable || true
cat_name=android.intent.category.LAUNCHER
[ "$flavour" = tv ] && cat_name=android.intent.category.LEANBACK_LAUNCHER
adb shell monkey -p "$pkg" -c "$cat_name" 1
sleep 25
shot() { adb exec-out screencap -p > "out/$prefix-$1.png" 2>/dev/null || { adb shell screencap -p /sdcard/s.png; adb pull /sdcard/s.png "out/$prefix-$1.png"; }; }
# Restart straight onto each tab (the welcome box only shows on the very first start).
i=0
for tab in Home "$@"; do
  adb shell am start -S -n "$pkg/app.syncdeck.ui.MainActivity" --ei tab $i
  sleep 12
  shot "$(echo "$tab" | tr 'A-Z' 'a-z')"
  i=$((i+1))
done
# dark mode pictures, where the system can be switched (Android 10 and newer)
if [ "$sdk" -ge 29 ]; then
  adb shell cmd uimode night yes || true
  for t in 0:home-dark 3:settings-dark; do
    adb shell am start -S -n "$pkg/app.syncdeck.ui.MainActivity" --ei tab "${t%:*}"
    sleep 12
    shot "${t#*:}"
  done
  adb shell cmd uimode night no || true
fi
adb logcat -d > "out/$prefix-log.txt"
if grep -A3 'FATAL EXCEPTION' "out/$prefix-log.txt" | grep -q "$pkg"; then
  grep -A30 'FATAL EXCEPTION' "out/$prefix-log.txt" | head -60; exit 1
fi
adb shell ps | grep -q "$pkg" || { echo "app is not running"; exit 1; }
