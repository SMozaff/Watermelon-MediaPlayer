#!/usr/bin/env bash
set -euo pipefail
./gradlew :app:assembleDebug :diagnostics-companion:assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb install -r diagnostics-companion/build/outputs/apk/debug/diagnostics-companion-debug.apk
player=com.watermelon.mediaplayer
companion=com.watermelon.diagnostics.companion
adb shell cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -p "$companion" | grep -q 'RecoveryActivity'
# Seed a persistent report without starting the actual player.
adb shell "run-as $player sh -c 'mkdir -p no_backup/diagnostics; echo RECOVERY_TEST_MARKER > no_backup/diagnostics/crash-9999999999999-ci.txt'"
adb shell am force-stop "$player"
adb shell am start -W -n "$companion/.RecoveryActivity" | tee /tmp/watermelon-recovery-start.txt
grep -q 'Status: ok' /tmp/watermelon-recovery-start.txt
./gradlew :diagnostics-companion:connectedDebugAndroidTest --stacktrace
if adb shell pidof "$player" | grep -E '[0-9]+'; then
  echo 'Recovery unexpectedly started the main player process' >&2
  exit 1
fi

# Real application cold start, not only isolated module instrumentation.
# Grant permissions so the permission controller does not obscure the foreground Activity.
adb shell pm grant "$player" android.permission.READ_MEDIA_VIDEO
adb shell pm grant "$player" android.permission.POST_NOTIFICATIONS
adb shell am force-stop "$player"
adb logcat -c
adb shell am start -W -n "$player/com.watermelon.app.MainActivity" | tee /tmp/watermelon-player-start.txt
grep -q 'Status: ok' /tmp/watermelon-player-start.txt
sleep 8
adb shell pidof "$player" | grep -E '[0-9]+'
adb shell dumpsys activity activities | grep -E 'mResumedActivity.*com.watermelon.mediaplayer/com.watermelon.app.MainActivity|topResumedActivity.*com.watermelon.mediaplayer/com.watermelon.app.MainActivity'
adb logcat -d -b crash > /tmp/watermelon-player-crashes.txt
if grep -F "Process: $player," /tmp/watermelon-player-crashes.txt; then
  cat /tmp/watermelon-player-crashes.txt >&2
  exit 1
fi
