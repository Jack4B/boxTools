#!/usr/bin/env bash
# Tymczasowy.
export PATH="$ANDROID_HOME/platform-tools:$PATH"; A="adb -s emulator-5554"; mkdir -p proba
export ADB_BINARY="$ANDROID_HOME/platform-tools/adb"
scripts/remote-ports.sh emulator-5554 16466 16467; echo "kod $?"
$A shell "cat /data/local/tmp/ethernet.txt; ip -o -4 addr"
$A shell "ping -c 2 10.0.2.2; ip neigh"
for p in 16466 16467; do echo "-- $p"; echo | timeout 8 openssl s_client -connect 127.0.0.1:$p 2>&1 | grep -aE 'alert|subject|eof|Protocol|errno|refused' | head -4; done
WIFI_REMOTE_PORT=16466 WIFI_PAIRING_PORT=16467 ./gradlew :core:remote:test --rerun --continue
$A logcat -d > proba/logcat.txt
