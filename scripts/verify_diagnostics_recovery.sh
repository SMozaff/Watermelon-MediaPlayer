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
