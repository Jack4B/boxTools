# Leelbox Pilot

[English](README.md)

Uniwersalny pilot do TV boxów z Androidem TV i Google TV. Aplikacja na telefon steruje boxem przez Wi-Fi albo Bluetooth, jak zwykły pilot, a zarządza nim przez ADB w sieci domowej. Bez reklam, opłat, konta i telemetrii.

**[Pobierz najnowszy APK](https://github.com/Jack4B/boxTools/releases/latest)** · [Instalacja](#instalacja) · [Parowanie pilota](#parowanie-pilota) · [Włączenie ADB na boxie](#włączenie-adb-na-boxie) · [Gdy nie działa](#gdy-nie-działa)

| Pulpit | Pilot | Klawiatura | Debloat |
|---|---|---|---|
| ![Pulpit](docs/screenshots/pulpit.png) | ![Pilot](docs/screenshots/pilot.png) | ![Klawiatura](docs/screenshots/klawiatura.png) | ![Debloat](docs/screenshots/debloat.png) |

## Co potrafi

- **Pilot** przez Wi-Fi, Bluetooth albo ADB: duży D-pad z przytrzymaniem, touchpad, pisanie na żywo, wklejanie, własne skróty, podgląd ekranu, zrzuty i nagrania do 3 minut.
- **Instalacja**: APK, XAPK, APKS i APKM z telefonu, z TV albo przez „Udostępnij”. **ABI Guard** sprawdza paczkę przed wysłaniem i blokuje tę, która nie zadziała, np. tylko 64-bitową.
- **Aplikacje i pliki**: wyłączanie, uprawnienia, zapis APK, kopiowanie plików w obie strony, edytor tekstu.
- **Debloat**: najpierw kopia stanu, potem podgląd poleceń, a na końcu zmiana, którą cofniesz jednym dotknięciem.
- **Opcje programisty** i ekrany ustawień, których menu przystawki nie pokazuje.
- **Narzędzia**: konsola QA (logcat, awarie, raport), makra, backup, pamięć i procesy, sieć, kodeki, launcher, prywatny DNS, wygaszacz, terminal.
- **Dodatki do włączenia w Ustawieniach**: aktualizacje w tle, Shizuku (aktualizacje bez pytania, terminal telefonu, wyłączenie oszczędzania baterii) i moduł Leelbox L1.
- Widżety, kafelek w szybkich ustawieniach, motywy (w tym AMOLED), polski i angielski.

## Instalacja

Potrzebny jest telefon z Androidem 12 lub nowszym. Na TV niczego nie instalujesz.

1. Otwórz na telefonie [najnowsze wydanie](https://github.com/Jack4B/boxTools/releases/latest) i pobierz plik `leelbox-pilot-….apk`.
2. Otwórz pobrany plik. Jeśli Android zapyta, zezwól przeglądarce na instalowanie aplikacji.
3. Uruchom aplikację i zezwól na dostęp do sieci lokalnej oraz powiadomienia.

**Aktualizacje:** włącz w aplikacji Ustawienia → Aktualizuj w tle. Możesz też dodać adres `https://github.com/Jack4B/boxTools` w [Obtainium](https://github.com/ImranR98/Obtainium). Wystarczy jeden z tych sposobów.

## Parowanie pilota

Sam pilot nie wymaga debugowania. Otwórz w aplikacji zakładkę Pilot i dotknij ikony połączenia u góry.

- **Wi-Fi (zalecane):** wybierz TV albo wpisz jego adres IP i przepisz 6 znaków z ekranu TV. Działa na Google TV oraz na Android TV z aktualną usługą Android TV Remote Service, tą samą, z której korzysta aplikacja Google TV.
- **Bluetooth:** wybierz TV i potwierdź parowanie na obu urządzeniach. Działa bez Wi-Fi. Wpisuje tylko podstawowe znaki, bez polskich liter.

Gdy żadne z nich nie jest połączone, klawisze idą przez ADB. Aplikacje, pliki, debloat i pozostałe narzędzia zawsze wymagają ADB.

Usługa pilota na TV pomija część klawiszy, np. Ustawienia, Źródło, HDMI i Informacje. Te idą przez ADB, gdy jest połączone. Bez ADB aplikacja je wyszarza.

## Włączenie ADB na boxie

Aplikacja nie włączy ADB sama. Trzeba to zrobić raz na TV, zwykłym pilotem. Nazwy w menu różnią się między producentami.

1. **Odblokuj opcje programisty.** Ustawienia → System → Informacje. Najedź na numer kompilacji (np. „Kompilacja systemu Android TV OS”) i naciśnij OK 7 razy.
2. **Włącz debugowanie.** Wróć do Ustawienia → System → Opcje programisty i włącz „Debugowanie USB”. Jeśli jest też „Debugowanie przez sieć” lub „ADB przez sieć”, włącz je również.
3. **Sprawdź adres IP boxa** w Ustawienia → Sieć i internet. W routerze najlepiej ustaw dla niego stały adres.

Potem na telefonie, w tej samej sieci:

4. Wpisz adres IP w aplikacji. Port to zwykle 5555. Możesz też użyć skanowania sieci.
5. Na TV zaznacz „Zawsze zezwalaj z tego komputera” i wybierz „Zezwól”. Przycisk w dół może podświetlić „Anuluj”, wtedy naciśnij jeszcze w lewo.

Od tej chwili aplikacja łączy się sama.

### Box ma tylko „Debugowanie bezprzewodowe”

Włącz je, wejdź do środka i wybierz „Sparuj urządzenie za pomocą kodu”. W aplikacji wybierz „Paruj kodem” i przepisz adres, port i kod. Port połączenia jest inny niż port parowania i może się zmienić po restarcie boxa.

### Menu nie ma opcji programisty

Tak jest m.in. w Leelbox L1. Spróbuj od razu kroku 4, bo na części boxów ADB jest już włączone. Gdy połączenie działa, opcje programisty włączysz z telefonu: Narzędzia → System.

### ADB działa tylko przez kabel USB

Na komputerze z [Android Platform Tools](https://developer.android.com/tools/releases/platform-tools) podłącz box kablem USB i wpisz:

```sh
adb devices
adb tcpip 5555
```

Po pierwszym poleceniu zatwierdź pytanie na TV. Potem odłącz kabel i połącz się z telefonu. Po restarcie boxa zwykle trzeba to powtórzyć. Nie każdy box ma port USB, który pozwala na takie połączenie.

### Gdy nie działa

- **TV nie odpowiada:** sprawdź, czy oba urządzenia są w tej samej sieci. Sieć dla gości i „izolacja klientów” w routerze blokują połączenie.
- **Nie widać pytania na TV:** wyłącz i włącz debugowanie, a potem połącz się ponownie.
- **Połączenie zniknęło po zmianie na TV:** główny przełącznik na ekranie opcji programisty wyłącza także ADB. Włącz go i debugowanie z powrotem.
- **ColorOS przerywa połączenie w tle:** Ustawienia aplikacji → Bez oszczędzania baterii.

ADB daje pełną kontrolę nad boxem. Zatwierdzaj tylko własny telefon i nie przekierowuj portu 5555 do internetu.

## Pomocnik na TV

Android 12 nie pozwala przez samo ADB wpisać polskich liter ani użyć schowka. Dlatego możesz włączyć mały program pomocniczy, który aplikacja wysyła na TV na czas połączenia. Domyślnie jest wyłączony, nie jest zainstalowaną aplikacją, a w Ustawieniach usuniesz go jednym przyciskiem.

## Bezpieczny debloat i ratunek

- Bez kopii bazowej niczego nie wyłączysz. Aplikacja nigdy nie rusza ekranu głównego, klawiatury, WebView, ustawień ani usług systemu.
- Domyślnie pakiety są wyłączane, a nie usuwane. „Przywróć kopię” wraca do zapisanego stanu.
- Przed zmianami zapisz **skrypt ratunkowy**. Uruchomiony na komputerze z `adb` włączy pakiety z powrotem, nawet gdy telefon nie może się połączyć: `sh restore_leelbox.sh 192.168.1.50`.
- Gdy TV się nie uruchamia, zostaje przywrócenie ustawień fabrycznych z menu recovery. Wyłączone pakiety wracają razem z nim.

## Prywatność

Z boxami aplikacja łączy się tylko w sieci lokalnej, a adresy publiczne odrzuca. Z internetu korzysta wyłącznie aktualizacja aplikacji z GitHuba, domyślnie wyłączona. Szczegóły: [PRIVACY.md](PRIVACY.md).

## Budowanie

```sh
./gradlew test testDebugUnitTest lint :app:checkPrivacy assembleDebug
```

Potrzebne są JDK 21 i Android SDK. Opis budowy: [konspekt](docs/00-konspekt.md), [decyzje](docs/adr), [makiety](docs/ux), [wydania](docs/wydania.md).

## Sprawdzone systemy

Testy działają na emulatorach z Androidem TV 9 oraz Google TV 12, 14 i 16. Na prawdziwych boxach menu i dodatki producenta mogą się różnić. Jeśli coś nie działa, [zgłoś to](https://github.com/Jack4B/boxTools/issues), podając model i wersję Androida.

Projekt nie jest powiązany z firmą Leelbox ani Google.
