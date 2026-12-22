#!/usr/bin/env bash
# For a fresh emulator only. Drive the real, minified launcher without test APIs.
set -euo pipefail
cd "$(dirname "$0")/.."
namespace=dev.trinitymoin.cosplay
application="$namespace.app"
screen=build/release/window.xml
link=cosplay://library/saved
adb shell df -h /data
install_apk() {
  for attempt in 1 2 3; do
    adb wait-for-device
    if adb shell pm path android | grep -q '^package:' && adb install -r --no-streaming "$1"; then return 0; fi
    adb shell getprop sys.boot_completed
  done
  return 1
}
install_apk build/release/Cosplay.apk
install_apk build/release/Cosplay-Debug.apk
adb shell input keyevent 82
adb shell wm size 720x1440
adb shell wm density 360
adb shell settings put system font_scale 1.25
adb logcat -c || true
trap 'adb logcat -d -s AndroidRuntime:E | tail -45' ERR
wait_for() {
  for attempt in {1..8}; do
    adb shell uiautomator dump /sdcard/cosplay.xml >/dev/null 2>&1 || continue
    adb exec-out cat /sdcard/cosplay.xml >"$screen"
    if grep -Fq "$1" "$screen"; then echo "Found $1"; return 0; fi
  done
  echo "Expected $1"
  adb shell dumpsys activity activities | grep -i 'resumed' | head || true
  adb logcat -d -s AndroidRuntime:E | tail -45
  exit 1
}
tap() {
  local coordinates
  coordinates=$(python3 - "$screen" "$1" <<'PY'
import re, sys, xml.etree.ElementTree as ET
for node in ET.parse(sys.argv[1]).iter("node"):
    if sys.argv[2] in (node.get("text"), node.get("content-desc")):
        x, y, right, bottom = map(int, re.findall(r"\d+", node.get("bounds")))
        print((x + right) // 2, (y + bottom) // 2)
        break
else:
    raise SystemExit("Missing target")
PY
)
  adb shell input tap $coordinates
}
for package in "$application" "$application.debug"; do
  adb shell am start -W -n "$package/$namespace.MainActivity" -a android.intent.action.VIEW -d "$link"
  wait_for "Adults only"
  tap "I'm 18 or older"
  wait_for "Nothing saved yet"
  adb shell am force-stop "$package"
  adb shell am start -W -n "$package/$namespace.MainActivity" -a android.intent.action.SEND \
      -t text/plain --es android.intent.extra.TEXT "$link"
  wait_for "Nothing saved yet"
  tap "Import or export"
  wait_for "Import adds missing items"
  echo "Verified $package install, direct link, saved state and share intent."
  adb shell am force-stop "$package"
done
