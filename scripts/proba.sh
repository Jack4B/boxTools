#!/usr/bin/env bash
# Tymczasowy.
export PATH="$ANDROID_HOME/platform-tools:$PATH"; A="adb -s emulator-5554"; mkdir -p proba
export ADB_BINARY="$ANDROID_HOME/platform-tools/adb"
$A forward tcp:16466 tcp:6466; $A forward tcp:16467 tcp:6467
$A emu redir add tcp:26466:6466; $A emu redir add tcp:26467:6467
$A shell 'dumpsys package com.google.android.tv.remote.service | grep -E "versionName|granted=" | head -40'
openssl req -x509 -newkey rsa:2048 -nodes -keyout k.pem -out c.pem -days 3650 -subj /CN=test 2>/dev/null
for p in 16466 26466; do echo "== openssl $p"; echo | timeout 10 openssl s_client -connect 127.0.0.1:$p -cert c.pem -key k.pem 2>&1 | grep -vE '^[A-Za-z0-9+/=]{60,}$' | head -50; done
$A logcat -d > proba/przed.txt
WIFI_REMOTE_PORT=16466 WIFI_PAIRING_PORT=16467 ./gradlew :core:remote:test --rerun --continue > proba/forward.txt 2>&1
mkdir -p proba/forward; cp -r core/remote/build/reports/tests proba/forward/; $A logcat -d > proba/po-forward.txt
WIFI_REMOTE_PORT=26466 WIFI_PAIRING_PORT=26467 ./gradlew :core:remote:test --rerun --continue > proba/redir.txt 2>&1
mkdir -p proba/redir; cp -r core/remote/build/reports/tests proba/redir/; $A logcat -d > proba/po-redir.txt
for p in 16466 26466; do echo "== openssl $p"; echo | timeout 10 openssl s_client -connect 127.0.0.1:$p -cert c.pem -key k.pem 2>&1 | grep -vE '^[A-Za-z0-9+/=]{60,}$' | head -50; done
grep -E "FAILED|BUILD|tests completed" proba/*.txt
