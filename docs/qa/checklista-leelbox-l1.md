# Checklista QA: Leelbox L1 + realme GT 7T

Wypełnia właściciel na prawdziwym sprzęcie. Wyniki: OK / BŁĄD / N.D. Żaden punkt nie jest jeszcze sprawdzony na Leelbox L1. Na emulatorach (telefon z Androidem 17 i Google TV 12) CI sprawdza połączenie, zgodę na TV, pilota, pisanie, podgląd, opcje programisty i otwieranie ekranów.

| # | Test | Wynik | Uwagi |
|---|---|---|---|
| 1 | Wykrycie przez mDNS oraz IP:5555 (Ethernet i Wi-Fi) | | |
| 2 | Pierwsza zgoda na TV, potem połączenie bez pytania | | |
| 3 | Pilot: wszystkie klawisze, touchpad, polskie znaki, schowek | | |
| 3a | Pilot Wi-Fi: parowanie kodem, przytrzymanie strzałki, polskie znaki, powrót po uśpieniu TV | | |
| 3b | Pilot Bluetooth: parowanie, klawisze, mysz, powrót po restarcie aplikacji | | |
| 3c | Przytrzymany przycisk zasilania i od razu Home: TV tylko zasypia, bez restartu | | |
| 4 | Zrzut, nagranie, podgląd na żywo | | |
| 5 | APK armeabi-v7a: instalacja; tylko arm64-v8a: blokada; XAPK: właściwe splity | | |
| 6 | Wyłącz, włącz, force-stop, zapis APK, uprawnienia | | |
| 7 | Plik > 500 MB w obie strony, prędkość LAN i Wi-Fi | | |
| 8 | Debloat: snapshot, wyłączenie 1 aplikacji, rollback, weryfikacja | | |
| 9 | Logcat po pakiecie, eksport raportu | | |
| 10 | Praca w tle na ColorOS 17, reconnect po zmianie sieci | | |
| 11 | Włączenie opcji programisty i otwarcie ich ekranu na TV; lista ukrytych ustawień | | |
| 12 | Tryb samolotowy: czytelny komunikat, brak awarii | | |
