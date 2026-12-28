#!/usr/bin/env bash
# Tworzy i uruchamia emulator: scripts/emulator.sh <nazwa> <obraz systemu> <profil urządzenia> <port konsoli> [opcje emulatora]
set -euo pipefail
name=$1 image=$2 device=$3 port=$4 serial="emulator-$4" log="emulator-$1.log"
shift 4
export PATH="$ANDROID_HOME/cmdline-tools/latest/bin:$ANDROID_HOME/platform-tools:$ANDROID_HOME/emulator:$PATH"
# Na maszynach GitHuba avdmanager i emulator domyślnie używają różnych katalogów.
export ANDROID_AVD_HOME="$HOME/.android/avd"
mkdir -p "$ANDROID_AVD_HOME"

(yes 2>/dev/null || true) | sdkmanager --licenses >/dev/null 2>&1 || true
sdkmanager --install emulator platform-tools "$image" >/dev/null
adb start-server
echo no | avdmanager create avd --force --name "$name" --package "$image" --device "$device"
# Domyślna partycja danych jest tak mała, że Android 17 odmawia instalacji aplikacji.
config="$ANDROID_AVD_HOME/$name.avd/config.ini"
sed -i '/^disk.dataPartition.size/d' "$config"
echo "disk.dataPartition.size=6G" >>"$config"
nohup emulator -avd "$name" -port "$port" -no-window -no-audio -no-boot-anim -no-snapshot -no-metrics -gpu swiftshader_indirect -memory 3072 "$@" >"$log" 2>&1 &
pid=$!

for _ in $(seq 1 210); do
  if ! kill -0 "$pid" 2>/dev/null; then echo "::error::Emulator $name zakończył się przed startem"; cat "$log"; exit 1; fi
  if grep "Bad feature name" "$log"; then echo "::error::Emulator nie zna podanej funkcji"; exit 1; fi
  # Po awarii grafiki system wstaje drugi raz, a sys.boot_completed zostaje ustawione. Dlatego sprawdzamy też
  # usługi, a do instalacji potrzebna jest zamontowana pamięć.
  if [ "$(timeout 10 adb -s "$serial" shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = 1 ] &&
    timeout 20 adb -s "$serial" shell 'pm path android && touch /sdcard/.gotowe && rm /sdcard/.gotowe && dumpsys window | grep -q mCurrentFocus=Window' >/dev/null 2>&1; then
    adb -s "$serial" shell input keyevent 224
    adb -s "$serial" shell getprop ro.build.fingerprint
    adb -s "$serial" shell df -h /data
    # Emulator zapisuje klucz tego komputera bez znaku końca wiersza. Android dopisuje następny zatwierdzony klucz
    # do tej samej linii, więc nigdy by go nie rozpoznał. Na prawdziwym urządzeniu każda linia kończy się poprawnie.
    keys=/data/misc/adb/adb_keys
    echo "Klucze ADB: $(adb -s "$serial" shell "wc -lc $keys; tail -c 1 $keys | wc -l" 2>&1 | tr '\n' ' ')"
    if [ "$(adb -s "$serial" shell "tail -c 1 $keys | wc -l" 2>/dev/null | tr -d '\r ')" = 0 ]; then
      adb -s "$serial" shell "su 0 sh -c 'echo >> $keys'" || echo "::warning::Nie udało się poprawić pliku kluczy emulatora $name"
      echo "Po poprawce: $(adb -s "$serial" shell "wc -lc $keys" 2>&1)"
    fi
    exit 0
  fi
  sleep 2
done
echo "::error::Emulator $name nie wystartował na czas"; adb devices; tail -50 "$log"; exit 1
