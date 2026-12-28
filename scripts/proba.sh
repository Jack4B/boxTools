#!/usr/bin/env bash
# Tymczasowy.
export PATH="$ANDROID_HOME/platform-tools:$PATH"; A="adb -s emulator-5554"; mkdir -p proba
export ADB_BINARY="$ANDROID_HOME/platform-tools/adb"
monitor() { { sleep 1; for c in "$@"; do echo "$c"; sleep 1; done; } | timeout 15 nc 127.0.0.1 4444 | tr -d '\r' | sed 's/\x1b\[[0-9;]*[A-Za-z]//g'; }
$A shell 'ip -o -4 addr'
monitor "info network" "info usernet" "hostfwd_add tcp:127.0.0.1:16466-10.0.2.16:6466" "hostfwd_add tcp:127.0.0.1:16467-10.0.2.16:6467" "info usernet"
for p in 16466 16467; do echo "-- $p"; echo | timeout 8 openssl s_client -connect 127.0.0.1:$p 2>&1 | grep -E 'alert|subject|eof|Protocol|errno|refused' | head -4; done
WIFI_REMOTE_PORT=16466 WIFI_PAIRING_PORT=16467 ./gradlew :core:remote:test --rerun --continue
$A logcat -d > proba/logcat.txt
