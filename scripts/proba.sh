#!/usr/bin/env bash
# Tymczasowy.
export PATH="$ANDROID_HOME/platform-tools:$PATH"; A="adb -s emulator-5554"; mkdir -p proba
export ADB_BINARY="$ANDROID_HOME/platform-tools/adb"
$A shell 'ip -o -4 addr; ip route; toybox nc --help 2>&1 | head -30'
scripts/remote-ports.sh emulator-5554 16466 16467
openssl req -x509 -newkey rsa:2048 -nodes -keyout k.pem -out c.pem -days 3650 -subj /CN=test 2>/dev/null
echo | timeout 10 openssl s_client -connect 127.0.0.1:16466 -cert c.pem -key k.pem 2>&1 | grep -E 'alert|subject|eof|Protocol'
WIFI_REMOTE_PORT=16466 WIFI_PAIRING_PORT=16467 ./gradlew :core:remote:test --rerun --continue
$A logcat -d > proba/logcat.txt
