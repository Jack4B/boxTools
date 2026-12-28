#!/usr/bin/env bash
# Udostępnia pilota Wi-Fi z emulatora na komputerze: scripts/remote-ports.sh <seryjny TV> <port pilota> <port parowania>
# Usługa pilota odrzuca połączenia z adresów samego TV, a z takich przychodzą te przekazane przez ADB. Dlatego idą
# przez sieć emulatora.
set -euo pipefail
address=$(adb -s "$1" shell ip -o -4 addr | tr -d '\r' | awk '$2 != "lo" {split($4, a, "/"); print $2, a[1]; exit}')
echo "Sieć TV: $address"
# Usługa po pierwszym starcie długo tworzy certyfikat. Android TV 9 w ogóle jej nie ma.
if adb -s "$1" shell pm list packages | grep -q com.google.android.tv.remote.service; then
  for i in $(seq 1 60); do
    [ "$(adb -s "$1" shell ss -ltn 2>/dev/null | grep -c ':646[67] ')" -ge 2 ] && break
    [ "$i" = 60 ] && { echo "::error::Usługa pilota na TV nie wstała"; exit 1; }
    sleep 2
  done
fi
for pair in "$2 6466" "$3 6467"; do
  read -r host guest <<<"$pair"
  if [[ "$address" == wlan0* ]]; then
    # Symulowane Wi-Fi ma w emulatorze osobną sieć, dostępną tylko z monitora QEMU
    # (opcje -qemu -monitor telnet:127.0.0.1:4444,server,nowait).
    python3 - "$host" "${address#wlan0 }" "$guest" <<'KONIEC'
import re, socket, sys, time
host, address, guest = sys.argv[1:]
with socket.create_connection(("127.0.0.1", 4444), 10) as monitor:
    def ask(command):
        monitor.sendall(command.encode() + b"\n")
        time.sleep(1)
        return monitor.recv(65536).decode(errors="replace").split("\n", 1)[-1]
    time.sleep(1)
    monitor.recv(65536)
    print(ask(f"hostfwd_add virtio-wifi tcp:127.0.0.1:{host}-{address}:{guest}"))
    state = ask("info usernet")
    print(state)
    sys.exit(not re.search(rf"HOST_FORWARD.*\b{host}\b", state))
KONIEC
  else
    answer=$(adb -s "$1" emu redir add "tcp:$host:$guest" | tr -d '\r')
    echo "tcp:$host:$guest $answer"
    [[ "$answer" == *OK* ]]
  fi
done
