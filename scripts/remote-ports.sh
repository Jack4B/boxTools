#!/usr/bin/env bash
# Udostępnia pilota Wi-Fi z emulatora na komputerze: scripts/remote-ports.sh <seryjny TV> <port pilota> <port parowania>
# Usługa pilota odrzuca połączenia z adresów samego TV, a z takich przychodzą te przekazane przez ADB. Dlatego idą
# przez sieć emulatora.
set -euo pipefail
adb -s "$1" shell pm list packages | grep -q com.google.android.tv.remote.service || { echo "To TV nie ma usługi pilota"; exit 0; }
# Google TV 12 sam nie włącza sieci, przez którą dochodzą połączenia z komputera. Robi to aplikacja testowa.
online() { adb -s "$1" shell ip -o -4 addr | grep -q ' 10\.0\.2\.15/'; }
if ! online "$1"; then
  # Chwila na koniec, bo zamknięcie powłoki przerwałoby proces, zanim się uruchomi.
  adb -s "$1" shell 'export CLASSPATH=$(pm path com.example.probe | cut -d: -f2)
    nohup app_process / com.example.probe.Ethernet >/data/local/tmp/ethernet.txt 2>&1 </dev/null & sleep 3'
  for i in $(seq 1 15); do online "$1" && break; sleep 2; done
  online "$1" || { adb -s "$1" shell 'cat /data/local/tmp/ethernet.txt; ip -o -4 addr'; echo "::error::TV nie ma sieci emulatora"; exit 1; }
fi
# Usługa po pierwszym starcie długo tworzy certyfikat.
for i in $(seq 1 60); do
  [ "$(adb -s "$1" shell ss -ltn 2>/dev/null | grep -c ':646[67] ')" -ge 2 ] && break
  [ "$i" = 60 ] && { echo "::error::Usługa pilota na TV nie wstała"; exit 1; }
  sleep 2
done
for pair in "$2:6466" "$3:6467"; do
  answer=$(adb -s "$1" emu redir add "tcp:$pair" | tr -d '\r')
  echo "tcp:$pair $answer"
  [[ "$answer" == *OK* ]]
done
