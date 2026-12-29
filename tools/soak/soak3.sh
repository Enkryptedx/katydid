#!/bin/zsh
# Memory soak for Katydid on the Android emulator.
#
#   tools/soak/soak.sh <scenario> <minutes> <apk> [outdir]
#
# Scenarios (owner's list, 2026-12-28):
#   scan-plugged   Scan screen, AC power          scan-battery   Scan screen, battery
#   oldmap         Map screen, osmdroid map        newmap         Map screen, MapLibre map
#   switch         Map <-> Scan every 20 s         night          new map, Night toggled every 20 s
#
# Writes <outdir>/<scenario>.csv with one row every 30 s:
#   elapsed_s,total_pss_kb,java_heap_kb,native_heap_kb,graphics_kb,code_kb,stack_kb,private_other_kb,system_kb,
#   threads,fds,views,activities
# plus <scenario>.log (what the script did) and <scenario>.summary (first/last/delta).
#
# The synthetic radio feed is switched on by pushing filesDir/debug-feed.json
# with run-as, which only a debuggable build allows. Everything the app sees
# is made up. Nothing here reaches the user's phone.
set -u
SCENARIO=${1:?scenario}; MINUTES=${2:?minutes}; APK=${3:?apk}; OUT=${4:-$HOME/katydid-soak}
export ANDROID_HOME=${ANDROID_HOME:-/opt/homebrew/share/android-commandlinetools}
export JAVA_HOME=${JAVA_HOME:-/opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home}
ADB="$ANDROID_HOME/platform-tools/adb"
EMU="$ANDROID_HOME/emulator/emulator"
PKG=com.katydid.app
AVD=${AVD:-katydid35}
PORT=${PORT:-5554}
export ANDROID_SERIAL=emulator-$PORT
mkdir -p "$OUT"
LOG="$OUT/$SCENARIO.log"; CSV="$OUT/$SCENARIO.csv"; SUM="$OUT/$SCENARIO.summary"
log() { print -r -- "$(date '+%H:%M:%S') $*" | tee -a "$LOG"; }

# ---- emulator up -------------------------------------------------------------
if ! "$ADB" get-state >/dev/null 2>&1; then
  log "booting $AVD"
  nohup "$EMU" -avd "$AVD" -port $PORT -no-window -no-audio -no-boot-anim -gpu swiftshader_indirect -memory 4096 \
    -no-snapshot -wipe-data > "$OUT/emulator.out" 2>&1 &
  "$ADB" wait-for-device
  for i in {1..120}; do
    [ "$("$ADB" shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = "1" ] && break
    sleep 2
  done
fi
log "device: $("$ADB" shell getprop ro.build.version.release | tr -d '\r') boot=$("$ADB" shell getprop sys.boot_completed | tr -d '\r')"
"$ADB" shell settings put global window_animation_scale 0 >/dev/null
"$ADB" shell settings put global transition_animation_scale 0 >/dev/null
"$ADB" shell settings put global animator_duration_scale 0 >/dev/null
"$ADB" shell svc power stayon true >/dev/null

# ---- install + feed -----------------------------------------------------------
log "installing $APK"
"$ADB" install -r -g "$APK" 2>&1 | tail -1 | tee -a "$LOG"
"$ADB" shell am force-stop $PKG
"$ADB" shell "run-as $PKG sh -c 'mkdir -p files && cat > files/debug-feed.json'" <<'JSON'
{"bluetoothPerSecond": 20, "wifiCount": 30, "uniqueDevices": 300, "remoteIdShare": 0.02, "axonShare": 0.01}
JSON
log "feed: $("$ADB" shell run-as $PKG cat files/debug-feed.json | tr -d '\r')"

case $SCENARIO in
  scan-battery) "$ADB" shell dumpsys battery unplug >/dev/null; "$ADB" shell dumpsys battery set level 80 >/dev/null ;;
  *)            "$ADB" shell dumpsys battery set ac 1 >/dev/null; "$ADB" shell dumpsys battery set status 2 >/dev/null ;;
esac
log "power: $("$ADB" shell dumpsys battery | grep -E 'AC powered|status' | tr -d '\r' | tr '\n' ' ')"

# ---- launch ---------------------------------------------------------------------
# A GPS fix (Louisville) BEFORE and after launch: the old map centres on the
# fix at street zoom, which is where a phone actually sits - and where every
# tile is an upscale. Without it the map idles at the whole-US zoom and the
# worst case never happens.
"$ADB" emu geo fix -85.7585 38.2527 >/dev/null 2>&1
"$ADB" shell am start -W -n $PKG/.MainActivity > /dev/null
sleep 6
"$ADB" emu geo fix -85.7585 38.2527 >/dev/null 2>&1
sleep 3
# Grant-at-install (-g) covers location; dismiss any dialog by tapping through.
tap_text() {  # tap the first node whose text or content-desc contains $1
  "$ADB" shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1
  "$ADB" shell cat /sdcard/ui.xml 2>/dev/null | python3 -c "
import sys,re
xml=sys.stdin.read(); needle=sys.argv[1].lower()
hits=[(m.group(1).lower(),(int(m.group(2))+int(m.group(4)))//2,(int(m.group(3))+int(m.group(5)))//2) for m in re.finditer(r'<node [^>]*?(?:text|content-desc)=\"([^\"]*)\"[^>]*?bounds=\"\[(\d+),(\d+)\]\[(\d+),(\d+)\]\"', xml)]
exact=[h for h in hits if h[0]==needle]; part=[h for h in hits if needle in h[0]]
for h in (exact or part)[:1]: print(h[1],h[2])
" "$1" | read X Y
  if [ -n "${X:-}" ]; then "$ADB" shell input tap $X $Y; log "tap '$1' at $X,$Y"; return 0; fi
  log "tap '$1': not found"; return 1
}
long_press_text() {
  "$ADB" shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1
  "$ADB" shell cat /sdcard/ui.xml 2>/dev/null | python3 -c "
import sys,re
xml=sys.stdin.read(); needle=sys.argv[1].lower()
hits=[(m.group(1).lower(),(int(m.group(2))+int(m.group(4)))//2,(int(m.group(3))+int(m.group(5)))//2) for m in re.finditer(r'<node [^>]*?(?:text|content-desc)=\"([^\"]*)\"[^>]*?bounds=\"\[(\d+),(\d+)\]\[(\d+),(\d+)\]\"', xml)]
exact=[h for h in hits if h[0]==needle]; part=[h for h in hits if needle in h[0]]
for h in (exact or part)[:1]: print(h[1],h[2])
" "$1" | read X Y
  if [ -n "${X:-}" ]; then "$ADB" shell input swipe $X $Y $X $Y 900; log "long-press '$1' at $X,$Y"; return 0; fi
  log "long-press '$1': not found"; return 1
}

go_scan() { tap_text "Scan" || tap_text "Nearby"; }
go_map()  { tap_text "Map"; }

locate_me() {
  "$ADB" shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1
  "$ADB" shell cat /sdcard/ui.xml 2>/dev/null | python3 -c "
import sys,re
xml=sys.stdin.read()
m=re.search(r'content-desc=\"Locate me\"[^>]*bounds=\"\[(\d+),(\d+)\]\[(\d+),(\d+)\]\"', xml)
if m: print((int(m.group(1))+int(m.group(3)))//2,(int(m.group(2))+int(m.group(4)))//2)
" | read X Y
  if [ -n "${X:-}" ]; then "$ADB" shell input tap $X $Y; log "locate at $X,$Y"; fi
}
# Every scenario starts on the Map at street zoom around the fix.
go_map; sleep 3; locate_me; sleep 3
case $SCENARIO in
  scan-plugged|scan-battery) go_scan ;;
  oldmap)  go_map; sleep 3; tap_text "New map (test): ON" && log "new map was on; switched off" ;;
  newmap|night) go_map; sleep 3; tap_text "New map (test): off" && log "new map switched on" ;;
  switch)  go_map ;;
esac
sleep 4
"$ADB" exec-out uiautomator dump /dev/tty 2>/dev/null | grep -oE 'text="[^"]{1,40}"' | sort -u | head -40 > "$OUT/$SCENARIO.ui.txt"

# ---- sample loop ---------------------------------------------------------------------
print "elapsed_s,total_pss_kb,java_heap_kb,native_heap_kb,graphics_kb,code_kb,stack_kb,private_other_kb,system_kb,threads,fds,views,activities,alive" > "$CSV"
START=$(date +%s); END=$((START + MINUTES*60)); n=0
while [ $(date +%s) -lt $END ]; do
  NOW=$(( $(date +%s) - START ))
  MI=$("$ADB" shell dumpsys meminfo $PKG 2>/dev/null | tr -d '\r')
  if print -r -- "$MI" | grep -q "No process found"; then
    print "$NOW,,,,,,,,,,,,,DEAD" >> "$CSV"; log "process gone at ${NOW}s"; break
  fi
  g() { print -r -- "$MI" | grep -E "^\s*$1" | head -1 | awk '{print $(NF)}' ; }
  TOTAL=$(print -r -- "$MI" | grep -E "^\s*TOTAL PSS:" | awk '{print $3}')
  JAVA=$(g "Java Heap:"); NATIVE=$(g "Native Heap:"); GRAPH=$(g "Graphics:"); CODE=$(g "Code:"); STACK=$(g "Stack:"); POTHER=$(g "Private Other:"); SYS=$(g "System:")
  VIEWS=$(print -r -- "$MI" | grep -oE "Views:\s+[0-9]+" | awk '{print $2}'); ACTS=$(print -r -- "$MI" | grep -oE "Activities:\s+[0-9]+" | awk '{print $2}')
  PID=$("$ADB" shell pidof $PKG | tr -d '\r')
  THREADS=$("$ADB" shell "ls /proc/$PID/task 2>/dev/null | wc -l" | tr -d '\r ')
  FDS=$("$ADB" shell "run-as $PKG ls /proc/$PID/fd 2>/dev/null | wc -l" | tr -d '\r ')
  for v in TOTAL JAVA NATIVE GRAPH CODE STACK POTHER SYS THREADS FDS VIEWS ACTS; do eval "$v=\"\${${v}//[^0-9]/}\""; done
  print "$NOW,$TOTAL,$JAVA,$NATIVE,$GRAPH,$CODE,$STACK,$POTHER,$SYS,$THREADS,$FDS,$VIEWS,$ACTS,ok" >> "$CSV"
  n=$((n+1)); [ $((n % 10)) -eq 1 ] && log "t=${NOW}s total=${TOTAL}kB native=${NATIVE}kB graphics=${GRAPH}kB java=${JAVA}kB threads=$THREADS fds=$FDS"
  case $SCENARIO in
    switch) if [ $(( (NOW/20) % 2 )) -eq 0 ]; then go_map >/dev/null; else go_scan >/dev/null; fi ;;
    night)  long_press_text "listening" >/dev/null || long_press_text "Katydid" >/dev/null ;;
  esac
  sleep 30
done

python3 - "$CSV" "$SUM" "$SCENARIO" <<'PY'
import csv,sys
rows=[r for r in csv.DictReader(open(sys.argv[1])) if r['alive']=='ok' and r['total_pss_kb']]
if not rows: open(sys.argv[2],'w').write(f"{sys.argv[3]}: no samples\n"); sys.exit()
f,l=rows[0],rows[-1]
def mb(r,k): return int(r[k] or 0)//1024
five=[r for r in rows if int(r['elapsed_s'])>=300]
line=(f"{sys.argv[3]}: {len(rows)} samples over {int(l['elapsed_s'])//60} min | total {mb(f,'total_pss_kb')}->{mb(l,'total_pss_kb')} MB "
      f"| native {mb(f,'native_heap_kb')}->{mb(l,'native_heap_kb')} | graphics {mb(f,'graphics_kb')}->{mb(l,'graphics_kb')} "
      f"| java {mb(f,'java_heap_kb')}->{mb(l,'java_heap_kb')} | threads {f['threads']}->{l['threads']} | fds {f['fds']}->{l['fds']}")
if five: line+=f" | after-5min total {mb(five[0],'total_pss_kb')}->{mb(l,'total_pss_kb')} MB"
dead=[r for r in csv.DictReader(open(sys.argv[1])) if r['alive']=='DEAD']
if dead: line+=f" | PROCESS DIED at {dead[0]['elapsed_s']}s"
open(sys.argv[2],'w').write(line+"\n"); print(line)
PY
log "done: $(cat "$SUM")"
