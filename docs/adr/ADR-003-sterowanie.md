# ADR-003: Sterowanie i tekst

Status: zaakceptowane

## Decyzja
1. **Domyślnie** polecenia `input keyevent`, `input tap`, `input swipe`, `input text`. Klawisze idą jedną kolejką, więc zachowują kolejność, a szybkie zmiany tekstu łączą się w jedno polecenie.
2. **Opcjonalnie pomocnik**: własny mały plik `.dex` wysyłany do `/data/local/tmp` i uruchamiany przez `app_process`. Włącza go użytkownik na osobnym ekranie zgody.

## Po co pomocnik
`input text` składa tekst z mapy klawiszy, na której nie ma polskich znaków, a powłoka Androida 12 nie ma polecenia do schowka. Pomocnik działa jako użytkownik `shell` i daje:
- wklejanie dowolnego tekstu,
- schowek w obie strony,
- szybsze zdarzenia klawiszy i dotyku.

Nie jest aplikacją: nie ma go na liście pakietów, nie dostaje uprawnień i kończy się razem z połączeniem. Przycisk „Usuń pomocnika” kasuje plik.

Bez pomocnika UI wysyła zwykły tekst i oznacza wprost, czego nie da się wpisać.

## Odrzucone
Google TV Remote v2: osobne parowanie i protokół, a schowka i tak nie obsłuży. Możliwe rozszerzenie po 1.0.
