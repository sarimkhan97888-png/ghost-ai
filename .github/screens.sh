#!/usr/bin/env bash
# Installs the APK on the CI emulator and captures the main screen and the floating window.
mkdir -p shots
snap() { sleep "${2:-2}"; adb exec-out screencap -p > "shots/$1.png"; }
adb install -r app-debug.apk
adb root; adb wait-for-device; sleep 3
adb shell pm grant com.ghost.ai android.permission.RECORD_AUDIO
adb shell pm grant com.ghost.ai android.permission.POST_NOTIFICATIONS
adb logcat -c
adb shell am start -n com.ghost.ai/.MainActivity
snap 1-main 8
adb shell input swipe 500 1800 500 500 600
snap 2-setup
adb shell input swipe 500 1800 500 400 600
snap 3-listening-settings
adb shell input swipe 500 1800 500 300 600
snap 4-voice-key
adb shell appops set com.ghost.ai SYSTEM_ALERT_WINDOW allow
adb shell am force-stop com.ghost.ai
adb shell am start -n com.ghost.ai/.MainActivity; sleep 3
adb shell am start-foreground-service -n com.ghost.ai/.GhostOverlayService
sleep 3
snap 5-running
adb shell input keyevent KEYCODE_HOME
snap 6-floating 3
# Tap the dial: with no key saved this opens the sheet with its error message.
size=$(adb shell wm size | grep -oE '[0-9]+x[0-9]+' | head -1); w=${size%x*}; h=${size#*x}
adb shell input tap $((w - 90)) $((h / 3 + 90))
snap 7-sheet 2
adb logcat -d | grep -E "AndroidRuntime|FATAL|com.ghost.ai" | tail -80 > shots/log.txt
exit 0
