# Leelbox Pilot

[English](README.md)

Aplikacja na telefon z Androidem, która przez ADB w sieci domowej zarządza przystawką Leelbox L1 (Google TV 12, system 32-bitowy). Działa też z innymi przystawkami z Androidem TV. Bez reklam, opłat, konta i telemetrii.

| Pulpit | Pilot | Klawiatura | Debloat |
|---|---|---|---|
| ![Pulpit](docs/screenshots/pulpit.png) | ![Pilot](docs/screenshots/pilot.png) | ![Klawiatura](docs/screenshots/klawiatura.png) | ![Debloat](docs/screenshots/debloat.png) |

## Co potrafi

- **Pilot**: D-pad z przytrzymaniem, touchpad, pisanie na żywo, wklejanie, własne skróty, podgląd ekranu, zrzuty i nagrania do 3 minut.
- **Instalacja**: APK, XAPK, APKS i APKM z telefonu, z TV albo przez „Udostępnij”. **ABI Guard** sprawdza paczkę przed wysłaniem i blokuje tę, która nie zadziała, np. tylko 64-bitową.
- **Aplikacje i pliki**: wyłączanie, uprawnienia, zapis APK, kopiowanie plików w obie strony, edytor tekstu.
- **Debloat**: najpierw kopia stanu, potem podgląd poleceń, a na końcu zmiana, którą cofniesz jednym dotknięciem.
- **Opcje programisty** i ekrany ustawień, których menu przystawki nie pokazuje.
- **Narzędzia**: konsola QA (logcat, awarie, raport), makra, backup, pamięć i procesy, sieć, kodeki, launcher, prywatny DNS, wygaszacz, terminal.
- Widżety, kafelek w szybkich ustawieniach, motywy (w tym AMOLED), polski i angielski.

## Instalacja przez Obtainium

1. Zainstaluj [Obtainium](https://github.com/ImranR98/Obtainium).
2. Dodaj aplikację z adresem `https://github.com/Jack4B/boxTools`.
3. Zainstaluj. Kolejne wersje Obtainium znajdzie samo.

Wymagany jest telefon z Androidem 12 lub nowszym. Sumy kontrolne są w pliku `SHA256SUMS` przy każdym wydaniu.

## Połączenie z Leelbox L1

1. Połącz telefon i przystawkę z tą samą siecią. Przystawce najlepiej nadać w routerze stały adres IP.
2. Na TV włącz debugowanie: Ustawienia → System → Informacje, kliknij 7 razy „Kompilacja systemu Android TV OS”, a potem w „Opcjach programisty” włącz „Debugowanie USB”.
3. W aplikacji wpisz adres IP przystawki. Port to zwykle 5555.
4. Na TV zaznacz „Zawsze zezwalaj z tego komputera” i wybierz „Zezwól”. Przycisk w dół może podświetlić „Anuluj”, wtedy naciśnij jeszcze w lewo.

Od tej chwili aplikacja łączy się sama. Jeśli menu przystawki nie ma opcji programisty, spróbuj od razu kroku 3, bo na wielu przystawkach debugowanie jest już włączone. Gdy połączenie działa, opcje programisty włączysz z telefonu: Narzędzia → System.

**Uwaga:** wyłączenie głównego przełącznika na ekranie opcji programisty na TV wyłącza także ADB i odcina telefon.

Na ColorOS pozwól aplikacji działać w tle: Ustawienia → Bateria → Leelbox Pilot → Zezwól na aktywność w tle.

## Pomocnik na TV

Android 12 nie pozwala przez samo ADB wpisać polskich liter ani użyć schowka. Dlatego możesz włączyć mały program pomocniczy, który aplikacja wysyła na TV na czas połączenia. Domyślnie jest wyłączony, nie jest zainstalowaną aplikacją, a w Ustawieniach usuniesz go jednym przyciskiem.

## Bezpieczny debloat i ratunek

- Bez kopii bazowej niczego nie wyłączysz. Aplikacja nigdy nie rusza ekranu głównego, klawiatury, WebView, ustawień ani usług systemu.
- Domyślnie pakiety są wyłączane, a nie usuwane. „Przywróć kopię” wraca do zapisanego stanu.
- Przed zmianami zapisz **skrypt ratunkowy**. Uruchomiony na komputerze z `adb` włączy pakiety z powrotem, nawet gdy telefon nie może się połączyć: `sh restore_leelbox.sh 192.168.1.50`.
- Gdy TV się nie uruchamia, zostaje przywrócenie ustawień fabrycznych z menu recovery. Wyłączone pakiety wracają razem z nim.

## Prywatność

Aplikacja łączy się tylko z adresami w sieci lokalnej, a adresy publiczne odrzuca. Szczegóły: [PRIVACY.md](PRIVACY.md).

## Budowanie

```sh
./gradlew test testDebugUnitTest lint :app:checkPrivacy assembleDebug
```

Potrzebne są JDK 21 i Android SDK. Opis budowy: [konspekt](docs/00-konspekt.md), [decyzje](docs/adr), [makiety](docs/ux), [wydania](docs/wydania.md).

Projekt nie jest powiązany z firmą Leelbox ani Google.
