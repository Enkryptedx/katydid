#!/bin/zsh
# Runs the six owner scenarios, 30 min each, on two emulator instances in
# parallel (A: scan-plugged, oldmap, switch; B: newmap, scan-battery, night).
#   tools/soak/run-all.sh <apk> <outdir> [minutes]
set -u
APK=${1:?apk}; OUT=${2:?outdir}; MIN=${3:-30}
HERE=${0:A:h}
mkdir -p "$OUT"
(
  for s in scan-plugged oldmap switch; do AVD=katydid35 PORT=5554 "$HERE/soak3.sh" $s $MIN "$APK" "$OUT"; done
  print "A-done" >> "$OUT/driver.log"
) > "$OUT/driver-A.out" 2>&1 &
(
  sleep 20
  for s in newmap scan-battery night; do AVD=katydid35b PORT=5556 "$HERE/soak3.sh" $s $MIN "$APK" "$OUT"; done
  print "B-done" >> "$OUT/driver.log"
) > "$OUT/driver-B.out" 2>&1 &
wait
cat "$OUT"/*.summary > "$OUT/ALL.summary" 2>/dev/null
print "ALL-done $(date)" >> "$OUT/driver.log"
