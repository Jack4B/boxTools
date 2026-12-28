#!/usr/bin/env bash
# Tymczasowy: czy okno wyłączania i zamykanie okien naraz wywracają system.
export PATH="$ANDROID_HOME/platform-tools:$PATH"; S="adb -s emulator-5554 shell"
$S 'pm list packages | grep -i tv.remote; dumpsys package com.google.android.tv.remote.service | grep versionName; ss -ltn 2>/dev/null | head -20; dumpsys bluetooth_manager | head -5; pm list features | grep -i blue'
$S 'dumpsys window policy | grep -i "PowerBehavior"; dumpsys window policy | grep -i "SleepBehavior"'
$S 'dumpsys power | grep -m2 -i wakeful; input keyevent 223; sleep 2; dumpsys power | grep -m1 -i wakeful; input keyevent 224; sleep 2; dumpsys power | grep -m1 -i wakeful'
before=$($S pidof system_server)
for i in 1 2 3 4 5 6; do
  $S '(for i in $(seq 1 60); do cmd activity broadcast -a android.intent.action.CLOSE_SYSTEM_DIALOGS >/dev/null 2>&1; done) & sleep 0.3; input keyevent --longpress 26; sleep 1; input keyevent 3; input keyevent --longpress 26; wait; dumpsys window | grep mCurrentFocus; input keyevent 4'
done
sleep 5
echo "system_server: $before -> $($S pidof system_server)"
$S 'dumpsys dropbox --print system_server_crash | tail -40'
