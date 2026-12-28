#!/usr/bin/env python3
"""Pełna ścieżka na dwóch emulatorach: telefon z wydaniem po R8 steruje przystawką z Google TV.

Użycie: scripts/e2e.py <seryjny telefonu> <seryjny TV>. Zrzuty trafiają do katalogu e2e/.
"""
import pathlib
import re
import subprocess
import sys
import time
import xml.etree.ElementTree as ET

PHONE, TV = sys.argv[1:3]
APP = "io.github.jack4b.leelboxpilot"
OUT = pathlib.Path("e2e")
OUT.mkdir(exist_ok=True)
step = 0


def adb(serial, *args, binary=False):
    result = subprocess.run(["adb", "-s", serial, *args], capture_output=True, timeout=60)
    return result.stdout if binary else result.stdout.decode(errors="replace").strip()


def shell(serial, command):
    return adb(serial, "shell", command)


def shot(name):
    global step
    step += 1
    for who, serial in (("telefon", PHONE), ("tv", TV)):
        (OUT / f"{step:02d}-{name}-{who}.png").write_bytes(adb(serial, "exec-out", "screencap", "-p", binary=True))


def nodes(serial):
    raw = shell(serial, "uiautomator dump /data/local/tmp/ui.xml >/dev/null 2>&1; cat /data/local/tmp/ui.xml; rm -f /data/local/tmp/ui.xml")
    try:
        return list(ET.fromstring(raw[raw.index("<?xml"):]).iter("node"))
    except (ValueError, ET.ParseError):
        return []


def find(serial, pattern, kind=None):
    for node in nodes(serial):
        if kind and node.get("class") != kind:
            continue
        if any(re.fullmatch(pattern, node.get(key) or "") for key in ("text", "content-desc")):
            left, top, right, bottom = map(int, re.findall(r"\d+", node.get("bounds")))
            if right > left and bottom > top:
                return (left + right) // 2, (top + bottom) // 2
    return None


def wait(what, check, seconds=30):
    end = time.time() + seconds
    while time.time() < end:
        value = check()
        if value:
            return value
        time.sleep(0.5)
    shot("blad")
    visible = [n.get("text") or n.get("content-desc") for n in nodes(PHONE)]
    sys.exit(f"BŁĄD: {what}\nNa telefonie: {[v for v in visible if v]}")


def tap(pattern, seconds=30, scroll=False, serial=PHONE):
    def look():
        spot = find(serial, pattern)
        if not spot and scroll:
            shell(serial, "input swipe 540 1700 540 900 300")
        return spot
    x, y = wait(f"nie ma „{pattern}”", look, seconds)
    shell(serial, f"input tap {x} {y}")


def see(pattern, seconds=30):
    wait(f"nie widać „{pattern}”", lambda: find(PHONE, pattern), seconds)


def ok(text):
    crash = shell(PHONE, "logcat -d -b crash")
    if APP in crash:
        sys.exit(f"AWARIA aplikacji przed „{text}”\n{crash[-4000:]}")
    print("OK  ", text, flush=True)


def approve_on_tv():
    """Potwierdza na TV pytanie o debugowanie, tak jak zrobiłby to właściciel."""
    if "UsbDebugging" not in shell(TV, "dumpsys window | grep mCurrentFocus"):
        return False
    always = find(TV, "(?i)always allow.*")
    if always:
        shell(TV, "input tap %d %d" % always)
    allow = find(TV, "(?i)(allow|ok)")
    if allow:
        shot("pytanie-na-tv")
        shell(TV, "input tap %d %d" % allow)
    return bool(allow)


def probe():
    return shell(TV, "logcat -d -s Probe:I -v raw")


# Przystawka: aplikacja testowa na wierzchu, opcje programisty wyłączone jak w Leelbox L1.
shell(TV, "settings put global development_settings_enabled 0")
shell(TV, "am start -W -n com.example.probe/.Main")

shell(PHONE, f"logcat -c; logcat -b crash -c; am start -W -n {APP}/.MainActivity")
see("Get started", 60)
shot("powitanie")
tap("Get started")
for _ in range(20):
    spot = find(PHONE, "Allow|While using the app")
    if spot:
        shell(PHONE, "input tap %d %d" % spot)
    elif find(PHONE, "Enter the box address"):
        break
    time.sleep(0.5)
see("Enter the box address")
ok("ekran powitalny i uprawnienia")

x, y = wait("nie ma pola adresu", lambda: find(PHONE, ".*", "android.widget.EditText"))
shell(PHONE, f"input tap {x} {y}")
shell(PHONE, "input text 10.0.2.2")
shot("adres")
tap("Connect")
asked = False
end = time.time() + 90
while time.time() < end and not find(PHONE, "Remote"):
    asked = approve_on_tv() or asked
    time.sleep(0.5)
see("Remote")
shot("pulpit")
ok("połączenie przez adres IP" + (", klucz zatwierdzony na TV" if asked else ", TV nie pytał o zgodę"))

tap("Remote")
see("D-pad")
shell(TV, "logcat -c; am start -W --activity-clear-task -n com.example.probe/.Main --ez button true")
wait("przycisk na TV nie jest gotowy", lambda: "FOCUS true" in probe())
tap("OK")
wait("klawisz OK nie kliknął przycisku na TV", lambda: re.search("^CLICK$", probe(), re.M))
shot("pilot")
ok("klawisz OK")
shell(TV, "logcat -c; am start -W --activity-clear-task -n com.example.probe/.Main")
wait("pole tekstowe na TV nie jest gotowe", lambda: "FOCUS true" in probe())

tap("Keyboard")
x, y = wait("nie ma pola tekstowego", lambda: find(PHONE, ".*", "android.widget.EditText"))
shell(PHONE, f"input tap {x} {y}")
shell(PHONE, "input text Leelbox%sL1")
wait("tekst nie dotarł na TV", lambda: "TEXT[Leelbox L1]" in probe())
shell(PHONE, "input keyevent 67 67")
wait("kasowanie nie dotarło na TV", lambda: "TEXT[Leelbox ]" in probe())
shot("klawiatura")
ok("pisanie na żywo i kasowanie")
shell(PHONE, "input keyevent 4")

tap("Show TV screen", 10)
time.sleep(8)
shot("podglad")
ok("podgląd ekranu")

tap("Tools")
tap("System", scroll=True)
tap("Enable developer options", scroll=True)
wait("opcje programisty nie włączyły się", lambda: shell(TV, "settings get global development_settings_enabled") == "1")
shot("opcje-programisty")
ok("opcje programisty")
shell(PHONE, "input keyevent 4")

for tool in ("Debloat", "QA console", "Macros", "Backup", "Memory and processes", "Network", "Picture and codecs"):
    tap("Tools")
    shell(PHONE, "input swipe 540 900 540 1900 200")
    tap(re.escape(tool), scroll=True)
    time.sleep(4)
    shot(tool.lower().replace(" ", "-"))
    ok(f"ekran {tool}")
    shell(PHONE, "input keyevent 4")
    time.sleep(1)

for tab in ("Apps", "Files", "Dashboard"):
    tap(tab)
    time.sleep(4)
    shot(tab.lower())
    ok(f"ekran {tab}")
print("Wszystko działa.")
