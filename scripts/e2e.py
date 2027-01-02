#!/usr/bin/env python3
"""Pełna ścieżka na dwóch emulatorach: telefon z wydaniem po R8 steruje przystawką z Google TV.

Użycie: scripts/e2e.py <seryjny telefonu> <seryjny TV>. Zrzuty trafiają do katalogu e2e/.
"""
import functools
import hashlib
import http.server
import json
import pathlib
import re
import subprocess
import sys
import threading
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
        found = list(ET.fromstring(raw[raw.index("<?xml"):]).iter("node"))
    except (ValueError, ET.ParseError):
        return []
    texts = {n.get("text"): n for n in found}
    # Przeciążony emulator potrafi przyciąć System UI. Komunikatu o naszej aplikacji nie zamykamy, bo to byłby jej błąd.
    if "System UI isn't responding" in texts and "Wait" in texts:
        left, top, right, bottom = map(int, re.findall(r"\d+", texts["Wait"].get("bounds")))
        print("UWAGA System UI na emulatorze nie odpowiada, wybieram „Wait”", flush=True)
        shell(serial, f"input tap {(left + right) // 2} {(top + bottom) // 2}")
        return []
    return found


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
    seen, up = None, False

    def look():
        nonlocal seen, up
        spot = find(serial, pattern)
        if not spot and scroll:
            # Lista, która już się nie rusza, jest na końcu. Element mógł dojść wyżej po wczytaniu danych.
            now = [n.get("text") for n in nodes(serial)]
            if now == seen:
                up = not up
            seen = now
            shell(serial, "input swipe 540 900 540 1700 300" if up else "input swipe 540 1700 540 900 300")
        return spot
    x, y = wait(f"nie ma „{pattern}”", look, seconds * 3 if scroll else seconds)
    shell(serial, f"input tap {x} {y}")


def see(pattern, seconds=30):
    wait(f"nie widać „{pattern}”", lambda: find(PHONE, pattern), seconds)


def ok(text):
    crash = shell(PHONE, "logcat -d -b crash")
    if APP in crash:
        sys.exit(f"AWARIA aplikacji przed „{text}”\n{crash[-4000:]}")
    print("OK  ", text, flush=True)


def approve_on_tv():
    """Potwierdza na TV pytanie o debugowanie pilotem: zaznacza „Zawsze zezwalaj” i wybiera „Zezwól”.

    uiautomator nie widzi tego okna, więc rozpoznajemy je po aktywności.
    """
    if "UsbDebugging" not in shell(TV, "dumpsys window | grep mCurrentFocus"):
        return False
    time.sleep(2)
    for key in (23, 20, 21, 23):  # W dół podświetla „Cancel”, dopiero w lewo jest „Allow”.
        shot(f"zgoda-na-tv-przed-{key}")
        shell(TV, f"input keyevent {key}")
        time.sleep(1.5)
    return True


def app_keys():
    """Klucze, którymi aplikacja przedstawiła się TV od ostatniego czyszczenia logu."""
    return set(re.findall(r"Received public key: (\S+) (?:kanapilot|leelbox-pilot)@", shell(TV, "logcat -d -s AdbDebuggingManager:D")))


def probe():
    return shell(TV, "logcat -d -s Probe:I -v raw")


failures = []


def step_of(name):
    """Krok niezależny od pozostałych: błąd jest zapisany, a test idzie dalej, żeby jedno uruchomienie pokazało wszystkie."""
    def run(body):
        try:
            body()
            ok(name)
        except SystemExit as error:
            failures.append(name)
            print(f"BŁĄD kroku „{name}”: {error}", flush=True)
            shell(PHONE, f"logcat -b crash -c; am start -W -n {APP}/.MainActivity")
        return body
    return run


def tap_until(pattern, check, what, attempts=5):
    """Podaje, które dotknięcie zadziałało. Drugie i dalsze to usterka emulatora albo aplikacji, więc nie może zniknąć."""
    for attempt in range(1, attempts + 1):
        tap(pattern)
        end = time.time() + 8
        while time.time() < end:
            if check():
                if attempt > 1:
                    print(f"UWAGA „{pattern}” zadziałało dopiero za {attempt}. razem", flush=True)
                return
            time.sleep(0.5)
        shot(f"dotkniecie-{attempt}")
    sys.exit(f"BŁĄD: {what}")


def settle(serial, seconds=180):
    """Po starcie Android długo pracuje w tle i potrafi gubić dotknięcia. Czekamy, aż obciążenie spadnie."""
    end = time.time() + seconds
    while time.time() < end:
        load = float(shell(serial, "cat /proc/loadavg").split()[0])
        cores = int(shell(serial, "nproc"))
        if load < cores * 1.5:
            break
        time.sleep(5)
    print(f"{serial}: obciążenie {load} na {cores} rdzeniach", flush=True)


def field():
    return wait("nie ma pola tekstowego", lambda: find(PHONE, ".*", "android.widget.EditText"))


def open_tools():
    """Zakładka pamięta otwarty ekran, a drugie dotknięcie wraca na jej początek."""
    tap("Tools")
    tap("Tools")
    shell(PHONE, "input swipe 540 900 540 1900 200")


def open_probe(button):
    shell(TV, f"logcat -c; am start -W --activity-clear-task -n com.example.probe/.Main --ez button {str(button).lower()}")
    wait("aplikacja testowa na TV nie jest gotowa", lambda: "FOCUS true" in probe())


settle(TV)
settle(PHONE)
# Opcje programisty wyłączone, tak jak w boxach z okrojonym menu.
shell(TV, "settings put global development_settings_enabled 0")
open_probe(button=False)

shell(PHONE, f"logcat -b crash -c; am start -W -n {APP}/.MainActivity")
see("Get started", 60)
shot("powitanie")
tap_until("Get started", lambda: not find(PHONE, "Get started"), "przycisk na powitaniu nie działa")
for _ in range(20):
    spot = find(PHONE, "Allow|While using the app")
    if spot:
        shot("zgoda")
        shell(PHONE, "input tap %d %d" % spot)
    elif find(PHONE, "Enter the box address"):
        break
    time.sleep(0.5)
see("Enter the box address")
ok("ekran powitalny i uprawnienia")

shell(PHONE, "input tap %d %d" % field())
shell(PHONE, "input text 10.0.2.2")
shot("adres")
tap("Connect")
asked = False
end = time.time() + 90
# Pulpit widać też bez połączenia, więc za dowód służy dopiero odczyt z TV, czyli procent zajętości procesora.
while time.time() < end and not find(PHONE, r"\d+ ?%.*"):
    asked = approve_on_tv() or asked
    time.sleep(0.5)
if not find(PHONE, r"\d+ ?%.*"):
    print("Okno na TV:", shell(TV, "dumpsys window | grep -E 'mCurrentFocus|mFocusedApp'"), flush=True)
see(r"\d+ ?%.*")
shot("pulpit")
KEYS = app_keys()
# Emulator Google TV 12 nie potrafi zapisać zgody (scripts/emulator.sh). Log jest dalej czyszczony, więc sprawdzamy od razu.
FORGETS = "EACCES" in shell(TV, "logcat -d | grep 'Error writing key'")
if asked and len(KEYS) != 1:
    sys.exit(f"BŁĄD: aplikacja pokazała TV {len(KEYS)} kluczy zamiast jednego")
ok("połączenie przez adres IP" + (", klucz zatwierdzony na TV" if asked else ", TV nie pytał o zgodę"))


@step_of("klawisz OK")
def _():
    open_probe(button=True)
    tap("Remote")
    see("D-pad")
    tap("OK")
    wait("klawisz OK nie kliknął przycisku na TV", lambda: re.search("^CLICK$", probe(), re.M))
    shot("pilot")


@step_of("pisanie na żywo i kasowanie")
def _():
    open_probe(button=False)
    tap("Remote")
    tap("Keyboard")
    shell(PHONE, "input tap %d %d" % field())
    shell(PHONE, "input text Pilot%sTV")
    wait("tekst nie dotarł na TV", lambda: "TEXT[Pilot TV]" in probe())
    shell(PHONE, "input keyevent 67 67")
    wait("kasowanie nie dotarło na TV", lambda: "TEXT[Pilot ]" in probe())
    shot("klawiatura")
    shell(PHONE, "input keyevent 4")


@step_of("pilot przez Wi-Fi: parowanie, klawisze i tekst")
def _():
    # Telefon widzi TV jako 10.0.2.2, czyli komputer z emulatorami.
    subprocess.run(["scripts/remote-ports.sh", TV, "6466", "6467"], check=True, timeout=60)
    shell(TV, "input keyevent 224")
    tap("Remote")
    tap("Pair", scroll=True)
    tap("Show code on the TV")
    code = wait("TV nie pokazało kodu", lambda: next((n.get("text") for n in nodes(TV) if re.fullmatch("[0-9A-F]{6}", n.get("text") or "")), None))
    shot("wifi-kod")
    shell(PHONE, "input tap %d %d" % field())
    shell(PHONE, f"input text {code}")
    tap("Pair")
    see("Remote connection: Wi-Fi", 40)
    open_probe(button=True)
    tap("D-pad")
    tap("OK")
    wait("klawisz OK przez Wi-Fi nie kliknął przycisku na TV", lambda: re.search("^CLICK$", probe(), re.M))
    shot("wifi-pilot")
    def volume():
        return int(re.search(r"volume is (\d+)", shell(TV, "cmd media_session volume --stream 3 --get")).group(1))
    shell(TV, "cmd media_session volume --stream 3 --set 2")
    wait("TV nie ustawiło głośności", lambda: volume() == 2)
    x, y = wait("nie ma klawisza głośności", lambda: find(PHONE, "Volume up"))
    shell(PHONE, f"input swipe {x} {y} {x} {y} 1500")
    wait("przytrzymana głośność nie rośnie", lambda: volume() >= 6)
    level = volume()
    time.sleep(1)
    if volume() != level:
        sys.exit("BŁĄD: głośność rośnie po puszczeniu klawisza")
    x, y = wait("nie ma klawisza zasilania", lambda: find(PHONE, "Sleep or wake"))
    shell(PHONE, f"input swipe {x} {y} {x} {y} 1200")
    see("Shut down")
    shot("menu-zasilania")
    if "Awake" not in shell(TV, "dumpsys power | grep -m1 mWakefulness="):
        sys.exit("BŁĄD: przytrzymanie zasilania uśpiło TV")
    shell(PHONE, "input keyevent 4")
    open_probe(button=False)
    tap("Keyboard")
    shell(PHONE, "input tap %d %d" % field())
    shell(PHONE, "input text Wi-Fi%s2")
    wait("tekst przez Wi-Fi nie dotarł na TV", lambda: "TEXT[Wi-Fi 2]" in probe())
    shell(PHONE, "input keyevent 67 67")
    wait("kasowanie przez Wi-Fi nie dotarło na TV", lambda: "TEXT[Wi-Fi]" in probe())
    shot("wifi-klawiatura")
    shell(PHONE, "input keyevent 4")


@step_of("podgląd ekranu")
def _():
    tap("Remote")
    tap("Show TV screen")
    see("Live", 40)
    shot("podglad")
    tap("Hide TV screen")


@step_of("opcje programisty")
def _():
    open_tools()
    tap("System", scroll=True)
    tap("Enable developer options", scroll=True)
    wait("opcje programisty nie włączyły się", lambda: shell(TV, "settings get global development_settings_enabled") == "1")
    wait("przełącznik nie pokazuje nowego stanu", lambda: any(
        n.get("checked") == "true" and any(c.get("text") == "Enable developer options" for c in n.iter("node")) for n in nodes(PHONE)))
    shot("opcje-programisty")


for tool in ("Debloat", "QA console", "Macros", "Backup", "Memory and processes", "Network", "Picture and codecs"):
    @step_of(f"ekran {tool}")
    def _():
        open_tools()
        tap(re.escape(tool), scroll=True)
        time.sleep(4)
        shot(tool.lower().replace(" ", "-"))

for tab in ("Apps", "Files", "Dashboard"):
    @step_of(f"zakładka {tab}")
    def _():
        tap(tab)
        time.sleep(4)
        shot(tab.lower())

# Aktualizacje: ten skrypt udaje GitHuba, a paczki to ta sama aplikacja z wyższym numerem.
UPDATES = pathlib.Path("updates")
SHIZUKU = "moe.shizuku.privileged.api"
handler = functools.partial(http.server.SimpleHTTPRequestHandler, directory=UPDATES)
threading.Thread(target=http.server.ThreadingHTTPServer(("0.0.0.0", 8000), handler).serve_forever, daemon=True).start()


def publish(version):
    apk = (UPDATES / f"{version}.apk").read_bytes()
    asset = {"name": f"kanapilot-{version}.apk", "size": len(apk), "digest": "sha256:" + hashlib.sha256(apk).hexdigest(),
             "browser_download_url": f"http://10.0.2.2:8000/{version}.apk"}
    (UPDATES / "latest.json").write_text(json.dumps({"tag_name": f"v{version}", "assets": [asset]}))


def installed(version):
    return f"versionName={version}" in shell(PHONE, f"dumpsys package {APP}")


def open_settings(section, inside):
    shell(PHONE, f"am start -W -n {APP}/.MainActivity")
    def keyboard():
        return "mInputShown=true" in shell(PHONE, "dumpsys input_method")
    wait("aplikacja się nie otworzyła", lambda: find(PHONE, "Dashboard") or keyboard())
    if keyboard():
        shell(PHONE, "input keyevent 4")  # Klawiatura zasłania zakładki.
    # Pierwsze stuknięcie wraca na zakładkę, drugie zamyka otwarte w niej ekrany.
    tap("Dashboard")
    time.sleep(1)
    tap("Dashboard")
    shell(PHONE, "input swipe 540 900 540 1900 200")
    tap("Settings")
    tap(section, scroll=True)
    see(inside)


@step_of("aktualizacja w tle bez pytania")
def _():
    shell(PHONE, f"appops set {APP} REQUEST_INSTALL_PACKAGES allow")
    publish("98.0.0")
    # Bez sieci zadanie czeka, więc zdążymy schować aplikację. Przy otwartej aktualizacja sama odkłada się na później.
    shell(PHONE, "cmd connectivity airplane-mode enable")
    open_settings("Updates", "Update in the background")
    tap("Update in the background", scroll=True)
    time.sleep(2)
    shot("aktualizacje")
    shell(PHONE, "input keyevent 3")
    shell(PHONE, "cmd connectivity airplane-mode disable")
    wait("nowa wersja nie zainstalowała się w tle", lambda: installed("98.0.0"), 180)


@step_of("Shizuku: zgoda i bateria")
def _():
    path = shell(PHONE, f"pm path {SHIZUKU}").removeprefix("package:").rsplit("/", 1)[0]
    # Shizuku zgłasza się aplikacji, gdy ta wchodzi na ekran. Dlatego jak człowiek: najpierw Shizuku, potem powrót do pilota.
    shell(PHONE, "input keyevent 3")
    print(shell(PHONE, f"{path}/lib/x86_64/libshizuku.so")[-600:], flush=True)
    wait("Shizuku nie wystartowało", lambda: f"send binder to user app {SHIZUKU}" in shell(PHONE, "logcat -d -s Service:I"), 60)
    shell(PHONE, f"appops set {APP} REQUEST_INSTALL_PACKAGES deny")
    open_settings("Modules", "Shizuku")
    tap("Shizuku", scroll=True)
    time.sleep(3)
    shot("shizuku-zgoda")
    tap("(?i)allow all the time|allow")
    see(r"(?s).*Ready")
    open_settings("Connection and background", "Saved")
    tap("No battery saving", scroll=True)
    wait("oszczędzanie baterii nadal działa", lambda: APP in shell(PHONE, "cmd deviceidle whitelist"))
    shot("shizuku")


@step_of("Shizuku: terminal telefonu")
def _():
    open_tools()
    tap("Terminal", scroll=True)
    tap("Phone")
    time.sleep(3)
    shell(PHONE, "input tap %d %d" % field())
    shell(PHONE, "input text id")
    tap("Send")
    see(r"uid=2000\(shell\).*")
    shot("terminal-telefonu")
    shell(PHONE, "input keyevent 4")


@step_of("Shizuku: aktualizacja bez pytania")
def _():
    publish("99.0.0")
    open_settings("Updates", "Check now")
    tap("Check now", scroll=True)
    wait("nowa wersja nie zainstalowała się przez Shizuku", lambda: installed("99.0.0"), 90)


@step_of("po aktualizacji zostają ustawienia i połączenie")
def _():
    shell(PHONE, f"am start -W -n {APP}/.MainActivity")
    end = time.time() + 120
    while time.time() < end and not find(PHONE, r"\d+ ?%.*"):
        if approve_on_tv():
            if not FORGETS:
                sys.exit("BŁĄD: TV znowu pyta o zgodę")
            print("TV nie zapisuje zgód, więc zapytał ponownie", flush=True)
        time.sleep(1)
    see(r"\d+ ?%.*")
    if not app_keys() <= KEYS:
        sys.exit("BŁĄD: po aktualizacji aplikacja ma inny klucz")
    shot("po-aktualizacji")


@step_of("prawdziwy GitHub po HTTPS")
def _():
    # Wydanie z adresem GitHuba, a nie tego skryptu. Każda odpowiedź serwera dowodzi, że zaufanie do certyfikatów działa:
    # 404 przychodzi przed pierwszym wydaniem, 403 po wyczerpaniu limitu zapytań wspólnego adresu.
    adb(PHONE, "uninstall", APP)
    print(adb(PHONE, "install", "app-github.apk"), flush=True)
    shell(PHONE, f"am start -W -n {APP}/.MainActivity")
    see("Get started", 60)
    tap_until("Get started", lambda: not find(PHONE, "Get started"), "przycisk na powitaniu nie działa")
    for _ in range(10):
        spot = find(PHONE, "Allow|While using the app")
        if spot:
            shell(PHONE, "input tap %d %d" % spot)
        time.sleep(1)
    open_settings("Updates", "Check now")
    tap("Check now", scroll=True)
    see("You have the latest version|GitHub returned code 40[34]|Downloading .*|Installing .*", 60)
    shot("github")


if failures:
    sys.exit("Nie działa: " + ", ".join(failures))
print("Wszystko działa.")
