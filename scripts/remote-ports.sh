#!/usr/bin/env bash
# Udostępnia pilota Wi-Fi z emulatora na komputerze: scripts/remote-ports.sh <seryjny TV> <port pilota> <port parowania>
# Usługa pilota odrzuca połączenia z adresów samego TV, a z takich przychodzą te przekazane przez ADB. Dlatego idą
# przez sieć emulatora. Ta trafia pod 10.0.2.15, więc TV nie może używać symulowanego Wi-Fi (opcja -feature -Wifi,-VirtioWifi).
set -euo pipefail
# Usługa po pierwszym starcie długo tworzy certyfikat. Android TV 9 w ogóle jej nie ma.
if adb -s "$1" shell pm list packages | grep -q com.google.android.tv.remote.service; then
  for i in $(seq 1 60); do
    [ "$(adb -s "$1" shell ss -ltn | grep -c ':646[67] ')" -ge 2 ] && break
    [ "$i" = 60 ] && { echo "::error::Usługa pilota na TV nie wstała"; exit 1; }
    sleep 2
  done
fi
for pair in "$2:6466" "$3:6467"; do
  answer=$(adb -s "$1" emu redir add "tcp:$pair" | tr -d '\r')
  echo "tcp:$pair $answer"
  [[ "$answer" == *OK* ]] || exit 1
done
