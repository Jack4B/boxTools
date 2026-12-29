#!/usr/bin/env bash
# Strażnik na prawdziwym Androidzie: zgoda na TV, wyłączenie pakietu i to samo po restarcie, już bez telefonu.
# Użycie: scripts/guard.sh <numer seryjny emulatora>
set -euo pipefail
serial=$1 guard=io.github.jack4b.leelboxpilot.guard target=com.example.probe
tv() { timeout 60 adb -s "$serial" shell "$@" | tr -d '\r'; }
is_off() { tv "pm list packages -d --user 0" | grep -qx "package:$target"; }
seen() { tv "settings get global kanapilot_guard_seen"; }
fail() {
  echo "::error::$1"
  tv "dumpsys window | grep -E 'mCurrentFocus|mFocusedApp'; settings get global kanapilot_guard; getprop | grep -i adb; netstat -ltn; dumpsys jobscheduler | grep -A12 $guard | head -60; logcat -d | grep -iE 'leelboxpilot.guard|AdbDebugging|AndroidRuntime: ' | tail -40" || true
  exit 1
}
wait_off() { for _ in $(seq 1 "$1"); do is_off && return 0; sleep 2; done; return 1; }

# Boxy trzymają port 5555 na stałe, a emulator tylko do restartu.
tv "su 0 setprop persist.adb.tcp.port 5555"
adb -s "$serial" install -r tv-guard/build/outputs/apk/release/tv-guard-release.apk
tv "input keyevent 224; wm dismiss-keyguard; pm enable --user 0 $target; settings put global kanapilot_guard $target; settings delete global kanapilot_guard_seen"

# Układ okna zgody zależy od wersji, więc próbujemy kolejnych dróg do „Zawsze zezwalaj” i „Zezwól”.
for keys in "23 20 21 23" "23 20 22 23" "20 23 20 23" "20 23 20 22 23" "61 62 61 61 62" "61 62 61 62"; do
  tv "am force-stop $guard; am start -n $guard/.Main"
  for _ in $(seq 1 20); do tv "dumpsys window | grep mCurrentFocus" | grep -q UsbDebugging && break; sleep 1; done
  sleep 2
  for key in $keys; do tv "input keyevent $key"; sleep 1; done
  sleep 5
  if tv "logcat -d -b crash" | grep -q "Process: $guard"; then tv "logcat -d -b crash" | tail -40; fail "Strażnik się zamknął"; fi
  # Drugie pytanie znaczy, że klawisze nie zaznaczyły „Zawsze zezwalaj”.
  if [ "$(seen)" != null ] && ! tv "dumpsys window | grep mCurrentFocus" | grep -q UsbDebugging; then approved=1; break; fi
  adb -s "$serial" exec-out screencap -p > "emulator-zgoda-${keys// /-}.png" || true
  tv "input keyevent 4"
done
[ -n "${approved:-}" ] || fail "Nie udało się zatwierdzić strażnika"
wait_off 5 || fail "Strażnik nie wyłączył pakietu"
echo "OK  strażnik wyłączył pakiet po zgodzie na TV"
adb -s "$serial" exec-out screencap -p > emulator-straznik.png || true

# Pakiet wraca, a TV startuje od nowa. Nikt niczego nie dotyka.
tv "settings delete global kanapilot_guard_seen; pm enable --user 0 $target; sync"
if is_off; then fail "Pakiet nie wrócił przed restartem"; fi
adb -s "$serial" reboot
timeout 60 adb -s "$serial" wait-for-disconnect || true
for i in $(seq 1 150); do
  [ "$(tv getprop sys.boot_completed 2>/dev/null || true)" = 1 ] && break
  [ $((i % 5)) = 0 ] && timeout 10 adb reconnect offline >/dev/null 2>&1 || true
  sleep 2
done
wait_off 90 || fail "Po restarcie strażnik nie wyłączył pakietu"
[ "$(seen)" != null ] || fail "Strażnik nie zapisał sprawdzenia"
echo "OK  strażnik sam wyłączył pakiet po restarcie"

tv "settings delete global kanapilot_guard; settings delete global kanapilot_guard_seen; pm uninstall $guard; pm enable --user 0 $target"
