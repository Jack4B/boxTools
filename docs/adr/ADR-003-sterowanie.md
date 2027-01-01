# ADR-003: Sterowanie i tekst

Status: zaakceptowane

## Decyzja
Klawisze idą tak, jak w zwykłych pilotach, a ADB zostaje do zadań ponad pilota. Kolejność: Wi-Fi, Bluetooth, ADB.

1. **Wi-Fi**: usługa Android TV Remote Service, z której korzysta aplikacja Google TV. TLS z certyfikatem telefonu, parowanie kodem z ekranu TV (port 6467), sterowanie na porcie 6466. Przy parowaniu zapamiętujemy klucz TV i odrzucamy inny. Protokół napisany od zera w `:core:remote`.
2. **Bluetooth**: telefon przedstawia się jako klawiatura, klawisze multimedialne i mysz (profil HID). Bez zgody na wyszukiwanie urządzeń. Tylko znaki podstawowe, bo tyle umie klawiatura.
3. **ADB**: gdy dwa pierwsze nie działają. Szczegóły niżej.

Usługa pilota wciska tylko klawisze z `WifiRemote.KEYS` (sprawdzone na Google TV 12, 14 i 16), a pozostałe pomija bez błędu. Te idą przez ADB. Tekst i Delete idą na TV różnymi drogami, więc przed następnym krokiem czekamy, aż TV pokaże skutek poprzedniego.

Klawisze nie trafią do innego TV niż połączone przez ADB: pilot Wi-Fi łączy się wtedy tylko z tym samym adresem.

### Zasilanie
Aplikacja nigdy nie wysyła przytrzymanego klawisza POWER. Na Androidzie 12 otwiera on okno wyłączania, a zamknięcie okien w tej samej chwili (np. klawiszem Home) wywraca system: `NullPointerException` w `ShutdownThread.CloseDialogReceiver`. Na Google TV 14 i 16 wyłącza TV bez pytania. Przez ADB idzie SLEEP albo WAKEUP, a przez Wi-Fi i Bluetooth krótkie POWER, bo usługa pilota pomija tamte klawisze. Wyłączenie i restart są osobno na ekranie System.

### Przez ADB
1. **Domyślnie** polecenia `input keyevent`, `input tap`, `input swipe`, `input text`. Klawisze idą jedną kolejką, więc zachowują kolejność, a szybkie zmiany tekstu łączą się w jedno polecenie.
2. **Opcjonalnie pomocnik**: własny mały plik `.dex` wysyłany do `/data/local/tmp` i uruchamiany przez `app_process`. Włącza go użytkownik na osobnym ekranie zgody.

## Po co pomocnik
`input text` składa tekst z mapy klawiszy, na której nie ma polskich znaków, a powłoka Androida 12 nie ma polecenia do schowka. Pomocnik działa jako użytkownik `shell` i daje:
- wklejanie dowolnego tekstu,
- schowek w obie strony,
- szybsze zdarzenia klawiszy i dotyku.

Nie jest aplikacją: nie ma go na liście pakietów, nie dostaje uprawnień i kończy się razem z połączeniem. Przycisk „Usuń pomocnika” kasuje plik.

Bez pomocnika UI wysyła zwykły tekst i oznacza wprost, czego nie da się wpisać.

### Sterowanie głosowe (hybryda)
1. **Wi-Fi (ATVRP v2, `FEATURE_VOICE = 0x08`)**: po kliknięciu mikrofonu w rzędzie nawigacji (`Wstecz | Ekran główny | Mikrofon | Menu`) i udzieleniu opcjonalnej zgody `RECORD_AUDIO` telefon wysyła `KEYCODE_SEARCH`, odbiera `RemoteVoiceBegin` z `session_id`, odsyła potwierdzenie z konfiguracją audio (pola 10–12: 16 kHz lub 8 kHz, `CHANNEL_IN_MONO = 16`, `ENCODING_PCM_16BIT = 2`), a następnie strumieniuje surowe bajty PCM 16-bit LE mono w polu 31 (`remote_voice_payload`, paczki po 100 ms bez dopełniania zerami) prosto do TV po lokalnym TLS. Gdy TV wykryje koniec wypowiedzi, odsyła `RemoteVoiceEnd` w polu 31; zamknięcie po stronie telefonu wysyła pole 32.
2. **Fallback (`RecognizerIntent`)**: gdy brak połączenia Wi-Fi (Bluetooth, ADB), TV nie ogłasza bitu głosu, nie odpowie na `KEYCODE_SEARCH` albo użytkownik odmówi zgody `RECORD_AUDIO`, otwiera się systemowe rozpoznawanie mowy telefonu (`ACTION_RECOGNIZE_SPEECH`), a wynik trafia przez ADB `GLOBAL_SEARCH` albo przez `Keys.SEARCH` + wpisanie tekstu (lub bezpośrednio do pola w zakładce Klawiatura).
