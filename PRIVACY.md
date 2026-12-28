# Prywatność / Privacy

## Polski

Leelbox Pilot nie zbiera i nie wysyła żadnych danych. Nie ma konta, reklam, statystyk ani zgłaszania awarii.

- **Sieć**: aplikacja łączy się wyłącznie z przystawkami w sieci lokalnej. Połączenia z adresami publicznymi blokuje kod, a nie ustawienie.
- **Klucz ADB** powstaje na telefonie, jest zaszyfrowany kluczem z Android Keystore i nie trafia do kopii zapasowych.
- **Na telefonie** zostają: adresy i nazwy przystawek, ustawienia, historia instalacji, migawki, makra i historia terminala. Usuwa je odinstalowanie aplikacji albo wyczyszczenie jej danych.
- **Raporty i pliki** opuszczają telefon tylko wtedy, gdy je udostępnisz. Raport zastępuje adresy IP i MAC, numery seryjne, nazwy sieci i adresy e-mail, ale treść logów warto przejrzeć przed wysłaniem. Pełny `bugreport` systemu tworzy Android i nie jest anonimizowany.
- **Link do kodu źródłowego** w ustawieniach otwiera przeglądarkę.

### Uprawnienia

| Uprawnienie | Po co |
|---|---|
| Internet, sieć lokalna, stan sieci | połączenie z przystawką; Android nie ma osobnej zgody na sam ruch lokalny |
| Multicast Wi-Fi | wykrywanie przystawek (mDNS) |
| Powiadomienia, usługa na pierwszym planie | utrzymanie połączenia w tle |
| Blokada uśpienia | wymaga jej biblioteka widżetów |
| Wibracje | reakcja klawiszy pilota |

Każda kompilacja sprawdza tę listę (`./gradlew :app:checkPrivacy`). Nowe uprawnienie, dostępny z zewnątrz komponent albo biblioteka spoza listy przerywa budowanie.

## English

Leelbox Pilot collects and sends no data. There is no account, advertising, analytics or crash reporting.

- **Network**: the app connects only to boxes on the local network. Code, not a setting, blocks public addresses.
- **The ADB key** is created on the phone, encrypted with a key from Android Keystore and excluded from backups.
- **Kept on the phone**: box addresses and names, settings, install history, snapshots, macros and terminal history. Uninstalling the app or clearing its data removes them.
- **Reports and files** leave the phone only when you share them. A report masks IP and MAC addresses, serial numbers, network names and e-mail addresses, but read the log before you send it. Android creates the full system `bugreport`, and the app does not mask it.
- **The source code link** in Settings opens your browser.

Every build checks the permission, component and library lists and fails if something new appears.
