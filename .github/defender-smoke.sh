#!/usr/bin/env bash
# Rovian Defender on an emulator: the Privacy tab, Privacy Screen over other apps (filtered, then turned away), and
# Call Guard stopping real incoming calls (the emulator's own phone line). Fails on a crash.
set -u
OUT=defender-preview
mkdir -p $OUT
PKG=os.rovian.defender
shot() { sleep "${2:-3}"; adb exec-out screencap -p > "$OUT/$1.png"; }
adb install -r RovianDefender.apk || exit 1
adb shell pm grant $PKG android.permission.POST_NOTIFICATIONS 2>/dev/null || true
# Onlooker watch: the camera permission a person grants in the app (the emulator's front camera shows no faces).
adb shell pm grant $PKG android.permission.CAMERA 2>/dev/null || true
adb logcat -c
adb shell am start -W -n $PKG/.DefenderActivity --es tab privacy
shot 01-privacy-tab 10
adb shell input swipe 540 1900 540 600 500
shot 02-privacy-scrolled 2
adb shell input swipe 540 1900 540 600 500
shot 03-call-guard 2
# Privacy Screen: allow drawing over apps (what the person does in Settings), then turn it on.
adb shell appops set $PKG SYSTEM_ALERT_WINDOW allow
adb shell am start -W -n $PKG/.DefenderActivity --es tab privacy --ez ci_privacy true
shot 04-privacy-on 4
adb shell am start -W -a android.settings.SETTINGS
shot 05-filter-over-settings 4
adb shell input keyevent KEYCODE_HOME
shot 06-filter-over-home 3
adb shell am start -W -n $PKG/.DefenderActivity --ez ci_tilt true
adb shell input keyevent KEYCODE_HOME
shot 07-turned-away 2
sleep 8
shot 08-turned-back 1
# Someone else looking: the shade the camera's second face would bring, shown for a few seconds.
adb shell am start -W -n $PKG/.DefenderActivity --ez ci_onlooker true
adb shell input keyevent KEYCODE_HOME
shot 08a-filter-facing-you 1
shot 08b-someone-looking 3
sleep 6
shot 08c-looking-gone 1
adb shell dumpsys media.camera 2>/dev/null | grep -iE "Client|PID|package" | head -20 > $OUT/camera.txt || true
adb shell am start -W -n $PKG/.DefenderActivity --ez ci_privacy_off true
sleep 2
# Call Guard: make Defender the call screener (what Android's prompt does), then ring the emulator.
adb shell cmd role add-role-holder android.app.role.CALL_SCREENING $PKG 0 2>&1 | tee $OUT/role.txt
adb shell cmd role get-role-holders android.app.role.CALL_SCREENING >> $OUT/role.txt 2>&1 || true
adb shell am start -W -n $PKG/.DefenderActivity --es tab privacy --es ci_level CONTACTS
sleep 3
adb emu gsm call 6505550142
sleep 6
adb emu gsm cancel 6505550142 || true
adb shell am start -W -n $PKG/.DefenderActivity --es tab privacy --es ci_level STRICT
sleep 3
adb emu gsm call +442079460018
sleep 6
adb emu gsm cancel +442079460018 || true
adb shell am start -W -n $PKG/.DefenderActivity --es tab privacy --es ci_level STANDARD
sleep 3
adb emu gsm call 6505550199
sleep 5
shot 09-standard-lets-local-ring 1
adb emu gsm cancel 6505550199 || true
sleep 3
adb shell am start -W -n $PKG/.DefenderActivity --es tab privacy
sleep 3
adb shell input swipe 540 1900 540 600 500
adb shell input swipe 540 1900 540 600 500
adb shell input swipe 540 1900 540 600 500
shot 10-stopped-calls 2
adb shell am start -W -n $PKG/.DefenderActivity --es tab activity
shot 11-activity 4
adb logcat -d > $OUT/logcat.txt
grep -E "CallGuard" $OUT/logcat.txt > $OUT/callguard.txt || true
grep -E "PrivacyScreen" $OUT/logcat.txt > $OUT/privacy.txt || true
grep -E "FATAL EXCEPTION" -A 30 $OUT/logcat.txt > $OUT/crashes.txt || true
if grep -q "Process: $PKG" $OUT/crashes.txt; then echo "Rovian Defender crashed"; head -60 $OUT/crashes.txt; exit 1; fi
echo "No crashes."; cat $OUT/callguard.txt
