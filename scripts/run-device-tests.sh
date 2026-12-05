#!/usr/bin/env bash
# Runs inside the emulator job: installs the CI-built APKs, runs the instrumentation suite and
# collects results, logcat, start-up time and memory use into device-results/.
set -uo pipefail
API="${1:-?}"
OUT=device-results
mkdir -p "$OUT"
PKG=com.alireza.photostudio.debug
timeout 300 adb wait-for-device || { echo "device never came up" | tee "$OUT/summary.md"; exit 1; }
adb shell getprop ro.build.version.sdk > "$OUT/sdk.txt"
adb shell getprop ro.product.cpu.abilist >> "$OUT/sdk.txt"
adb logcat -c || true
timeout 600 adb install -r -t dist/PhotoStudio-universal-debug.apk 2>&1 | tee "$OUT/install.txt"
timeout 300 adb install -r -t dist/PhotoStudio-androidTest.apk 2>&1 | tee -a "$OUT/install.txt"

# Cold start of the real app (launcher activity), three times.
for i in 1 2 3; do
  adb shell am force-stop "$PKG"
  timeout 120 adb shell am start -W -n "$PKG/com.graphix.studio.MainActivity" | grep -E 'TotalTime|WaitTime' >> "$OUT/startup.txt"
  sleep 2
done
adb shell dumpsys meminfo "$PKG" | head -40 > "$OUT/meminfo-idle.txt"
adb shell am force-stop "$PKG"

timeout 1500 adb shell am instrument -w -r -e debug false "$PKG.test/androidx.test.runner.AndroidJUnitRunner" > "$OUT/instrument.txt" 2>&1
STATUS=$?
timeout 120 adb logcat -d > "$OUT/logcat.txt" 2>/dev/null || true
python3 scripts/parse-instrument.py "$OUT/instrument.txt" "$API" > "$OUT/summary.md"
{
  echo
  echo "Device: API $(head -1 "$OUT/sdk.txt"), ABIs $(sed -n 2p "$OUT/sdk.txt")"
  echo "Cold start (am start -W):"; sed 's/^/    /' "$OUT/startup.txt"
  echo "Idle memory (TOTAL PSS line):"; grep -E 'TOTAL' "$OUT/meminfo-idle.txt" | head -2 | sed 's/^/    /'
} >> "$OUT/summary.md"
cat "$OUT/summary.md"
grep -q "FAILURES!!!\|INSTRUMENTATION_FAILED\|Process crashed" "$OUT/instrument.txt" && exit 1
grep -q "^OK (" "$OUT/instrument.txt" || exit 1
exit $STATUS
