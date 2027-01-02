# Prywatność / Privacy

## Polski

Kanapilot nie zbiera i nie wysyła żadnych danych. Nie ma konta, reklam, statystyk ani zgłaszania awarii.

- **Sieć**: z przystawkami aplikacja łączy się wyłącznie w sieci lokalnej. Połączenia z adresami publicznymi blokuje kod, a nie ustawienie.
- **Aktualizacje** to jedyny wyjątek i są domyślnie wyłączone. Po włączeniu aplikacja raz dziennie pyta GitHub o najnowsze wydanie i je pobiera. „Sprawdź teraz” robi to samo jednorazowo. GitHub widzi wtedy adres IP, jak przy każdej stronie, ale nie dostaje modelu telefonu ani identyfikatora. Certyfikaty innych serwerów aplikacja odrzuca.
- **Shizuku** jest domyślnie wyłączone. Służy do instalacji aktualizacji, poleceń wpisanych w terminalu telefonu i wyłączenia oszczędzania baterii.
- **Pilot Wi-Fi i Bluetooth** łączy się tylko z TV, które wybierzesz. Aplikacja nie wyszukuje urządzeń Bluetooth i nie ma na to uprawnienia. Zapamiętuje adres, nazwę i skrót klucza sparowanego TV.
- **Zdjęcia i filmy z galerii na TV**: aplikacja korzysta z systemowego wyboru zdjęć/filmów, wyboru plików (`OpenMultipleDocuments`) lub menu „Udostępnij”, więc nie prosi o dostęp do całej pamięci telefonu. Wybrane pliki są udostępniane wyłącznie na czas odtwarzania przez tymczasowy lokalny serwer HTTP z losowym tokenem sesji (tylko dla urządzeń w sieci LAN; ruch spoza sieci lokalnej jest odrzucany) i zamykany natychmiast po zakończeniu. Odczyt danych EXIF i rysowanie mini-mapy GPS odbywają się w 100% lokalnie (offline) bez wysyłania lokalizacji w sieć; przycisk „Otwórz w Mapach” jedynie przekazuje współrzędne (`geo:`) do wybranej aplikacji map na telefonie.
- **Klucz do TV** (ADB i Wi-Fi) powstaje na telefonie, jest zaszyfrowany kluczem z Android Keystore i nie trafia do kopii zapasowych.
- **Teraz odtwarzane** jest domyślnie wyłączone. Po włączeniu aplikacja czyta z TV tytuł i czas tego, co gra, tylko gdy widać jej ekran. Niczego z tego nie zapisuje.
- **Strażnik na boxie** jest opcjonalny. Łączy się wyłącznie z samym TV (127.0.0.1), a jego klucz ADB zostaje na TV i znika razem z aplikacją.
- **Na telefonie** zostają: adresy i nazwy przystawek, ustawienia, historia instalacji, migawki, makra i historia terminala. Nagrywanie makra zapisuje klawisze i otwierane aplikacje, ale nigdy wpisywany tekst. Usuwa je odinstalowanie aplikacji albo wyczyszczenie jej danych.
- **Raporty i pliki** opuszczają telefon tylko wtedy, gdy je udostępnisz. Raport zastępuje adresy IP i MAC, numery seryjne, nazwy sieci i adresy e-mail, ale treść logów warto przejrzeć przed wysłaniem. Pełny `bugreport` systemu tworzy Android i nie jest anonimizowany.
- **Link do kodu źródłowego** w ustawieniach otwiera przeglądarkę.

### Uprawnienia

| Uprawnienie | Po co |
|---|---|
| Internet, sieć lokalna, stan sieci | połączenie z przystawką; Android nie ma osobnej zgody na sam ruch lokalny |
| Multicast Wi-Fi | wykrywanie przystawek (mDNS) |
| Powiadomienia, usługa na pierwszym planie | utrzymanie połączenia w tle |
| Blokada uśpienia | pokaz zdjęć i filmów na TV przy zgaszonym ekranie telefonu, tylko na czas odtwarzania; wymaga jej też biblioteka zadań w tle |
| Instalowanie aplikacji, aktualizacja bez pytania, start po restarcie | aktualizacja tej aplikacji, gdy ją włączysz |
| Shizuku | funkcje Shizuku, gdy je włączysz i zatwierdzisz |
| Urządzenia w pobliżu (Bluetooth) | pilot Bluetooth, gdy go wybierzesz |
| Mikrofon | sterowanie głosowe po Wi-Fi (także gdy aplikacja na TV, np. TiviMate lub YouTube, poprosi o mikrofon, gdy Kanapilot jest otwarty na ekranie): dźwięk (PCM 16 kHz mono) leci po TLS wyłącznie do sparowanego TV, można to wyłączyć w ustawieniach pilota, nigdy nie nagrywa w tle i nigdzie się nie zapisuje. Bez tej zgody lub po BT/ADB używane jest systemowe dyktowanie telefonu |
| Wibracje | reakcja klawiszy pilota |

Każda kompilacja sprawdza tę listę (`./gradlew :app:checkPrivacy`). Nowe uprawnienie, dostępny z zewnątrz komponent albo biblioteka spoza listy przerywa budowanie.

## English

Kanapilot collects and sends no data. There is no account, advertising, analytics or crash reporting.

- **Network**: the app connects to boxes only on the local network. Code, not a setting, blocks public addresses.
- **Updates** are the only exception and are off by default. Once on, the app asks GitHub for the latest release once a day and downloads it. "Check now" does the same once. GitHub then sees your IP address, as with any website, but gets no phone model or identifier. The app rejects certificates of other servers.
- **Shizuku** is off by default. It installs updates, runs commands you type in the phone terminal and turns off battery saving.
- **The Wi-Fi and Bluetooth remote** connects only to the TV you choose. The app does not scan for Bluetooth devices and has no permission to. It remembers the address, name and key hash of the paired TV.
- **Voice control** asks for the microphone only when you tap the mic button over Wi-Fi or when a TV app (such as TiviMate, YouTube, or Spotify) requests voice input while Kanapilot is open in the foreground. You can turn the latter off in the remote settings. Audio (16 kHz mono PCM) goes straight to the paired TV over local TLS, never records in the background, and is never saved. Without the permission, or over Bluetooth/ADB, the app opens the phone's system speech recognizer and sends only the recognized text.
- **Gallery photos & videos on TV**: the app uses Android's built-in Photo Picker, document picker (`OpenMultipleDocuments`), or the system Share sheet, requiring no broad storage or media permissions. Selected files are served only while playing via a temporary local LAN-only HTTP server with a random per-session token (non-LAN peers are rejected) that closes immediately when playback stops. EXIF metadata reading and the vector GPS mini-map run 100% locally offline without sending location data anywhere; tapping "Open in Maps" simply hands off a standard `geo:` URI to your chosen maps app on the phone.
- **The TV key** (ADB and Wi-Fi) is created on the phone, encrypted with a key from Android Keystore and excluded from backups.
- **Now playing** is off by default. Once on, the app reads the title and time of what the TV plays, only while its screen is visible. None of it is saved.
- **The guard on the box** is optional. It connects only to the TV itself (127.0.0.1). Its ADB key stays on the TV and is removed with the app.
- **Kept on the phone**: box addresses and names, settings, install history, snapshots, macros and terminal history. Recording a macro saves the keys and the apps you open, but never typed text. Uninstalling the app or clearing its data removes them.
- **Reports and files** leave the phone only when you share them. A report masks IP and MAC addresses, serial numbers, network names and e-mail addresses, but read the log before you send it. Android creates the full system `bugreport`, and the app does not mask it.
- **The source code link** in Settings opens your browser.

Every build checks the permission, component and library lists and fails if something new appears.
