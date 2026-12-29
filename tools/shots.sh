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
# close the welcome box before the pictures (only if it is there, Back would leave the app)
adb shell uiautomator dump /sdcard/u.xml >/dev/null 2>&1 || true
adb pull /sdcard/u.xml u.xml >/dev/null 2>&1 || true
later=$(python3 - <<'PY'
import re,os
x=open('u.xml',encoding='utf-8').read() if os.path.exists('u.xml') else ''
m=re.search(r'text="(?i:later)"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"',x)
if m:
    a,b,c,d=map(int,m.groups()); print((a+c)//2,(b+d)//2)
PY
)
[ -z "$later" ] || { adb shell input tap $later; sleep 3; }
shot() { adb exec-out screencap -p > "out/$prefix-$1.png" 2>/dev/null || { adb shell screencap -p /sdcard/s.png; adb pull /sdcard/s.png "out/$prefix-$1.png"; }; }
shot home
for tab in "$@"; do
  adb shell uiautomator dump /sdcard/u.xml >/dev/null 2>&1 || true
  adb pull /sdcard/u.xml u.xml >/dev/null 2>&1 || continue
  xy=$(python3 - "$tab" <<'PY'
import re,sys
x=open('u.xml',encoding='utf-8').read()
m=re.findall(r'text="'+sys.argv[1]+r'"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"',x)
if m:
    a,b,c,d=map(int,m[-1]); print((a+c)//2,(b+d)//2)
PY
)
  [ -n "$xy" ] || continue
  adb shell input tap $xy
  sleep 4
  shot "$(echo "$tab" | tr 'A-Z' 'a-z')"
done
adb logcat -d > "out/$prefix-log.txt"
if grep -A3 'FATAL EXCEPTION' "out/$prefix-log.txt" | grep -q "$pkg"; then
  grep -A30 'FATAL EXCEPTION' "out/$prefix-log.txt" | head -60; exit 1
fi
adb shell ps | grep -q "$pkg" || { echo "app is not running"; exit 1; }
