#!/usr/bin/env bash
# Tworzy i uruchamia emulator: scripts/emulator.sh <nazwa> <obraz systemu> <profil urządzenia> <port konsoli>
set -euo pipefail
name=$1 image=$2 device=$3 port=$4
export PATH="$ANDROID_HOME/cmdline-tools/latest/bin:$ANDROID_HOME/platform-tools:$ANDROID_HOME/emulator:$PATH"
(yes || true) | sdkmanager --licenses >/dev/null 2>&1 || true
sdkmanager --install emulator platform-tools "$image" >/dev/null
adb start-server
echo no | avdmanager create avd --force --name "$name" --package "$image" --device "$device"
nohup emulator -avd "$name" -port "$port" -no-window -no-audio -no-boot-anim -no-snapshot -no-metrics -gpu swiftshader_indirect -memory 3072 >"emulator-$name.log" 2>&1 &
timeout 420 adb -s "emulator-$port" wait-for-device
timeout 420 bash -c "until [ \"\$(adb -s emulator-$port shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')\" = 1 ]; do sleep 2; done"
adb -s "emulator-$port" shell input keyevent 224
adb -s "emulator-$port" shell getprop ro.build.fingerprint
