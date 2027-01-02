# Kanapilot

**[Polski](#polski)** · **[English](#english)**

## Polski

Uniwersalny pilot do TV boxów z Androidem TV i Google TV. Aplikacja na telefon steruje boxem przez Wi-Fi albo Bluetooth, jak zwykły pilot, a zarządza nim przez ADB w sieci domowej. Bez reklam, opłat, konta i telemetrii.

**[Pobierz najnowszy APK](https://github.com/Jack4B/boxTools/releases/latest)** · [Instalacja](#instalacja) · [Parowanie pilota](#parowanie-pilota) · [Włączenie ADB na boxie](#włączenie-adb-na-boxie) · [Gdy nie działa](#gdy-nie-działa)

| Pulpit | Pilot | Klawiatura | Debloat |
|---|---|---|---|
| ![Pulpit](docs/screenshots/pulpit.png) | ![Pilot](docs/screenshots/pilot.png) | ![Klawiatura](docs/screenshots/klawiatura.png) | ![Debloat](docs/screenshots/debloat.png) |

### Co potrafi

- **Pilot** przez Wi-Fi, Bluetooth albo ADB: duży D-pad z przytrzymaniem, sterowanie głosowe (strumień audio po Wi-Fi reagujący także na „Szukaj” w TiviMate, YouTube i Spotify oraz dyktowanie systemowe), kontekstowe klawisze aktywnego odtwarzacza (`CH−/CH+/EPG`, napisy, ścieżka audio, utwory), powiadomienie o otwartym polu tekstowym, otwieranie udostępnionych linków YouTube/Spotify na TV bez ADB, touchpad, pisanie na żywo, wklejanie, własne skróty, podgląd ekranu, zrzuty i nagrania do 3 minut. Przytrzymany przycisk zasilania otwiera menu z restartem i wyłączeniem.
- **Zdjęcia i filmy z galerii na TV**: wyświetlanie zdjęć (w tym HEIC z automatycznym prostowaniem EXIF i ręcznym obrotem ±90°) oraz odtwarzanie filmów z przewijaniem prosto z galerii telefonu, z plików (z zachowaniem GPS) lub przez „Udostępnij” — przez wbudowany Google Cast na TV albo odtwarzacz TV przez ADB, wyłącznie w sieci domowej i bez uprawnień do pamięci. Rozbudowany pokaz slajdów: regulowany czas slajdu, kadrowanie pionu (rozmyte tło Ambient Blur, czarne pasy, wypełnienie, dyptyk 2×), nakładki EXIF, lokalna mini-mapa GPS 100% offline, zegar trybu ramki, sortowanie chronologiczne, kolejność losowa, pętla i wyłącznik czasowy.
- **Instalacja**: APK, XAPK, APKS i APKM z telefonu, z TV albo przez „Udostępnij”. **ABI Guard** sprawdza paczkę przed wysłaniem i blokuje tę, która nie zadziała, np. tylko 64-bitową.
- **Aplikacje i pliki**: wyłączanie, uprawnienia, zapis APK, kopiowanie plików w obie strony, edytor tekstu.
- **Debloat**: najpierw kopia stanu, potem podgląd poleceń, a na końcu zmiana, którą cofniesz jednym dotknięciem.
- **Opcje programisty** i ekrany ustawień, których menu przystawki nie pokazuje.
- **Narzędzia**: konsola QA (logcat, awarie, raport), makra (także nagrywane pilotem), backup, pamięć i procesy, sieć, kodeki, prywatny DNS, wygaszacz, terminal. Ekran główny możesz zmienić na inny także wtedy, gdy Google TV wymusza swój.
- **Bezpieczeństwo**: wykrywa fabryczny backdoor XCPE, zatrzymuje go i ostrzega, gdy wróci. [Szczegóły](#fabryczny-backdoor).
- **Własny układ**: kolejność i widoczność zakładek na dolnej belce, ekran startowy, karty Pulpitu, klawisze pilota i siedem kolorów przewodnich.
- **Moduły do włączenia w Ustawieniach**: **Teraz odtwarzane (TV)** (tytuł, a z pomocnikiem na TV także pasek postępu i czas do końca z TiviMate 6+, YouTube, Spotify, Plex i Kodi w wariancie na Pilocie, w całej apce lub w obu naraz + arkusz w stylu Yatse), aktualizacje w tle, Shizuku (aktualizacje bez pytania, terminal telefonu, wyłączenie oszczędzania baterii) i [moduły dla konkretnych boxów](#moduły-urządzeń).
- Widżety, kafelek w szybkich ustawieniach, motywy (w tym AMOLED), polski i angielski.

### Instalacja

Potrzebny jest telefon z Androidem 12 lub nowszym. Na TV niczego nie musisz instalować.

1. Otwórz na telefonie [najnowsze wydanie](https://github.com/Jack4B/boxTools/releases/latest) i pobierz plik `kanapilot-….apk`.
2. Otwórz pobrany plik. Jeśli Android zapyta, zezwól przeglądarce na instalowanie aplikacji.
3. Uruchom aplikację i zezwól na dostęp do sieci lokalnej oraz powiadomienia.

**Aktualizacje:** włącz w aplikacji Ustawienia → Aktualizacje → Aktualizuj w tle. Możesz też dodać adres `https://github.com/Jack4B/boxTools` w [Obtainium](https://github.com/ImranR98/Obtainium) i wybrać plik `kanapilot-…`. Wystarczy jeden z tych sposobów.

### Parowanie pilota

Sam pilot nie wymaga debugowania. Otwórz w aplikacji zakładkę Pilot i dotknij ikony połączenia u góry.

- **Wi-Fi (zalecane):** wybierz TV albo wpisz jego adres IP i przepisz 6 znaków z ekranu TV. Działa na Google TV oraz na Android TV z aktualną usługą Android TV Remote Service, tą samą, z której korzysta aplikacja Google TV.
- **Bluetooth:** wybierz TV i potwierdź parowanie na obu urządzeniach. Działa bez Wi-Fi. Wpisuje tylko podstawowe znaki, bez polskich liter.

Gdy żadne z nich nie jest połączone, klawisze idą przez ADB. Aplikacje, pliki, debloat i pozostałe narzędzia zawsze wymagają ADB.

Usługa pilota na TV pomija część klawiszy, np. Ustawienia, Źródło, HDMI i Informacje. Te idą przez ADB, gdy jest połączone. Bez ADB aplikacja je wyszarza.

### Włączenie ADB na boxie

Aplikacja nie włączy ADB sama. Trzeba to zrobić raz na TV, zwykłym pilotem. Nazwy w menu różnią się między producentami.

1. **Odblokuj opcje programisty.** Ustawienia → System → Informacje. Najedź na numer kompilacji (np. „Kompilacja systemu Android TV OS”) i naciśnij OK 7 razy.
2. **Włącz debugowanie.** Wróć do Ustawienia → System → Opcje programisty i włącz „Debugowanie USB”. Jeśli jest też „Debugowanie przez sieć” lub „ADB przez sieć”, włącz je również.
3. **Sprawdź adres IP boxa** w Ustawienia → Sieć i internet. W routerze najlepiej ustaw dla niego stały adres.

Potem na telefonie, w tej samej sieci:

4. Wpisz adres IP w aplikacji. Port to zwykle 5555. Możesz też użyć skanowania sieci.
5. Na TV zaznacz „Zawsze zezwalaj z tego komputera” i wybierz „Zezwól”. Przycisk w dół może podświetlić „Anuluj”, wtedy naciśnij jeszcze w lewo.

Od tej chwili aplikacja łączy się sama.

#### Box ma tylko „Debugowanie bezprzewodowe”

Włącz je, wejdź do środka i wybierz „Sparuj urządzenie za pomocą kodu”. W aplikacji wybierz „Paruj kodem” i przepisz adres, port i kod. Port połączenia jest inny niż port parowania i może się zmienić po restarcie boxa.

#### Menu nie ma opcji programisty

Część producentów je ukrywa. Spróbuj od razu kroku 4, bo na części boxów ADB jest już włączone. Gdy połączenie działa, opcje programisty włączysz z telefonu: Narzędzia → System.

#### ADB działa tylko przez kabel USB

Na komputerze z [Android Platform Tools](https://developer.android.com/tools/releases/platform-tools) podłącz box kablem USB i wpisz:

```sh
adb devices
adb tcpip 5555
```

Po pierwszym poleceniu zatwierdź pytanie na TV. Potem odłącz kabel i połącz się z telefonu. Po restarcie boxa zwykle trzeba to powtórzyć. Nie każdy box ma port USB, który pozwala na takie połączenie.

#### Gdy nie działa

- **TV nie odpowiada:** sprawdź, czy oba urządzenia są w tej samej sieci. Sieć dla gości i „izolacja klientów” w routerze blokują połączenie.
- **Nie widać pytania na TV:** wyłącz i włącz debugowanie, a potem połącz się ponownie.
- **Połączenie zniknęło po zmianie na TV:** główny przełącznik na ekranie opcji programisty wyłącza także ADB. Włącz go i debugowanie z powrotem.
- **Telefon przerywa połączenie w tle:** Ustawienia aplikacji → Połączenie i praca w tle → Bez oszczędzania baterii.

ADB daje pełną kontrolę nad boxem. Zatwierdzaj tylko własny telefon i nie przekierowuj portu 5555 do internetu.

### Pomocnik na TV

Android 12 nie pozwala przez samo ADB wpisać polskich liter, użyć schowka ani sprawdzić, ile trwa film. Dlatego możesz włączyć mały program pomocniczy, który aplikacja wysyła na TV na czas połączenia. Domyślnie jest wyłączony, nie jest zainstalowaną aplikacją, a w Ustawieniach usuniesz go jednym przyciskiem.

### Moduły urządzeń

Aplikacja działa na każdym boxie bez modułu. Moduł dodaje funkcje dla jednego modelu, np. skrót do ustawień, które producent ukrył. Moduły włączysz w Ustawienia → Moduły, na razie jest tam Leelbox L1. Chcesz moduł dla swojego boxa? [Napisz, czego w nim brakuje](https://github.com/Jack4B/boxTools/issues/new?template=modul.yml).

Moduł Leelbox L1 rozpoznaje ten model po wersji systemu i prowadzi do sprawdzenia opisanego niżej, bo w jego fabrycznym systemie potwierdzono backdoora.

### Fabryczny backdoor

W listopadzie 2026 [Google](https://cloud.google.com/blog/topics/threat-intelligence/shutting-the-door-on-the-xcpe-botnet) i [Synthient](https://github.com/synthient/public-research/tree/main/2026/11/Videostrong) opisali backdoora XCPE, który producent umieścił w systemie wielu boxów. Przyjmuje polecenia z internetu i używa domowego łącza do cudzego ruchu.

- Przy każdym połączeniu przez ADB aplikacja sprawdza, czy TV ma znane pakiety tego backdoora. Narzędzia → Bezpieczeństwo porównuje też sumy SHA-256 wszystkich aplikacji z listą 163 znanych plików. Porównanie odbywa się w telefonie.
- **Zabezpiecz** wyłącza backdoora i go zatrzymuje. Samo odinstalowanie nie wystarcza, bo backdoor wraca po restarcie. Zmianę da się cofnąć, a „Przywróć kopię” i skrypt ratunkowy go nie włączą.
- **Strażnik** sprawdza to przy każdym połączeniu z TV i wyłącza backdoora ponownie, gdy wróci. Pilnuje tylko tego, co sam zabezpieczysz.
- **Strażnik na boxie** (do włączenia na tym samym ekranie) robi to bez telefonu, po każdym starcie TV i co 15 minut. To mała aplikacja, która łączy się z ADB tego samego TV. Raz potwierdzasz to na TV z zaznaczonym „Zawsze zezwalaj”. Wymaga debugowania przez sieć na porcie 5555, a po przywróceniu ustawień fabrycznych trzeba ją włączyć od nowa.
- Ten sam ekran pokazuje, czy TV łączy się ze znanymi serwerami backdoora, i wymienia doinstalowane aplikacje z dużymi uprawnieniami. Nieznaną wyłączysz jednym dotknięciem.
- Pliku nie da się usunąć z systemu bez roota. Po przywróceniu ustawień fabrycznych backdoor wraca, a nowszej wersji spoza listy aplikacja może nie rozpoznać. Najpewniejsze jest odłączenie takiego boxa od internetu, zmiana haseł z innego urządzenia i zwrot. Dowód dla sprzedawcy udostępnisz z tego samego ekranu.

### Bezpieczny debloat i ratunek

- Bez kopii bazowej niczego nie wyłączysz. Debloat nigdy nie rusza ekranu głównego, klawiatury, WebView, ustawień ani usług systemu.
- Domyślnie pakiety są wyłączane, a nie usuwane. „Przywróć kopię” wraca do zapisanego stanu.
- Przed zmianami zapisz **skrypt ratunkowy**. Uruchomiony na komputerze z `adb` włączy pakiety z powrotem, nawet gdy telefon nie może się połączyć: `sh restore_packages.sh 192.168.1.50`.
- Gdy TV się nie uruchamia, zostaje przywrócenie ustawień fabrycznych z menu recovery. Wyłączone pakiety wracają razem z nim.

### Prywatność

Z boxami aplikacja łączy się tylko w sieci lokalnej, a adresy publiczne odrzuca. Z internetu korzysta wyłącznie aktualizacja aplikacji z GitHuba, domyślnie wyłączona. Szczegóły: [PRIVACY.md](PRIVACY.md).

### Budowanie

```sh
./gradlew test testDebugUnitTest lint :app:checkPrivacy assembleDebug
```

Potrzebne są JDK 21 i Android SDK. Opis budowy: [konspekt](docs/00-konspekt.md), [decyzje](docs/adr), [makiety](docs/ux), [wydania](docs/wydania.md).

### Sprawdzone systemy

Testy działają na emulatorach z Androidem TV 9 oraz Google TV 12, 14 i 16. Pilot Wi-Fi jest sprawdzany z prawdziwą usługą Google na Google TV 12, 14 i 16. Bluetooth sprawdzono tylko do warstwy wejścia systemu TV, a nie między dwoma urządzeniami. Na prawdziwych boxach menu i dodatki producenta mogą się różnić. Jeśli coś nie działa, [zgłoś to](https://github.com/Jack4B/boxTools/issues), podając model i wersję Androida.

Projekt nie jest powiązany z Google ani z producentami boxów.

---

## English

A universal remote for Android TV and Google TV boxes. The phone app controls the box over Wi-Fi or Bluetooth, like an ordinary remote, and manages it over ADB on your home network. No ads, payments, accounts or telemetry.

**[Download the latest APK](https://github.com/Jack4B/boxTools/releases/latest)** · [Install](#install) · [Pair the remote](#pair-the-remote) · [Turn on ADB on the box](#turn-on-adb-on-the-box) · [Troubleshooting](#troubleshooting)

The app is in Polish and English. [Screenshots](#kanapilot) show the Polish version.

### Features

- **Remote** over Wi-Fi, Bluetooth or ADB: large D-pad with real long press, voice control (native Wi-Fi audio streaming that also responds automatically to in-app search in TiviMate, YouTube, and Spotify, plus system speech fallback), context-aware player keys (`CH−/CH+/EPG`, subtitles, audio track, tracks), open text-field prompt, direct YouTube/Spotify link sharing to TV without ADB, touchpad, live typing, paste, custom shortcuts, screen preview, screenshots and recordings of up to 3 minutes. Hold the power button for a menu with restart and shut down.
- **Photos & videos on TV**: cast photos (including HEIC with automatic EXIF straightening and manual ±90° rotation) and stream videos with seeking directly from the phone gallery, files picker (preserving GPS), or Share — over built-in Google Cast or a TV media player via ADB, strictly on the local network and with zero storage permissions. Full slideshow suite: configurable slide duration, portrait framing (Ambient Blur, black bars, Fill, Diptych 2×), TV EXIF overlays, 100% offline vector GPS mini-map, ambient clock frame mode, chronological EXIF sort, shuffle, loop, and sleep timer.
- **Install**: APK, XAPK, APKS and APKM from the phone, from the TV or through Share. **ABI Guard** checks a package before sending it and blocks one that cannot run, such as a 64-bit-only build.
- **Apps and files**: disable, permissions, save APK, two-way file copy, text editor.
- **Debloat**: a snapshot first, then a preview of the exact commands, then a change you can undo with one tap.
- **Developer options** and settings screens that the box menu does not show.
- **Tools**: QA console (logcat, crashes, report), macros you can record with the remote, backup, memory and processes, network, codecs, private DNS, screensaver, terminal. You can switch the home screen even when Google TV forces its own.
- **Security**: finds the XCPE factory backdoor, stops it and warns you if it comes back. [Details](#factory-backdoor).
- **Your own layout**: order and visibility of the bottom bar tabs, start screen, dashboard cards, remote keys and seven accent colors.
- **Modules you can turn on in Settings**: **Now Playing (TV)** (live title and, with the helper on the TV, a progress bar and time remaining from TiviMate 6+, YouTube, Spotify, Plex, and Kodi — shown on Remote, across the app + Dashboard, or both, with a Yatse-style detail sheet), background updates, Shizuku (updates without asking, phone terminal, battery saving off) and [modules for specific boxes](#device-modules).
- Widgets, a Quick Settings tile, themes including AMOLED.

### Install

You need a phone with Android 12 or newer. You do not have to install anything on the TV.

1. On the phone, open the [latest release](https://github.com/Jack4B/boxTools/releases/latest) and download `kanapilot-….apk`.
2. Open the downloaded file. If Android asks, allow your browser to install apps.
3. Start the app and allow local network access and notifications.

**Updates:** in the app, turn on Settings → Updates → Update in the background. Or add `https://github.com/Jack4B/boxTools` to [Obtainium](https://github.com/ImranR98/Obtainium) and pick the `kanapilot-…` file. One of the two is enough.

### Pair the remote

The remote needs no debugging. In the app, open Remote and tap the connection icon at the top.

- **Wi-Fi (recommended):** choose the TV or enter its IP address, then type the 6 characters shown on the TV. This works on Google TV and on Android TV with the current Android TV Remote Service, the same one the Google TV app uses.
- **Bluetooth:** choose the TV and accept pairing on both devices. It works without Wi-Fi. It types basic characters only.

If neither is connected, the app sends keys over ADB. Apps, files, debloat and the other tools always need ADB.

The TV's remote service ignores some keys, such as Settings, Input, HDMI and Info. The app sends those over ADB when it is connected and greys them out when it is not.

### Turn on ADB on the box

The app cannot turn on ADB by itself. You do it once on the TV with its own remote. Menu names differ between manufacturers.

1. **Unlock developer options.** Settings → System → About. Highlight the build number (such as "Android TV OS build") and press OK 7 times.
2. **Turn on debugging.** Go back to Settings → System → Developer options and turn on "USB debugging". If there is also "Network debugging" or "ADB over network", turn that on too.
3. **Find the IP address of the box** in Settings → Network & Internet. Ideally, give it a fixed address in the router.

Then on the phone, on the same network:

4. Enter the IP address in the app. The port is usually 5555. You can also scan the network.
5. On the TV, tick "Always allow from this computer" and choose "Allow". Pressing down may highlight "Cancel", so press left as well.

After that the app connects by itself.

#### The box only has "Wireless debugging"

Turn it on, open it and choose "Pair device with pairing code". In the app, choose "Pair with code" and copy the address, port and code. The connection port differs from the pairing port and may change after the box restarts.

#### The menu has no developer options

Some manufacturers hide them. Go straight to step 4, because some boxes ship with ADB already on. Once connected, turn developer options on from the phone: Tools → System.

#### ADB works only over a USB cable

On a computer with [Android Platform Tools](https://developer.android.com/tools/releases/platform-tools), connect the box with a USB cable and run:

```sh
adb devices
adb tcpip 5555
```

After the first command, approve the question on the TV. Then unplug the cable and connect from the phone. You usually have to repeat this after the box restarts. Not every box has a USB port that supports this.

#### Troubleshooting

- **The TV does not respond:** check that both devices are on the same network. A guest network or "client isolation" in the router blocks the connection.
- **No question on the TV:** turn debugging off and on, then connect again.
- **The connection stopped after a change on the TV:** the main switch on the developer options screen also turns off ADB. Turn it and debugging back on.
- **The phone drops the connection in the background:** app Settings → Connection and background → No battery saving.

ADB gives full control over the box. Approve only your own phone, and never forward port 5555 to the internet.

### TV helper

Android 12 cannot type characters outside its key map, use the clipboard or tell how long a film is through plain ADB. You can turn on a small helper that the app sends to the TV for the duration of the connection. It is off by default, it is not an installed app, and one button in Settings removes it.

### Device modules

The app works on any box without a module. A module adds features for one model, such as a shortcut to settings the manufacturer has hidden. Turn modules on in Settings → Modules. Leelbox L1 is the only one so far. Want one for your box? [Tell us what it is missing](https://github.com/Jack4B/boxTools/issues/new?template=modul.yml).

The Leelbox L1 module recognizes the model by its system version and leads to the check described below, because the backdoor was confirmed in its factory system.

### Factory backdoor

In November 2026 [Google](https://cloud.google.com/blog/topics/threat-intelligence/shutting-the-door-on-the-xcpe-botnet) and [Synthient](https://github.com/synthient/public-research/tree/main/2026/11/Videostrong) described the XCPE backdoor, which the manufacturer placed in the system of many boxes. It takes commands from the internet and uses your home connection for other people's traffic.

- On every ADB connection the app checks whether the TV has the known packages of this backdoor. Tools → Security also compares SHA-256 sums of all apps with a list of 163 known files. The comparison runs on the phone.
- **Secure** disables the backdoor and stops it. Uninstalling alone is not enough, because the backdoor returns after a restart. You can undo the change, and neither "Restore snapshot" nor the rescue script turns it back on.
- The **guard** checks this on every connection to the TV and disables the backdoor again if it comes back. It only watches what you have secured yourself.
- The **guard on the box** (turn it on in the same screen) does this without the phone, after every TV start and every 15 minutes. It is a small app that connects to ADB on the same TV. You confirm this once on the TV with “Always allow” ticked. It needs network debugging on port 5555, and after a factory reset you have to turn it on again.
- The same screen shows whether the TV is connected to known backdoor servers and lists installed apps with broad permissions. You can disable an unknown one with one tap.
- The file cannot be removed from the system without root. A factory reset brings the backdoor back, and the app may not recognize a newer version that is not on the list. The safest option is to disconnect such a box from the internet, change passwords from another device and return it. You can share evidence for the seller from the same screen.

### Safe debloat and recovery

- Nothing can be disabled without a base snapshot. Debloat never touches the home screen, keyboard, WebView, settings or system services.
- Packages are disabled by default, not removed. "Restore snapshot" returns to the saved state.
- Save a **rescue script** before you change anything. Run on a computer with `adb`, it enables the packages again even if the phone cannot connect: `sh restore_packages.sh 192.168.1.50`.
- If the TV does not start, a factory reset from the recovery menu brings the disabled packages back.

### Privacy

The app connects to boxes only on the local network and rejects public addresses. Only the app update from GitHub uses the internet, and it is off by default. Details: [PRIVACY.md](PRIVACY.md).

### Build

```sh
./gradlew test testDebugUnitTest lint :app:checkPrivacy assembleDebug
```

You need JDK 21 and the Android SDK. Design documents are in Polish: [concept](docs/00-konspekt.md), [decisions](docs/adr), [mockups](docs/ux), [releases](docs/wydania.md).

### Tested systems

Tests run on emulators with Android TV 9 and Google TV 12, 14 and 16. The Wi-Fi remote is tested against Google's own remote service on Google TV 12, 14 and 16. Bluetooth is tested only down to the Linux input layer of the TV, not between two physical devices. Menus and manufacturer add-ons on real boxes may differ. If something does not work, [report it](https://github.com/Jack4B/boxTools/issues) with the model and Android version.

This project is not affiliated with Google or any box manufacturer.
