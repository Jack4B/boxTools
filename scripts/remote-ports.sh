#!/usr/bin/env bash
# Udostępnia pilota Wi-Fi z emulatora na komputerze: scripts/remote-ports.sh <seryjny TV> <port pilota> <port parowania>
# Usługa pilota odrzuca połączenia z 127.0.0.1, a tak przychodzą te przekazane przez ADB. Dlatego na TV działa
# przekaźnik, który łączy się z adresem sieciowym samego TV.
set -euo pipefail
serial=$1
address=$(adb -s "$serial" shell 'ip -o -4 addr' | tr -d '\r' | awk '$2 != "lo" {split($4, a, "/"); print a[1]; exit}')
relay() {
  adb -s "$serial" shell "nohup toybox nc -p $2 -L toybox nc $address $1 >/dev/null 2>&1 </dev/null &"
  adb -s "$serial" forward "tcp:$3" "tcp:$2"
}
relay 6466 17466 "$2"
relay 6467 17467 "$3"
sleep 1
