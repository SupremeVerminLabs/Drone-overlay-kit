#!/usr/bin/env bash
# ./gradlew with the given arguments, tried again (up to 3 times in all) only when a library download was refused or broke
# off: Maven Central answers "429 Too Many Requests" when many jobs start at once. A compile error or a failed test is
# never tried again.
set -uo pipefail
OUT=${TMPDIR:-/tmp}/gradle-retry.log
for try in 1 2 3; do
  ./gradlew "$@" 2>&1 | tee "$OUT"; R=$?
  [ "$R" = 0 ] && exit 0
  grep -qE "Could not (GET|HEAD) 'https?://|status code (429|5[0-9][0-9]) from server" "$OUT" || exit "$R"
  [ "$try" = 3 ] && exit "$R"
  echo "::warning::A library download failed (try $try); waiting before the next one"; sleep $((try * 45))
done
