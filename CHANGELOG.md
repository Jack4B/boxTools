# Historia zmian

Format: [Keep a Changelog](https://keepachangelog.com/pl/1.1.0/), wersje: [SemVer](https://semver.org/lang/pl/).

## [1.6.5]

### Dodano
- Ustawienia podzielone na sekcje: Wygląd, Układ i dolna belka, Pilot, Połączenie i praca w tle, Moduły, Aktualizacje oraz Prywatność i informacje.
- Własna dolna belka: kolejność zakładek, ukrywanie niepotrzebnych, same ikony bez podpisów.
- Wybór ekranu startowego, np. od razu Pilot. Na ten ekran wraca też przycisk Wstecz.
- Siedem kolorów przewodnich w motywie jasnym, ciemnym i AMOLED.
- Wybór kart na Pulpicie.
- Opcje pilota: tryb na start, klawisze do otwartej aplikacji, własne skróty, od razu wszystkie klawisze i niewygaszanie ekranu.
- Przełącznik „Mikrofon na prośbę TV”. Po wyłączeniu mikrofon włącza tylko przycisk w aplikacji.
- „Teraz odtwarzane” pokazuje TiviMate i inne aplikacje z kanałami także wtedy, gdy nie mówią systemowi, co grają. Pasek ma wtedy nazwę aplikacji, a w arkuszu są klawisze kanałów i EPG.

### Naprawiono
- Mikrofon nie włącza się już po anulowaniu ani po powrocie do aplikacji, gdy prośba z TV jest stara.
- „Teraz odtwarzane”: pasek postępu i czas do końca działają na prawdziwych boxach. Czyta je pomocnik na TV (Android 12 i nowsze), bo zwykłe polecenie systemu nie podaje czasu trwania.
- „Teraz odtwarzane”: pasek i arkusz nie znikają przy szybkim naciskaniu klawiszy, a box jest odpytywany tylko wtedy, gdy widać aplikację.
- Pokaz zdjęć kończy się, gdy ktoś wyjdzie z niego na TV, zamiast wracać po kilku sekundach.
- Pokaz omija plik, którego TV nie umie odtworzyć, zamiast stanąć na błędzie.
- Pokaz rusza dalej po dodaniu zdjęć do jednego oraz po filmie odtwarzanym przez ADB.
- Pokaz działa równo także przy zgaszonym ekranie i po zamknięciu okna aplikacji.
- Zdjęcie nie ginie przy szybkim przełączaniu w trakcie uruchamiania odbiornika Cast.
- Przewijanie filmu o nieznanym rozmiarze nie psuje obrazu, a cofnięty dostęp do pliku nie zamyka aplikacji.
- „Udostępnij → Kanapilot” działa także przy zamkniętej aplikacji, a dużo zdjęć naraz nie zawiesza ekranu.
- Skróty z adresem znowu zgłaszają błąd, gdy TV nie umie ich otworzyć.
- Powiadomienie pokazuje aktualny stan pilota.
- Dwie szybkie zmiany w opcjach pokazu zapisują się obie.

## [1.6.4]

### Dodano
- Opcjonalny moduł dodatkowy **„Teraz odtwarzane (TV)”** (Ustawienia → Dodatki, domyślnie wyłączony — zero obciążenia boxa, gdy go nie używasz): odczytuje przez lokalne ADB (`dumpsys media_session`) aktualnie grany program/film/utwór, pasek postępu i czas do końca z **TiviMate Pro 6+**, **YouTube**, **SmartTube**, **Spotify**, **Plex**, **VLC**, **Kodi** i **Netflixa**.
- Wybór stylu wyświetlania w ustawieniach modułu: **Wariant A (Na Pilocie)** — kompaktowy pasek z paskiem postępu u góry Pilota, **Wariant C (W całej apce)** — karta na Pulpicie i pasek nad dolną nawigacją w pozostałych zakładkach, albo **Oba naraz (A + C)** bez dublowania pasków na tym samym ekranie.
- Rozwijany arkusz **„Teraz na TV”** w stylu Yatse po stuknięciu paska lub karty: tytuł, podtytuł, płynny licznik czasu (upłynęło / zostało minut / szacowana godzina zakończenia), przyciski transportu (`CH−`/`Poprzedni`, `−10 s`, `Play/Pauza`, `+10 s`, `CH+`/`Następny`) oraz szybkie skróty kontekstowe (`EPG`, `Ścieżka audio`, `Napisy` / głośność dla muzyki).
- Wbudowana diagnostyka **„Sprawdź, co teraz wystawia TV”** w ustawieniach modułu do natychmiastowego podglądu aktywnych sesji mediów z boxa.

## [1.6.3]

### Dodano
- Arkusz **Opcje pokazu** w sekcji „Zdjęcia i filmy na TV” z trwałym zapamiętywaniem ustawień: czas wyświetlania slajdu (`3 / 5 / 8 / 12 / 20 / 30 s`), pętla kolejki, kolejność losowa (bez przeskakiwania bieżącego zdjęcia), odtwarzanie pełnych filmów w trakcie pokazu lub ich pomijanie, jakość na TV (`Full HD 1080p` / `4K UHD`) oraz **wyłącznik czasowy** (`15 / 30 / 60 min`).
- **4 tryby kadrowania zdjęć pionowych na TV 16:9**: **Rozmyte tło (Ambient Blur)** zamiast czarnych pasów, klasyczne **Czarne pasy**, **Wypełnij ekran** oraz **Dyptyk 2×** (dwa pionowe zdjęcia obok siebie naraz).
- **Lokalne metadane EXIF i mini-mapa GPS (100% offline)**: odczyt daty, modelu aparatu, parametrów ekspozycji (`mm`, `f/`, czas, `ISO`), wymiarów i współrzędnych GPS przez wbudowane `ExifInterface`, wtapiane w bezpieczne marginesy ekranu TV wraz z wektorową mapą konturową (Polska / Europa / świat, ~150 miejscowości) — zero połączeń z internetem i zero nowych uprawnień.
- Arkusz **EXIF i mapa** na telefonie z podglądem wektorowej mini-mapy offline, pełnymi danymi zdjęcia i przyciskiem **Otwórz w Mapach** (`geo:`), a także drugi przycisk **Wybierz pliki (z GPS)** (`OpenMultipleDocuments`) zachowujący tagi GPS usuwane przez standardowy selektor zdjęć Androida.
- **Tryb cyfrowej ramki (zegar i data)** w prawym górnym rogu TV z automatycznym odświeżaniem minuty na statycznym zdjęciu, **ręczny obrót zdjęcia ±90°** z natychmiastowym odświeżeniem na Chromecast, **sortowanie kolejki chronologicznie według daty EXIF**, **wstrzymywanie i wznawianie pokazu** bez resetu kolejki, **gest przesunięcia podglądu w lewo/prawo** oraz wstępne renderowanie kolejnego slajdu w tle (cache LRU).

## [1.6.2]

### Dodano
- Automatyczna obsługa wyszukiwania głosowego wywoływanego z aplikacji na TV (**TiviMate**, **YouTube**, **SmartTube**, **Spotify**, **Netflix**, **Plex**, **Kodi** i innych): gdy na ekranie TV klikniesz „Szukaj” lub mikrofon, a Kanapilot jest otwarty na telefonie, mikrofon włącza się od razu jak w fizycznym pilocie (z nazwą aplikacji w arkuszu; bez nagrywania w tle i bez przerywania fizycznego pilota przy anulowaniu).
- Kontekstowe sterowanie aktywnym odtwarzaczem na ekranie Pilota: dla aplikacji TV na żywo / IPTV (TiviMate, Televizo, OTT Navigator, Sparkle TV, CANAL+, Polsat Box Go, Pilot WP) pojawia się pasek `CH−` / `EPG` / `CH+`, dla muzyki (Spotify, YouTube Music, TIDAL, Deezer) `Poprzedni` / `Stop` / `Następny`, a dla odtwarzaczy wideo (YouTube, SmartTube, Netflix, Plex, Kodi, VLC, Stremio, Disney+, Max) sterowanie odcinkami i napisami.
- Pasek „Pole tekstowe na TV” w trybie D-pada i touchpada, gdy aplikacja na TV otwiera wyszukiwarkę lub logowanie — jednym stuknięciem przełącza na klawiaturę albo dyktuje głosowo prosto w to pole.
- Bezpośrednie otwieranie udostępnionych linków (**YouTube**, **Spotify**, **Twitch**, **Netflix**, **Plex**, strumienie `.m3u8`/`.mp4` itd.) na TV przez systemowe „Udostępnij → Kanapilot” oraz skróty linków w pilocie — działa także po samym Wi-Fi (`RemoteAppLinkLaunchRequest`), bez ADB.
- Nowe klawisze w sekcji „Więcej klawiszy”, skrótach i makrach: zmiana kanału (`CH−`/`CH+`), napisy (`CAPTIONS`), ścieżka audio (`AUDIO_TRACK`) oraz ostatni kanał (`LAST_CHANNEL`).

### Zmieniono
- W trybie dyktowania głosowego telefonu, jeśli na TV jest już aktywne pole tekstowe (np. wyszukiwarka TiviMate lub Spotify), tekst trafia bezpośrednio do tego pola zamiast opuszczać aplikację na rzecz globalnego wyszukiwania.
- Skróty klawiszowe i skróty linków w pilocie działają teraz także bez aktywnego połączenia ADB.

## [1.6.1]

### Dodano
- Odtwarzanie zdjęć i filmów z galerii telefonu na TV (Pulpit → Galeria na TV, Narzędzia → Zdjęcia i filmy na TV, ikona Cast w Plikach oraz systemowe „Udostępnij → Odtwórz na TV” prosto z galerii).
- Wbudowany klient Google Cast v2 (port 8009, Default Media Receiver) działający na TV bez ADB i bez dodatkowych aplikacji, z automatycznym przejściem na odtwarzacz TV przez ADB lub pełnoekranowy podgląd HTML5 na boxach bez Cast.
- Lokalny serwer HTTP wyłącznie w sieci domowej z losowym tokenem sesji, obsługą przewijania filmów (`206 Partial Content`), automatycznym prostowaniem zdjęć EXIF i konwersją HEIC do JPEG (maks. 4K), pokazem slajdów, kolejką i paskiem sterowania nad dolną nawigacją — bez nowych uprawnień do pamięci telefonu.

### Naprawiono
- Sterowanie głosowe po Wi-Fi (Android TV Remote v2): poprawiono format pola 31 (`remote_voice_payload`), które na prawdziwych boxach przenosi surowe bajty PCM zamiast zagnieżdżonej wiadomości z identyfikatorem sesji (poprzednio 5-bajtowy nagłówek przesuwał każdą próbkę 16-bitową o 1 bajt, przez co okno na boxie się otwierało, ale TV nie rozumiało mowy).
- Dodano konfigurację audio w `RemoteVoiceBegin` (16 kHz, mono, PCM 16-bit w paczkach 100 ms bez dopełniania zerami), obsługę kończenia sesji przez TV w polu 31 oraz wydłużono czas na otwarcie Asystenta na wolniejszych boxach.
- W trybie awaryjnym z dyktowaniem telefonu i połączeniem ADB zapytanie trafia teraz bezpośrednio do globalnego wyszukiwania / Asystenta (`GLOBAL_SEARCH`), zamiast próbować wpisywać tekst w nakładkę głosową bez pola tekstowego.

## [1.6.0]

### Dodano
- Sterowanie głosowe w pilocie: przycisk mikrofonu w rzędzie nawigacji (D-pad, Touchpad i mały pilot) oraz przycisk dyktowania w zakładce Klawiatura.
- Po Wi-Fi głos trafia jako strumień PCM 8 kHz prosto do sparowanego TV po lokalnym TLS (protokół Android TV Remote v2, bit `FEATURE_VOICE`), z wizualizacją poziomu dźwięku, obsługą zakończenia po stronie TV i natychmiastowym wyłączeniem mikrofonu po wyjściu z aplikacji.
- Automatyczne przejście na systemowe rozpoznawanie mowy telefonu po Bluetooth, ADB, bez zgody na mikrofon albo gdy TV nie obsługuje strumienia głosowego.

## [1.5.0]

### Dodano
- Folder z paczkami: wskaż go raz, np. Download/Telegram, a przy instalacji zobaczysz z niego paczki od najnowszej, z wyszukiwaniem.

### Zmieniono
- Okno wyboru plików pokazuje też menedżery plików i inne aplikacje, np. Moje pliki na Samsungu i Dysk. Dotyczy instalacji i wysyłania plików na TV.
- Plik wybrany przez menedżer plików da się wgrać ponownie do zamknięcia aplikacji. Do stałego ponownego wgrywania wybierz go w konsoli QA.

## [1.4.0]

### Dodano
- Kreator makr. „Makro dla aplikacji” układa kroki samo po wybraniu aplikacji, np. TiviMate. „Nagraj pilotem” zapisuje to, co robisz na TV, a zamiast klikania po ekranie głównym od razu uruchamia otwartą aplikację.
- W makrze można przytrzymać klawisz i wybrać z listy także strzałki, OK, Wstecz i głośność.

### Zmieniono
- Tryb kina pyta przy pierwszym użyciu, którą aplikację uruchomić, zamiast zawsze otwierać YouTube. Aplikację zmienisz przyciskiem „Zmień” w oknie przed uruchomieniem.
- Kroki makr mają czytelne nazwy zamiast „Polecenie ADB shell”, gdy chodzi o zwolnienie pamięci albo wygaszanie ekranu.

## [1.3.0]

### Dodano
- Bezpieczeństwo (Narzędzia): wykrywa fabryczny backdoor XCPE po nazwie i sumie pliku, wyłącza go i zatrzymuje. Pulpit ostrzega, gdy backdoor działa lub wróci, np. po przywróceniu ustawień fabrycznych.
- Strażnik: przy każdym połączeniu z TV sprawdza, czy zabezpieczony backdoor nadal jest wyłączony, i wyłącza go ponownie, gdy wróci.
- Strażnik na boxie, do włączenia: mała aplikacja na TV, która po każdym starcie i co 15 minut sama wyłącza backdoora, gdy wróci. Działa bez telefonu.
- Przegląd doinstalowanych aplikacji z dużymi uprawnieniami, np. ułatwieniami dostępu, z wyłączaniem jednym dotknięciem.
- Pełne sprawdzenie porównuje pliki wszystkich aplikacji na TV z listą 163 znanych złośliwych plików.
- Sprawdzenie, czy TV łączy się ze znanymi serwerami backdoora.
- Stan Play Protect z włączeniem jednym dotknięciem i opcjonalne blokowanie złośliwych adresów przez DNS Quad9.
- Dowód dla sprzedawcy: model, wersja systemu, ścieżka i suma pliku.
- Podpowiedź przy długiej instalacji: Play Protect mógł zapytać o zgodę na ekranie TV.

### Zmieniono
- Moduł Leelbox L1 rozpoznaje box po wersji systemu, a nie po ilości pamięci, i prowadzi do sprawdzenia backdoora.
- „Przywróć kopię” i skrypt ratunkowy nigdy nie włączają backdoora.
- Debloat chroni usługi Skyworth i Dolby, od których zależą obraz i dźwięk.

### Naprawiono
- Inny ekran główny, np. Projectivy Launcher, działa także na Google TV. Google TV wymusza swój ekran wyższym priorytetem, więc aplikacja pyta o zgodę i wyłącza go. Wyłączony ekran zostaje na liście, a jego wybór przywraca poprzedni stan. Gdy zmiana się nie uda, aplikacja sama ją cofa.
- Lista ekranów głównych nie pokazuje już kreatora konfiguracji, bo wybrany zostawiłby TV w kreatorze.
- Na Androidzie 16 lista ekranów głównych nie pokazuje już składnika, który system sam uśpił.
- Polskie litery wpisywane szybko na przeciążonym TV rzadziej zamieniają się miejscami.
- Na telefonie z Androidem 12 działa łączenie przez ADB i Wi-Fi oraz parowanie kodem.
- Pilot przez Wi-Fi nie łączy się bez końca, gdy usługa pilota na TV się zacięła.

## [1.2.1]

### Dodano
- Przytrzymany przycisk zasilania otwiera menu na telefonie: uśpienie, restart i wyłączenie TV. Restart i wyłączenie wymagają ADB.

### Naprawiono
- Przytrzymana głośność zmienia się teraz cały czas, a nie o jeden krok. Dotyczy pilota przez Wi-Fi, Bluetooth i ADB oraz klawiszy głośności telefonu w małym pilocie.

## [1.2.0]

Nowa nazwa: **Kanapilot**. To ta sama aplikacja co Leelbox Pilot, więc zainstaluje się jako aktualizacja i zachowa ustawienia oraz parowanie.

Instalacja i włączenie ADB na boxie krok po kroku: [po polsku](https://github.com/Jack4B/boxTools#instalacja), [English](https://github.com/Jack4B/boxTools#install).

W Obtainium wybierz plik `kanapilot-…`. Drugi plik to ten sam APK pod dawną nazwą, potrzebny do aktualizacji z 1.1.0.

### Dodano
- Moduły urządzeń: Ustawienia → Moduły urządzeń. Funkcje dla konkretnych modeli są tylko tam, na razie dla Leelbox L1. O moduł dla innego boxa można poprosić przyciskiem na tej liście.

### Zmieniono
- Aplikacja, pliki, folder na zrzuty i dokumentacja mają nową nazwę. Wcześniejsze zrzuty zostają w folderze Leelbox Pilot.
- README jest na stronie głównej po polsku i po angielsku.

## [1.1.0]

Pierwsze publiczne wydanie: uniwersalny pilot do TV boxów z Androidem TV i Google TV.

Instalacja i włączenie ADB na boxie krok po kroku: [po polsku](https://github.com/Jack4B/boxTools/blob/HEAD/README.pl.md#instalacja), [English](https://github.com/Jack4B/boxTools#install).

### Dodano
- Pilot przez Wi-Fi, tak jak w aplikacji Google TV, i przez Bluetooth. Nie wymagają debugowania. ADB służy do pozostałych zadań, a do klawiszy tylko w zastępstwie.
- Nowy układ pilota: D-pad na całą szerokość i dużo większe klawisze. Poziomo D-pad jest pod jednym kciukiem, a reszta pod drugim.
- Obsługa dowolnych TV boxów. Funkcje dla Leelbox L1 to osobny moduł w Ustawieniach, domyślnie wyłączony.
- Aktualizacje w tle z GitHuba, domyślnie wyłączone, z przyciskiem „Sprawdź teraz”.
- Opcjonalne Shizuku: aktualizacje bez pytania, terminal telefonu i wyłączenie oszczędzania baterii jednym dotknięciem.
- Debloat chroni sterowniki producentów układów: Amlogic, Rockchip, Allwinner, MediaTek i innych.

### Naprawiono
- Przytrzymanie przycisku zasilania mogło zrestartować Androida 12, a na nowszych TV wyłączało je bez pytania. Teraz przycisk tylko usypia i budzi TV.
- Klawiatura telefonu zasłaniała pola i przyciski w wysuwanych arkuszach. Teraz arkusz podnosi się nad nią.

### Funkcje
- Pilot, touchpad, pisanie na żywo i wklejanie, podgląd ekranu, zrzuty i nagrania.
- Instalacja APK, XAPK, APKS i APKM, menedżer aplikacji i plików, debloat z cofaniem, opcje programisty, konsola QA, makra, backup i terminal.

### Znane ograniczenia
- Aplikacja nie włączy ADB na boxie, na którym jest wyłączone. README opisuje, jak zrobić to raz na TV.
- Przez ADB polskie litery i emoji wymagają włączenia pomocnika na TV. Schowek wymaga go zawsze, a mysz pomocnika albo Bluetootha.
- Klawisze Ustawienia, Źródło, HDMI i Informacje wymagają połączonego ADB, bo usługa pilota na TV je pomija.
- Bluetootha nie sprawdziliśmy na dwóch prawdziwych urządzeniach.
- Tuż po wyjściu z pola tekstowego klawiatura ekranowa TV może jeszcze przez chwilę przejmować klawisze, więc pierwsze długie OK może nie zadziałać.
- Danych aplikacji (np. logowań) nie da się skopiować bez roota.
- Bez roota Shizuku po restarcie telefonu zwykle trzeba uruchomić ponownie.

## [1.0.0]

Wersja próbna, nieopublikowana.

### Dodano
- Połączenie ADB przez adres IP, wykrywanie mDNS, skan sieci i parowanie kodem. Automatyczne łączenie z zapisaną przystawką.
- Pilot: D-pad z przytrzymaniem, touchpad, pisanie na żywo, wklejanie, skróty, podgląd ekranu, zrzuty i nagrania.
- Opcjonalny pomocnik na TV: polskie litery, emoji, schowek w obie strony i mysz.
- Instalacja APK, XAPK, APKS i APKM ze sprawdzeniem zgodności (ABI Guard), wyborem części i historią.
- Menedżer aplikacji i uprawnień, menedżer plików, terminal.
- Debloat z kopią bazową, podglądem poleceń, cofaniem i skryptami ratunkowymi.
- Opcje programisty i ekrany ustawień ukryte w menu przystawki.
- Konsola QA, makra, backup, pamięć i procesy, sieć, obraz i kodeki, launcher, prywatny DNS, wygaszacz, zasilanie.
- Widżety, kafelek szybkich ustawień, mały pilot, motywy jasny, ciemny i AMOLED, polski i angielski.
