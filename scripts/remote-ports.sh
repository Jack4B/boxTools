#!/usr/bin/env bash
# Udostępnia pilota Wi-Fi z emulatora na komputerze: scripts/remote-ports.sh <seryjny TV> <port pilota> <port parowania>
# Usługa pilota odrzuca połączenia z adresów samego TV, a z takich przychodzą te przekazane przez ADB. Dlatego idą
# przez sieć emulatora. Ta trafia pod 10.0.2.15, więc TV nie może używać symulowanego Wi-Fi (opcja -feature -Wifi).
set -euo pipefail
for pair in "$2:6466" "$3:6467"; do
  answer=$(adb -s "$1" emu redir add "tcp:$pair" | tr -d '\r')
  echo "tcp:$pair $answer"
  [[ "$answer" == *OK* ]] || exit 1
done
