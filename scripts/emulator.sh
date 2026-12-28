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
# Pobieranie bywa ucięte („unknown archive”), a wtedy wystarczy je powtórzyć.
for attempt in 1 2 3; do
  sdkmanager --install emulator platform-tools "$image" >/dev/null && break
  [ "$attempt" = 3 ] && { echo "::error::Nie udało się pobrać emulatora"; exit 1; }
  sleep 10
done
adb start-server
echo no | avdmanager create avd --force --name "$name" --package "$image" --device "$device"
# Domyślna partycja danych jest tak mała, że Android 17 odmawia instalacji aplikacji.
config="$ANDROID_AVD_HOME/$name.avd/config.ini"
sed -i '/^disk.dataPartition.size/d' "$config"
echo "disk.dataPartition.size=6G" >>"$config"
options=("$@")
launch() {
  nohup emulator -avd "$name" -port "$port" -no-window -no-audio -no-boot-anim -no-snapshot -no-metrics -gpu swiftshader_indirect -memory 3072 "${options[@]}" >>"$log" 2>&1 &
  pid=$!
}
launch

booted() {
  for i in $(seq 1 150); do
    [ "$(timeout 10 adb -s "$serial" shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = 1 ] && return
    # Połączenie z samego początku startu bywa odrzucone, bo system nie wczytał jeszcze zatwierdzonych kluczy.
    [ $((i % 5)) = 0 ] && timeout 10 adb reconnect offline >/dev/null 2>&1
    sleep 2
  done
  echo "::error::Emulator $name nie wstał po ponownym uruchomieniu"; adb devices; tail -40 "$log"; exit 1
}

restart() {
  if [ "$sdk" -ge 29 ]; then
    adb -s "$serial" reboot
    timeout 60 adb -s "$serial" wait-for-disconnect || true
  else
    # Ten emulator nie wstaje po poleceniu reboot, więc wyłączamy go i uruchamiamy od nowa z tymi samymi danymi.
    adb -s "$serial" shell sync
    adb -s "$serial" emu kill || true
    for _ in $(seq 1 30); do kill -0 "$pid" 2>/dev/null || break; sleep 1; done
    kill -9 "$pid" 2>/dev/null || true
    sleep 3
    launch
  fi
  booted
}

# Obrazy z rootem nie pytają o zgodę na debugowanie, a prawdziwe urządzenia tak. System czyta to ustawienie tylko
# przy starcie, więc wpisujemy je do obrazu (potrzebna opcja -writable-system).
ask_for_consent() {
  sdk=$(adb -s "$serial" shell getprop ro.build.version.sdk | tr -d '\r')
  adb -s "$serial" root; timeout 60 adb -s "$serial" wait-for-device
  if [ "$sdk" -ge 29 ]; then
    adb -s "$serial" shell avbctl disable-verification
    restart
    adb -s "$serial" root; timeout 60 adb -s "$serial" wait-for-device
  fi
  adb -s "$serial" remount
  adb -s "$serial" shell 'files=$(find /system/build.prop /system/etc /system/system_ext /system_ext /vendor/ /system/product /product/ /odm/ \( -name "*.prop" -o -name "*.rc" -o -name prop.default \) -type f 2>/dev/null | sort -u | xargs grep -ls "ro.adb.secure")
    echo "ro.adb.secure jest w: $files"; grep -s "ro.adb.secure" $files
    for f in $files; do sed -i -e "s/ro.adb.secure=0/ro.adb.secure=1/" -e "s/setprop ro.adb.secure .*/setprop ro.adb.secure 1/" $f; restorecon $f; done
    grep -qs "^ro.adb.secure=1" $files || echo "ro.adb.secure=1" >> /system/build.prop
    sync; echo "Po zmianie:"; grep -s "ro.adb.secure" $files /system/build.prop; true'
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
      # Android 9 zamyka okno zgody, gdy nie ma kabla USB, chyba że ADB działa przez sieć, jak na boxach.
      if [ "$name" = tv ]; then adb -s "$serial" shell "su 0 setprop service.adb.tcp.port 5555"; fi
    fi
    exit 0
  fi
  sleep 2
done
echo "::error::Emulator $name nie wystartował na czas"; adb devices; tail -50 "$log"; exit 1
