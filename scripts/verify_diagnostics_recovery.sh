#!/usr/bin/env bash
set -euo pipefail
./gradlew :app:assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
pkg=com.watermelon.mediaplayer
activity="$pkg/com.watermelon.app.DiagnosticsActivity"
adb shell cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -n "$activity" | grep -q 'DiagnosticsActivity'
adb shell am force-stop "$pkg"
adb shell am start -W -n "$activity" | tee /tmp/watermelon-recovery-start.txt
grep -q 'Status: ok' /tmp/watermelon-recovery-start.txt
sleep 3
adb shell pidof "$pkg:diagnostics" | grep -E '[0-9]+'
if adb shell pidof "$pkg" | grep -E '[0-9]+'; then
  echo 'Recovery unexpectedly started main process' >&2
  exit 1
fi
adb shell dumpsys activity activities | grep -F 'DiagnosticsActivity' >/dev/null
adb shell am force-stop "$pkg"
adb shell am start -W -a android.intent.action.VIEW -d watermelon-diagnostics://recovery -p "$pkg" | tee /tmp/watermelon-recovery-link.txt
grep -q 'Status: ok' /tmp/watermelon-recovery-link.txt
sleep 2
adb shell pidof "$pkg:diagnostics" | grep -E '[0-9]+'
