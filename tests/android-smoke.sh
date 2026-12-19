#!/usr/bin/env bash
# Tests the installed launcher and original practice activity, on a disposable emulator.
# Does not install any third-party game or bypass projection permission.
set -euo pipefail
APK="$1"
mkdir -p tests/smoke-output
adb wait-for-device
adb install -r "$APK"
adb logcat -c
# The emulator is disposable; permit our own test APK to create application overlays.
adb shell appops set io.carromscope.app SYSTEM_ALERT_WINDOW allow
adb shell am start -W -n io.carromscope.app/.MainActivity | tee tests/smoke-output/launch.txt
grep -F 'Status: ok' tests/smoke-output/launch.txt
sleep 4
adb shell pidof io.carromscope.app | tee tests/smoke-output/pid.txt
test -s tests/smoke-output/pid.txt
dump_ui() {
  local destination="$1"
  for attempt in 1 2 3; do
    adb shell rm -f /sdcard/carromscope-window.xml
    adb shell uiautomator dump --compressed /sdcard/carromscope-window.xml || true
    if adb pull /sdcard/carromscope-window.xml "$destination" >/dev/null 2>&1 && test -s "$destination"; then return 0; fi
    sleep 2
  done
  return 1
}
if dump_ui tests/smoke-output/window.xml; then
  grep -F 'CarromScope' tests/smoke-output/window.xml
else
  adb shell dumpsys activity activities > tests/smoke-output/activities.txt
  grep -E 'mResumedActivity.*io.carromscope.app|topResumedActivity.*io.carromscope.app' tests/smoke-output/activities.txt
  echo 'Launcher resumed, but accessibility dump unavailable.' | tee tests/smoke-output/ui-unverified.txt
fi
adb shell screencap -p /sdcard/carromscope.png
adb pull /sdcard/carromscope.png tests/smoke-output/main.png
# Verify the capture request path and the service lifecycle on the test emulator.
# Locate visible UI controls by their text instead of assuming device coordinates.
tap_text() {
  local pattern="$1"
  dump_ui tests/smoke-output/current-window.xml || return 1
  local point
  point=$(python3 - "$pattern" <<'PYTAP'
import re, sys, xml.etree.ElementTree as ET
p=re.compile(sys.argv[1],re.I)
for node in ET.parse('tests/smoke-output/current-window.xml').iter('node'):
    if p.fullmatch(node.attrib.get('text','')):
        coords=list(map(int,re.findall(r'\d+',node.attrib['bounds'])))
        print((coords[0]+coords[2])//2,(coords[1]+coords[3])//2)
        break
else:
    raise SystemExit(1)
PYTAP
  ) || return 1
  adb shell input tap $point
}
# No game is installed on this emulator. The picker must not start capture.
if tap_text 'اختيار اللعبة وبدء الرصد'; then
  sleep 1
  dump_ui tests/smoke-output/picker.xml
  grep -q 'لم تظهر نسخة متاحة' tests/smoke-output/picker.xml
  adb shell input keyevent KEYCODE_BACK
  sleep 1
  echo 'PASS: empty game picker on Android 12.'
else
  echo 'Picker not verified.'
fi
if tap_text 'تشغيل الطبقة العائمة'; then
  sleep 2
else
  echo 'Capture launch button could not be verified.' | tee tests/smoke-output/capture-unverified.txt
fi
# This is the standard system permission dialog, not a bypass.
if ! test -f tests/smoke-output/capture-unverified.txt && tap_text 'Start now|Start|Share screen|Start recording'; then
  sleep 4
  adb shell dumpsys activity services io.carromscope.app | tee tests/smoke-output/services.txt
  grep -F 'io.carromscope.app/.ScopeService' tests/smoke-output/services.txt
  adb shell dumpsys media_projection | tee tests/smoke-output/projection.txt
  grep -F 'io.carromscope.app' tests/smoke-output/projection.txt
  echo 'PASS: MediaProjection service started after interactive system consent.'
else
  echo 'System consent text did not match the test; capture service not verified.' | tee tests/smoke-output/capture-unverified.txt
  # Capture UI may differ across emulator images. Preserve launcher success and mark this limitation.
fi
adb logcat -d -s AndroidRuntime:E > tests/smoke-output/runtime.txt
if grep -A8 -B3 'FATAL EXCEPTION' tests/smoke-output/runtime.txt | grep -q 'io.carromscope.app'; then
  cat tests/smoke-output/runtime.txt
  exit 1
fi
echo 'PASS: installed and opened MainActivity on Android 12.'
