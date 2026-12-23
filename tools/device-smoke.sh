#!/bin/bash
# Smoke test Nebula on a real device (or emulator) over adb: launch, optionally stream, look for crashes.
#
# Usage: device-smoke.sh <adb-serial> [apk] [options]
#   <adb-serial>     e.g. 192.168.10.11:5555 (network adb, connected automatically) or emulator-5554
#   [apk]            installed (adb install -r) only when given; otherwise the installed Nebula is used
#   --host NAME      with --app: start a stream through nebula://play/<host>/<app> (host/app name or id)
#   --app NAME
#   --mode M         virtual | mirror (default: the app's choice)
#   --seconds N      how long to let the stream run (default 30)
#   --package PKG    default: io.github.f_e_n_y_x.nebula, else the .debug build if only that is installed
#   --out DIR        evidence folder (default /tmp/nebula-smoke/<serial>-<time>)
#   --keep           leave Nebula running at the end (default: force-stop)
#
# Checks: the app starts and stays in front; no crash/ANR/native crash/kill of the app in logcat or in
# the system's exit records (dumpsys activity exit-info) during the run; with --host/--app, the stream
# reached "connected" and didn't fail. Prints PASS/FAIL with the evidence; exit code 0 on PASS.
# Nothing is typed or tapped on the device.
set -u
ADB=${ADB:-$(command -v adb || echo /opt/android-sdk/platform-tools/adb)}
SER=${1:-}; shift || true
[ -n "$SER" ] || { sed -n '2,20p' "$0"; exit 2; }
APK=""; HOST=""; APP=""; MODE=""; SECS=30; PKG=""; OUT=""; KEEP=0
if [ $# -gt 0 ] && [ "${1#--}" = "$1" ]; then APK=$1; shift; fi
while [ $# -gt 0 ]; do
  case $1 in
    --host) HOST=$2; shift 2 ;;
    --app) APP=$2; shift 2 ;;
    --mode) MODE=$2; shift 2 ;;
    --seconds) SECS=$2; shift 2 ;;
    --package) PKG=$2; shift 2 ;;
    --out) OUT=$2; shift 2 ;;
    --keep) KEEP=1; shift ;;
    *) echo "unknown option: $1" >&2; exit 2 ;;
  esac
done
if [ -n "$HOST$APP" ] && { [ -z "$HOST" ] || [ -z "$APP" ]; }; then echo "--host and --app go together" >&2; exit 2; fi
case "$SECS" in ''|*[!0-9]*) echo "--seconds needs a number" >&2; exit 2 ;; esac

OUT=${OUT:-/tmp/nebula-smoke/${SER//[:\/]/_}-$(date +%Y%m%d-%H%M%S)}
mkdir -p "$OUT" || exit 2
FAILS=(); NOTES=()
fail() { FAILS+=("$1"); echo "  FAIL: $1"; }
note() { NOTES+=("$1"); echo "  $1"; }
a() { timeout 120 "$ADB" -s "$SER" "$@"; }
ash() { a shell "$@" | tr -d '\r'; }

finish() {
  echo
  echo "Evidence: $OUT"
  if [ ${#FAILS[@]} -eq 0 ]; then
    echo "PASS  $SER  $PKG ${VER:-}"
    for n in "${NOTES[@]}"; do echo "  - $n"; done
    exit 0
  fi
  echo "FAIL  $SER  $PKG ${VER:-}"
  for f in "${FAILS[@]}"; do echo "  - $f"; done
  exit 1
}

echo "== $SER"
case "$SER" in *:*) "$ADB" connect "$SER" > /dev/null 2>&1 ;; esac
[ "$(a get-state 2>/dev/null)" = device ] || { fail "device $SER isn't reachable over adb (adb connect / authorize it)"; finish; }
MODEL=$(ash getprop ro.product.model); SDK=$(ash getprop ro.build.version.sdk)
note "device: $MODEL, Android $(ash getprop ro.build.version.release) (API $SDK)"

if [ -n "$APK" ]; then
  [ -f "$APK" ] || { fail "APK not found: $APK"; finish; }
  echo "installing $APK"
  a install -r "$APK" > "$OUT/install.txt" 2>&1 || { fail "install failed: $(tail -1 "$OUT/install.txt")"; finish; }
fi
if [ -z "$PKG" ]; then
  installed=$(ash pm list packages io.github.f_e_n_y_x.nebula)
  for p in io.github.f_e_n_y_x.nebula io.github.f_e_n_y_x.nebula.debug; do
    grep -qx "package:$p" <<< "$installed" && { PKG=$p; break; }
  done
fi
[ -n "$PKG" ] || { fail "Nebula isn't installed (pass an APK)"; finish; }
VER=$(ash dumpsys package "$PKG" | grep -m1 -o 'versionName=[^ ]*')
note "app: $PKG $VER"

exit_records() { ash dumpsys activity exit-info "$PKG" | grep -E 'timestamp=|reason=' | paste -d' ' - - ; }
BEFORE=$(exit_records)
a shell am force-stop "$PKG"; sleep 1
SINCE=$(ash date "'+%m-%d %H:%M:%S.000'")

echo "launching"
a shell am start -W -n "$PKG/io.github.f_e_n_y_x.nebula.MainActivity" > "$OUT/launch.txt" 2>&1
grep -q "Status: ok" "$OUT/launch.txt" || fail "launch didn't report ok: $(grep -m1 -E 'Error|Status' "$OUT/launch.txt")"
grep -m1 -E 'TotalTime' "$OUT/launch.txt" | sed 's/^/  launch /'
sleep 5
front() { ash dumpsys activity activities | grep -m1 -E 'topResumedActivity|mResumedActivity'; }
PIDS=$(ash pidof "$PKG")
[ -n "$PIDS" ] || fail "the app isn't running 5 s after launch"
front | grep -q "$PKG" || fail "the app isn't in front 5 s after launch ($(front | sed 's/^ *//'))"
a exec-out screencap -p > "$OUT/home.png" 2>/dev/null && note "screenshot: $OUT/home.png"

if [ -n "$HOST" ]; then
  enc() { python3 -c 'import sys,urllib.parse;print(urllib.parse.quote(sys.argv[1],safe=""))' "$1"; }
  LINK="nebula://play/$(enc "$HOST")/$(enc "$APP")${MODE:+?display=$MODE}"
  echo "streaming: $LINK for $SECS s"
  a shell am start -W -a android.intent.action.VIEW -d "'$LINK'" "$PKG" > "$OUT/stream-start.txt" 2>&1
  sleep "$SECS"
  p=$(ash pidof "$PKG"); PIDS="$PIDS $p"
  [ -n "$p" ] || fail "the app died during the stream"
  a exec-out screencap -p > "$OUT/stream.png" 2>/dev/null && note "screenshot: $OUT/stream.png"
fi

a logcat -d -v threadtime -T "'$SINCE'" > "$OUT/logcat.txt" 2>&1
if [ "$KEEP" = 0 ]; then a shell am force-stop "$PKG"; fi

# Crashes during the run (before the force-stop above, which isn't one).
PIDRE=$(tr -s ' ' '\n' <<< "$PIDS" | grep . | paste -sd'|')
grep -E "Process: $PKG, PID|ANR in $PKG|>>> $PKG <<<|Process $PKG \(pid [0-9]+\) has died${PIDRE:+|Fatal signal .* pid ($PIDRE) }" "$OUT/logcat.txt" > "$OUT/crash-lines.txt"
if [ -s "$OUT/crash-lines.txt" ]; then
  fail "crash lines in logcat ($OUT/crash-lines.txt):"
  head -5 "$OUT/crash-lines.txt" | sed 's/^/        /'
fi
if [ "${SDK:-0}" -ge 30 ]; then
  # New exit records: crash 4, native crash 5, ANR 6, init failure 7, excessive resources 9, low memory 3.
  comm -13 <(sort <<< "$BEFORE") <(exit_records | sort) > "$OUT/exit-info-new.txt"
  bad=$(grep -E 'reason=(3|4|5|6|7|9) ' "$OUT/exit-info-new.txt")
  [ -n "$bad" ] && fail "system exit records: $(sed 's/  */ /g' <<< "$bad" | head -3)"
fi
if [ -n "$HOST" ]; then
  grep -E "NebulaDiag.*connect: " "$OUT/logcat.txt" > "$OUT/connect.txt"
  if grep -q "connect: failed" "$OUT/connect.txt"; then
    fail "stream failed: $(grep -m1 -o 'connect: failed.*' "$OUT/connect.txt")"
  elif grep -q "connect: connected" "$OUT/connect.txt"; then
    note "stream connected and ran $SECS s"
  else
    fail "the stream never reached connected (see $OUT/connect.txt, $OUT/stream-start.txt)"
  fi
fi
finish
