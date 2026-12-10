#!/usr/bin/env bash
# Runs inside reactivecircus/android-emulator-runner (emulator booted, adb connected).
# Env: APK, ROUTE, SPEED_KMH, DURATION_S, SHOT_EVERY_S, ORIENTATION (portrait|landscape), OUT
set -uo pipefail

PKG=com.aistudio.applet.rpymst
ACT=com.example.MainActivity
OUT=${OUT:-emulator-out}
mkdir -p "$OUT"
here=$(cd "$(dirname "$0")" && pwd)

adb install -r -g "$APK"
for p in ACCESS_FINE_LOCATION ACCESS_COARSE_LOCATION POST_NOTIFICATIONS; do
  adb shell pm grant "$PKG" "android.permission.$p" 2>/dev/null || true
done
adb shell settings put secure location_mode 3
adb shell settings put system screen_off_timeout 1800000
adb shell svc power stayon true

if [ "${ORIENTATION:-portrait}" = landscape ]; then
  adb shell settings put system accelerometer_rotation 0
  adb shell settings put system user_rotation 1
fi

# First GPS fix before the app starts, at the route's start.
first=$(grep -v '^#' "$ROUTE" | grep -m1 ,)
adb emu geo fix "${first#*,}" "${first%%,*}" 70 10 0

launch() { adb shell am start -W -n "$PKG/$ACT" --ez ci_live_gps true; }

# Launch once so the live-GPS / onboarding settings are saved, then start fresh.
launch
sleep 12
adb shell am force-stop "$PKG"
adb logcat -c
adb logcat -v threadtime > "$OUT/logcat.txt" 2>&1 &
logcat_pid=$!
launch
sleep 15
app_pid=$(adb shell pidof "$PKG" | tr -d '\r')

python3 "$here/drive.py" "$ROUTE" "$OUT" "$SPEED_KMH" "$DURATION_S" "$SHOT_EVERY_S"

# End state: final screenshot, UI tree, crash buffer, whether the app is still alive.
adb exec-out screencap -p > "$OUT/final.png"
adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1 && adb pull /sdcard/ui.xml "$OUT/ui.xml" >/dev/null 2>&1
adb logcat -d -b crash > "$OUT/crash.txt" 2>&1
adb shell dumpsys location > "$OUT/dumpsys-location.txt" 2>&1
if adb shell pidof "$PKG" >/dev/null; then echo "app alive" > "$OUT/status.txt"; else echo "APP NOT RUNNING" > "$OUT/status.txt"; fi
kill "$logcat_pid" 2>/dev/null || true
grep -E " (E|F) " "$OUT/logcat.txt" | grep -v -E "chatty|SELinux" > "$OUT/errors.txt" || true
# The app's own log lines (by its process id), errors and warnings first.
if [ -n "${app_pid:-}" ]; then
  awk -v pid="$app_pid" '$3 == pid' "$OUT/logcat.txt" > "$OUT/app-log.txt"
  awk '$5 == "E" || $5 == "F" || $5 == "W"' "$OUT/app-log.txt" | grep -v StrictMode > "$OUT/app-errors.txt" || true
fi

echo "== status: $(cat "$OUT/status.txt")"
echo "== crash buffer lines: $(wc -l < "$OUT/crash.txt")"
echo "== error lines: $(wc -l < "$OUT/errors.txt")"
head -40 "$OUT/crash.txt"
if [ -f "$OUT/app-errors.txt" ]; then
  echo "== app warnings/errors: $(wc -l < "$OUT/app-errors.txt") (most frequent tags)"
  awk '{print $5, $6}' "$OUT/app-errors.txt" | sort | uniq -c | sort -rn | head -15
  echo "== last app errors"
  tail -25 "$OUT/app-errors.txt"
fi
exit 0
