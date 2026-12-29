#!/usr/bin/env python3
"""Szuka w gotowym APK funkcji java.* nowszych niż najstarszy obsługiwany Android.

Lint nie sprawdza tego w modułach JVM (:core:adb i podobne), a błąd widać dopiero na starym urządzeniu.
Użycie: scripts/check-api.py <plik.apk> <minSdk>
"""
import os
import pathlib
import re
import subprocess
import sys
import tempfile
import xml.etree.ElementTree as ET
import zipfile

apk, minimum = sys.argv[1], int(sys.argv[2])
sdk = pathlib.Path(os.environ.get("ANDROID_HOME") or "/opt/android-sdk")


def newest(folder, inside=""):
    found = [p for p in (sdk / folder).iterdir() if (p / inside).exists()]
    return max(found, key=lambda p: [int(n) for n in re.findall(r"\d+", p.name)])


# kotlinx.coroutines sprawdza przed użyciem, czy ta klasa istnieje.
GUARDED = {"java/lang/ClassValue"}
levels, parents = {}, {}
for item in ET.parse(newest("platforms", "data/api-versions.xml") / "data/api-versions.xml").getroot().iter("class"):
    since = int(float(item.get("since") or 1))
    levels[item.get("name")] = {"": since} | {m.get("name"): int(float(m.get("since") or since)) for m in item if m.tag in ("method", "field")}
    parents[item.get("name")] = [m.get("name") for m in item if m.tag in ("extends", "implements")]


def level(owner, member):
    if owner not in levels:
        return None
    options = [levels[owner][member]] if member in levels[owner] else []
    options += [found for parent in parents[owner] if (found := level(parent, member))]
    return max(levels[owner][""], min(options)) if options else None


uses = {}
with zipfile.ZipFile(apk) as archive, tempfile.TemporaryDirectory() as folder:
    for name in filter(re.compile(r"classes\d*\.dex").fullmatch, archive.namelist()):
        dump = subprocess.run([newest("build-tools", "dexdump") / "dexdump", "-d", archive.extract(name, folder)], capture_output=True, check=True)
        method = ""
        for line in dump.stdout.decode(errors="replace").splitlines():
            if start := re.search(r"\|\[[0-9a-f]+\] (\S+?):\(", line):
                method = start[1]
            elif use := re.search(r" L(javax?/[^;]+);\.([^:]+):(\S+) // (method|field)", line):
                uses.setdefault((use[1], use[2] + use[3] if use[4] == "method" else use[2]), method)

if len(uses) < 50:
    sys.exit(f"::error::Za mało odwołań w {apk}, sprawdzenie nic nie znaczy")
new = [(owner, member, api, where) for (owner, member), where in uses.items() if owner not in GUARDED and (api := level(owner, member) or 0) > minimum]
for owner, member, api, where in new:
    print(f"::error::{owner}.{member} jest od API {api}, a aplikacja działa od {minimum}. Używa tego {where}")
print(f"{os.path.basename(apk)}: {len(uses)} odwołań, za nowych {len(new)}")
sys.exit(bool(new))
