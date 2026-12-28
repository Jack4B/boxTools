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

booted() {
  timeout 180 adb -s "$serial" wait-for-device
  for _ in $(seq 1 120); do
    [ "$(timeout 10 adb -s "$serial" shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = 1 ] && return
    sleep 2
  done
  echo "::error::Emulator $name nie wstał po ponownym uruchomieniu"; exit 1
}

restart() {
  adb -s "$serial" reboot
  timeout 60 adb -s "$serial" wait-for-disconnect || true
  booted
}

# Obrazy z rootem nie pytają o zgodę na debugowanie, a prawdziwe urządzenia tak. System czyta to ustawienie tylko
# przy starcie, więc wpisujemy je do obrazu (potrzebna opcja -writable-system).
ask_for_consent() {
  adb -s "$serial" root; timeout 60 adb -s "$serial" wait-for-device
  if [ "$(adb -s "$serial" shell getprop ro.build.version.sdk | tr -d '\r')" -ge 29 ]; then
    adb -s "$serial" shell avbctl disable-verification
    restart
    adb -s "$serial" root; timeout 60 adb -s "$serial" wait-for-device
  fi
  adb -s "$serial" remount
  adb -s "$serial" shell 'files=$(grep -ls "^ro.adb.secure=" /system/build.prop /system/etc/prop.default /vendor/build.prop /vendor/default.prop /product/build.prop /product/etc/build.prop)
    echo "ro.adb.secure jest w: $files"
    for f in $files; do sed -i "s/^ro.adb.secure=.*/ro.adb.secure=1/" $f; done
    [ -n "$files" ] || echo "ro.adb.secure=1" >> /system/build.prop
    sync; grep -s "^ro.adb.secure=" $files /system/build.prop'
  restart
  echo "Pytanie o zgodę: $(adb -s "$serial" shell getprop ro.adb.secure)"
}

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
    # Emulator sam tworzy plik zatwierdzonych kluczy: jako root (Android 12 nie może wtedy dopisać następnego) i bez znaku
    # końca wiersza (następny trafia do tej samej linii). Na prawdziwym urządzeniu plik tworzy system, tak jak poniżej.
    # Obrazy Google TV nie mają roota i tam zostaje, jak było.
    keys=/data/misc/adb/adb_keys
    if adb -s "$serial" shell 'su 0 id' >/dev/null 2>&1; then
      adb -s "$serial" shell "su 0 sh -c 'ls -lZ $keys; wc -lc $keys; [ \$(tail -c 1 $keys | wc -l) = 1 ] || echo >> $keys; chown system:shell $keys; chmod 640 $keys; restorecon $keys; ls -lZ $keys; wc -lc $keys'"
      if [ "$name" = tv ] && [ "$(adb -s "$serial" shell getprop ro.adb.secure | tr -d '\r')" != 1 ]; then
        if [ -n "${secured:-}" ]; then echo "::error::Emulator $name nadal nie pyta o zgodę na debugowanie"; exit 1; fi
        ask_for_consent
        secured=1
        continue
      fi
    fi
    exit 0
  fi
  sleep 2
done
echo "::error::Emulator $name nie wystartował na czas"; adb devices; tail -50 "$log"; exit 1
