#!/usr/bin/env bash
# Tymczasowy.
export PATH="$ANDROID_HOME/platform-tools:$PATH"; A="adb -s emulator-5554"; mkdir -p proba
stan() { echo "== $1"; $A shell 'ip addr; ip route show table all | head -40'; $A shell dumpsys ethernet; $A shell dumpsys connectivity | head -60; }
stan start
scripts/remote-ports.sh emulator-5554 16466 16467
sonda() { echo "-- sonda $1"; echo | timeout 6 openssl s_client -connect 127.0.0.1:16467 2>&1 | grep -E 'alert|subject|eof|Protocol' | head -3; }
sonda start
$A shell 'cmd connectivity airplane-mode enable; sleep 3; cmd connectivity airplane-mode disable; sleep 10'; stan samolot; sonda samolot
$A shell 'svc wifi disable; sleep 12'; stan bez-wifi; sonda bez-wifi
$A shell dumpsys network_stack | tail -80
$A logcat -d > proba/logcat.txt
true
