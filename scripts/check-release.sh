#!/usr/bin/env bash
# Sprawdza, czy R8 zostawił konstruktory klas, które biblioteki tworzą przez refleksję.
set -euo pipefail
seeds="$(dirname "$0")/../app/build/outputs/mapping/release/seeds.txt"
status=0
for class in androidx.work.impl.WorkDatabase_Impl androidx.work.OverwritingInputMerger io.github.jack4b.leelboxpilot.system.SendKey io.github.jack4b.leelboxpilot.PhoneShellService; do
  if grep -qF "$class: ${class##*.}()" "$seeds"; then echo "OK    $class"; else echo "::error::R8 usunął konstruktor $class"; status=1; fi
done
exit $status
