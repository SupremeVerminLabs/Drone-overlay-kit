#!/usr/bin/env bash
# Runs one shard of the demo-mode tests on the CI emulator: emulator-tests.sh <gradle args...>
# Now and then the emulator's own Android dies mid-run ("INSTRUMENTATION_ABORTED: System has crashed", every process ending
# in DeadSystemException). That says nothing about the app, but it kept two good main commits from publishing on Dec 30. When
# exactly that happens, the shard is run once more. A failed test, or the app itself crashing, is never run again.
set -uo pipefail
OUT=${TMPDIR:-/tmp}/emulator-tests.log

prepare() {
  adb shell settings put secure immersive_mode_confirmations confirmed
  adb shell settings put global hide_error_dialogs 1
  for o in $(adb shell cmd overlay list | tr -d '\r' | grep -o 'com.android.internal.display.cutout.emulation[^ ]*'); do adb shell cmd overlay disable "$o"; done
  adb shell wm size reset; adb shell wm density reset; sleep 2
  adb shell wm size 540x1170; adb shell wm density 240; sleep 2
  echo "cutout check:"; adb shell dumpsys display | grep -i cutout | head -3
  adb logcat -c
}

run() { ./gradlew :app:connectedDebugAndroidTest --no-daemon --stacktrace "$@" 2>&1 | tee "$OUT"; }

# Only the emulator's Android died: the crash message is there, and no test failed besides the one it interrupted.
system_died() {
  grep -q 'INSTRUMENTATION_ABORTED: System has crashed' "$OUT" || return 1
  local failed; failed=$(grep -oE '\([0-9]+ failed\)' "$OUT" | tail -1 | tr -dc 0-9)
  [ "${failed:-0}" -le 1 ]
}

# Up to 5 minutes for Android to come back after it died.
wait_for_android() {
  timeout 120 adb wait-for-device || return 1
  for _ in $(seq 1 60); do
    [ "$(adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = 1 ] && adb shell pm path android >/dev/null 2>&1 &&
      adb shell settings get global hide_error_dialogs >/dev/null 2>&1 && { sleep 10; return 0; }
    sleep 5
  done
  return 1
}

prepare
run "$@"; R=$?
if [ "$R" != 0 ] && system_died; then
  echo "::warning::The emulator's Android crashed (not the app); running this shard once more"
  echo "why it died:"; adb logcat -d -b all 2>/dev/null | grep -E 'FATAL EXCEPTION IN SYSTEM PROCESS|WATCHDOG|lowmemorykiller|Fatal signal|system_server|>>> .* <<<' | tail -n 40
  if wait_for_android; then prepare; run "$@"; R=$?; else echo "::error::Android did not come back after the crash"; fi
fi

mkdir -p shots
for f in $(adb shell ls /data/local/tmp/ | tr -d '\r' | grep '^ds_'); do adb pull "/data/local/tmp/$f" shots/; done
adb logcat -d | grep -E 'DS-TREE|DroneSurvey|AndroidRuntime|TestRunner|MapLibre|Mbgl' | grep -v HttpRequest | tail -n 150
# Android restarting the app's screen by itself closes any open panel: shows whether that is why a panel vanished in a test
echo "screen restarts by Android:"; adb logcat -d -b events | grep -E 'wm_relaunch|configuration_changed' | tail -n 40
# LoadTimesTest: startup and panel times (only in the shard that ran it)
echo "load times:"; adb logcat -d | grep -E 'load time: ' | grep -v summary
echo "test times:"; adb logcat -d | grep -E 'TestRunner: (started|finished):'
exit "$R"
