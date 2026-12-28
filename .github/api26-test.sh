#!/usr/bin/env bash
# Android 8.0 (API 26) smoke test: installs the debug APK, opens it, taps, rotates, restarts it,
# and fails on any crash. Screenshots and the log go to api26-out/.
set -u
OUT=${OUT:-api26-out}; mkdir -p "$OUT"
APK=$(ls ${APK_GLOB:-app/build/outputs/apk/debug/*.apk} | head -1)
AAPT=$(ls "$ANDROID_HOME"/build-tools/*/aapt | sort | tail -1)
PKG=$("$AAPT" dump badging "$APK" | sed -n "s/^package: name='\([^']*\)'.*/\1/p")
echo "APK $APK  package $PKG"
adb wait-for-device
until [ "$(adb shell getprop sys.boot_completed | tr -d '\r')" = "1" ]; do sleep 2; done
echo "Android $(adb shell getprop ro.build.version.release | tr -d '\r') (API $(adb shell getprop ro.build.version.sdk | tr -d '\r'))" | tee "$OUT/android.txt"
adb install -r -g "$APK" 2>&1 | tee "$OUT/install.txt"
grep -q Success "$OUT/install.txt" || { echo "Install failed"; exit 1; }
adb logcat -c
shot() { sleep "$2"; adb exec-out screencap -p > "$OUT/$1.png"; }
launch() { adb shell monkey -p "$PKG" -c android.intent.category.LAUNCHER 1 > /dev/null 2>&1; }
launch; shot 1-open 12
adb shell input tap 540 1500; shot 2-tap 4
adb shell input keyevent KEYCODE_BACK; shot 3-back 3
launch; shot 4-again 5
adb shell settings put system accelerometer_rotation 0; adb shell settings put system user_rotation 1; shot 5-turned 5
adb shell settings put system user_rotation 0; shot 6-upright 4
adb shell am force-stop "$PKG"; launch; shot 7-restarted 10
adb logcat -d > "$OUT/logcat.txt"
if grep -q "FATAL EXCEPTION" "$OUT/logcat.txt"; then
  echo "CRASH on Android 8:"; grep -A40 "FATAL EXCEPTION" "$OUT/logcat.txt" | head -80; exit 1
fi
adb shell pidof "$PKG" > /dev/null || { echo "The app isn't running after restart"; exit 1; }
tapText() {  # taps the middle of the first element showing this text (via uiautomator)
  adb shell uiautomator dump /sdcard/ui.xml > /dev/null 2>&1; adb pull /sdcard/ui.xml "$OUT/ui.xml" > /dev/null 2>&1 || return 1
  b=$(grep -o "text=\"$1\"[^>]*bounds=\"\[[0-9]*,[0-9]*\]\[[0-9]*,[0-9]*\]\"" "$OUT/ui.xml" | head -1 | sed -E 's/.*bounds="\[([0-9]+),([0-9]+)\]\[([0-9]+),([0-9]+)\]".*/\1 \2 \3 \4/')
  [ -n "$b" ] || return 1; set -- $b; adb shell input tap $(( ($1 + $3) / 2 )) $(( ($2 + $4) / 2 ))
}
if [ "$PKG" = "os.nude.browser" ]; then
  # Nude: past the welcome, then Nebula opened straight away (ci_nebula), in light and dark.
  tapText "Continue without an account" && sleep 3
  adb shell am force-stop "$PKG"; adb shell am start -n "$PKG/.MainActivity" --ez ci_nebula true > /dev/null; shot 8-nebula 8
  adb shell "cmd uimode night yes" > /dev/null 2>&1; adb shell am force-stop "$PKG"; adb shell am start -n "$PKG/.MainActivity" --ez ci_nebula true > /dev/null; shot 9-nebula-dark 8
  adb shell "cmd uimode night no" > /dev/null 2>&1
  adb logcat -d > "$OUT/logcat.txt"
  if grep -q "FATAL EXCEPTION" "$OUT/logcat.txt"; then echo "CRASH with Nebula open:"; grep -A40 "FATAL EXCEPTION" "$OUT/logcat.txt" | head -80; exit 1; fi
fi
echo "OK: no crash on Android 8"
