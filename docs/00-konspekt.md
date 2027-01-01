# Kanapilot: konspekt inżynieryjny (Etap 0)

Konspekt powstał, gdy aplikacja nazywała się Leelbox Pilot i miała obsługiwać jeden box. Dziś jest uniwersalna, a Leelbox L1 to [moduł](adr/ADR-009-moduly-urzadzen.md).

Aplikacja na telefon (realme GT 7T, Android 17), która przez ADB w sieci lokalnej zarządza przystawką Leelbox L1 (Google TV 12, API 31, 32-bit). Bez reklam, płatności, telemetrii i bez ruchu poza LAN. Kod powstaje od zera; z cudzych aplikacji nie pochodzi żaden kod, zasób ani tekst.

- Pakiet: `io.github.jack4b.leelboxpilot`
- Język domyślny: polski, drugi: angielski
- Dystrybucja: GitHub Releases, instalacja przez Obtainium

## 1. Najważniejsze scenariusze

1. Znajdź przystawkę w sieci, zatwierdź ją raz na TV, potem łącz się bez pytania.
2. Steruj TV z telefonu: D-pad, touchpad, tekst, skróty, podgląd ekranu.
3. Zainstaluj paczkę i dowiedz się **przed wysłaniem**, że nie zadziała (ABI Guard).
4. Wyłącz zbędne aplikacje i cofnij to jednym dotknięciem.
5. Zbierz logi i raport błędu z testowanej aplikacji.

## 2. Moduły

| Moduł | Typ | Zawartość |
|---|---|---|
| `:core:adb` | czysty JVM | protokół ADB, AUTH RSA, STLS, parowanie SPAKE2, `shell,v2`, `exec:`, `sync:`, instalacja, kontrola adresu LAN |
| `:core:packages` | czysty JVM | parser binarnego manifestu, APK/XAPK/APKS/APKM, wybór splitów, ABI Guard |
| `:core:tools` | czysty JVM | cytowanie poleceń, profil urządzenia, parsery `dumpsys`/`/proc`/`logcat`, debloat, snapshoty, makra, raporty, anonimizacja |
| `:core:data` | Android | Room, DataStore, sejf kluczy, mDNS, skan portu, menedżer połączenia, wejście pilota |
| `:core:designsystem` | Android | motyw M3 Expressive, komponenty, wykresy |
| `:tv-probe` | testy | aplikacja odbierająca klawisze i tekst na emulatorze TV |
| `:tv-guard` | apk | opcjonalny strażnik instalowany na TV, wyłącza backdoora po restarcie |
| `:tv-helper` | dex | opcjonalny pomocnik uruchamiany na TV przez `app_process` |
| `:app` | Android | ekrany (pakiety `feature.*`), nawigacja, Foreground Service, kafelek, widżet, odbiornik Share |

Cała logika ryzykowna (protokół, Guard, debloat, rollback) jest w modułach JVM. Testuje się ją w sekundach, a te same klasy można uruchomić z komputera przeciwko prawdziwemu `adbd`. Uzasadnienie w [ADR-007](adr/ADR-007-moduly-i-di.md).

## 3. Przepływ danych

```mermaid
flowchart LR
  UI[Compose] -- Action --> VM[ViewModel]
  VM -- StateFlow UiState --> UI
  VM --> SM[ConnectionManager]
  VM --> DB[(Room / DataStore)]
  SM --> C[AdbConnection]
  C -- "TCP 5555 / TLS" --> TV[adbd na Leelbox L1]
  SM --> KV[Sejf kluczy / Android Keystore]
  FGS[Foreground Service connectedDevice] --> SM
```

Jedno połączenie obsługuje jeden wątek odczytu i jeden mutex zapisu. Strumienie ADB są multipleksowane, więc duży transfer nie blokuje pilota: dane idą blokami, a `keyevent` wchodzi między bloki.

## 4. Model danych (Room)

| Encja | Pola |
|---|---|
| `DeviceProfile` | id, nazwa, kolor, host, port, tożsamość (numer seryjny i model), opis systemu, ostatnie połączenie |
| `InstallRecord` | id, urządzenie, plik, pakiet, wersja, werdykt Guard, powody, wynik, czas |
| `Snapshot` | id, urządzenie, typ (bazowy/ręczny), czas, JSON (pakiety, stan, wersje, `settings`) |
| `DebloatSession` | id, urządzenie, snapshot, polecenia z wynikami, czas, czy wycofana |
| `Macro` | id, nazwa, ikona, kroki (JSON), wbudowane, na pulpicie |
| `Snippet`, `ShellHistory` | polecenie, etykieta, czas |
| `RemoteShortcut` | etykieta, typ (aplikacja/keycode/shell/intent), wartość, pozycja |
| `EventLog` | zdarzenia na pulpit |

DataStore: motyw, haptyka, zachowanie usługi, ostatnie urządzenie, URI ostatniego APK, wyjątki „Nie ruszaj”.
Klucz prywatny ADB leży poza bazą, zaszyfrowany ([ADR-004](adr/ADR-004-klucze-adb.md)).

## 5. Odstępstwa od promptu i ustalenia techniczne

| Temat | Prompt | Decyzja | Powód |
|---|---|---|---|
| Uprawnienia | zamknięta lista | dochodzi `ACCESS_LOCAL_NETWORK` | Android 17 (API 37) wymaga tej zgody na każde połączenie w LAN przy `targetSdk 37`. Bez niej aplikacja nie połączy się z TV. Sprawdzone w `api-versions.xml` platformy 37.2. |
| `minSdk` | 26 lub wyżej | **31** | `SSLSockets.exportKeyingMaterial`, potrzebne do parowania, jest publiczne od API 31. Dzięki temu nie ma bibliotek natywnych, a APK działa na każdym ABI. |
| Klient ADB | np. `dadb` | własny moduł | `dadb` 2.0.0 nie zawiera TLS ani parowania ([ADR-001](adr/ADR-001-klient-adb.md)). |
| Polskie znaki i schowek TV | przez ADB | opcjonalny pomocnik | samo `input text` nie obsługuje znaków spoza mapy klawiszy ([ADR-003](adr/ADR-003-sterowanie.md)). |
| Podział modułów | ok. 22 | 7 | mniej konfiguracji, ta sama izolacja logiki ([ADR-007](adr/ADR-007-moduly-i-di.md)). |
| Odcisk klucza | dla każdej przystawki | numer seryjny i model | ADB nie uwierzytelnia przystawki wobec telefonu w żadnym trybie: na porcie 5555 nie ma szyfrowania, a przy TLS `adbd` losuje certyfikat przy każdym starcie. Porównanie numeru i modelu wykrywa pomyłkę, ale nie atak. |
| Stały adres IP | wykrywanie na pierwszym planie | adres na pierwszym planie | Przystawka właściciela ma stały adres, więc aplikacja łączy się z nim sama po starcie. mDNS i skan są uzupełnieniem. |
| Opcje programisty | brak | włączane przez ADB | Okrojone menu Leelbox L1 ich nie pokazuje. Działa to dopiero po połączeniu; zamkniętego portu 5555 aplikacja nie otworzy. |
| Mikrofon | opcjonalny | hybryda (`RECORD_AUDIO` po kliknięciu) | Po Wi-Fi strumieniuje surowe PCM 16-bit 16 kHz mono (100 ms) w polu 31 prosto do TV po TLS (`FEATURE_VOICE`). Bez zgody albo po BT/ADB korzysta z systemowego `RecognizerIntent` i wysyła zapytanie przez ADB `GLOBAL_SEARCH` lub pole tekstowe. |
| Galeria na TV | brak | lokalny serwer HTTP + Google Cast v2 / ADB | Wybrane przez Photo Picker lub „Udostępnij” zdjęcia (z konwersją HEIC/EXIF) i filmy (z HTTP 206 Range) trafiają prosto na TV w sieci LAN bez uprawnień do pamięci i bez chmury. |
| Kopia `.zip` z TV | pakowanie na TV | pakowanie na telefonie | Android 12 nie ma polecenia `zip`. |

## 6. Stack

Wersje potwierdzone wspólnym próbnym buildem (testy Robolectric, zrzut Compose i release z R8):

| Składnik | Wersja |
|---|---|
| Gradle / AGP / JDK | 9.9.4 / 9.5.3 / 21 |
| Kotlin / KSP | 2.5.0 / 2.3.16 |
| compileSdk / targetSdk / minSdk | 37.2 / 37 / 31 |
| Compose BOM, Material 3 | 2026.12.00 |
| Navigation 3 / Lifecycle | 1.2.2 / 2.11.1 |
| Room / DataStore / Glance | 3.0.3 / 1.3.0 / 1.2.0 |
| Coroutines / Serialization / DateTime | 1.11.0 / 1.13.0 / 0.9.1 |
| Robolectric / Roborazzi / Turbine | 4.18.1 / 1.84.0 / 1.2.1 |

Wszystkie są stabilne, bez wersji alpha i beta.

## 7. Plan testów

| Poziom | Co sprawdza |
|---|---|
| JVM, atrapa `adbd` | CNXN/AUTH, STLS, strumienie, sync, zerwania, timeouty |
| JVM, prawdziwe `adb` z Google | parowanie: oficjalny klient `adb pair` rozmawia z naszą implementacją protokołu |
| JVM, dane wzorcowe | parsery, Guard, uszkodzone archiwa, path traversal, cytowanie, anonimizacja, rollback, skrypty |
| Emulator Google TV 12 (API 31, 32-bit x86) | te same klasy przeciwko prawdziwemu systemowi, o ile emulator uruchomi się bez KVM |
| Robolectric + Compose | ekrany, stany, PL/EN, motywy |
| CI | test prywatności manifestu i zależności, lint, build |
| Ręcznie na Leelbox L1 | [checklista](qa/checklista-leelbox-l1.md) wypełniana przez właściciela |

Emulator nie zastępuje Leelboxa: ma ABI x86, inne kodeki, brak HDMI i Wi-Fi 6.

## 8. Ryzyka

| Ryzyko | Skutek | Ograniczenie |
|---|---|---|
| ColorOS ubija usługę | zerwane połączenie | FGS `connectedDevice`, auto-reconnect, instrukcja wyłączenia optymalizacji baterii |
| `screenrecord` ma limit 3 min i opóźnienie | przerwa w podglądzie | automatyczne wznowienie, opóźnienie widoczne w UI, pilot niezależny od podglądu |
| Producent zmienił `dumpsys` | puste pola | parser zwraca „brak danych”, nigdy nie zgaduje; surowy wynik dostępny |
| Debloat psuje TV | brak ekranu głównego | lista chroniona w kodzie, snapshot, rollback, skrypt ratunkowy na komputer |
| Treści DRM | czarny podgląd | komunikat w UI; zabezpieczenia nie są obchodzone |
| Utrata klucza podpisu | brak aktualizacji przez Obtainium | klucz w GitHub Secrets i kopia u właściciela |

## 9. Etapy

| Etap | Kryterium wyjścia |
|---|---|
| 0 Konspekt i makiety | akceptacja właściciela |
| 1 Rdzeń ADB | `getprop` z prawdziwego `adbd`, parowanie, reconnect |
| 2 Pilot, ekran, pliki, shell | działa na emulatorze |
| 3 Aplikacje, Guard, debloat | Guard blokuje arm64; rollback odtwarza stan |
| 4 QA, makra, backup, diagnostyka | raport `.zip` + `.md` jednym dotknięciem |
| 5 Testy i hardening | wszystkie testy i lint zielone |
| 6 Wydanie | podpisany APK w Releases |
