#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
mkdir -p build/screens
namespace=dev.trinitymoin.cosplay
package=$namespace.app.debug
adb install -t -r app/build/outputs/apk/debug/app-debug.apk
adb install -t -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb shell wm size 1080x2280
adb shell wm density 420
adb shell settings put system font_scale 1.0
adb shell input keyevent 82
adb logcat -c || true
adb shell am start -W -n "$package/$namespace.MainActivity"
adb shell am force-stop "$package"
runner="$package.test/androidx.test.runner.AndroidJUnitRunner"
if [[ "${CHECK_SOURCE:-false}" == true ]]; then
  adb shell am instrument -w -e liveContract true -e class "$namespace.SourceContractTest" "$runner" | tee build/source.txt
  adb logcat -d -s OriginalCheck:I | tee -a build/source.txt
fi
adb logcat -c || true
adb shell am instrument -w -e requireVideo true -e notClass "$namespace.SourceContractTest" "$runner" | tee build/instrumentation.txt
adb logcat -d -s CCodec:I MediaCodec:I | grep -E 'allocate|Created component' | head -16 || true
adb shell wm size 1920x1080
adb shell wm density 320
adb shell am instrument -w -e wide true -e class "$namespace.ViewerDeviceTest#adaptiveNavigationAndReading" "$runner" | tee build/wide.txt
for name in download downloaded wide wide-reader confirmation feed album saved viewer sort retry video inline surface playback options tiles list contact search videos home; do
  if adb shell run-as "$package" test -s "files/$name.png"; then
    adb exec-out run-as "$package" cat "files/$name.png" >"build/screens/$name.png"
  fi
done
if ! grep -q 'OK ([0-9].*test' build/instrumentation.txt || ! grep -q 'OK (1 test)' build/wide.txt; then
  adb logcat -d -s AndroidRuntime:E TestRunner:E | tail -110
  exit 1
fi
if [[ "${CHECK_SOURCE:-false}" == true ]]; then
  grep -q 'OK (1 test)' build/source.txt
fi
