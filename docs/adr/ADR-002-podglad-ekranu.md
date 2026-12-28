# ADR-002: Podgląd i nagrywanie ekranu

Status: zaakceptowane

## Decyzja
Podgląd na żywo: `screenrecord --output-format=h264 -` przez `exec:`, dekodowanie w `MediaCodec` na telefonie. Zrzut: `screencap -p` przez `exec:`. Nagranie: `screenrecord` do pliku na TV i pobranie przez `sync:`. Na TV niczego nie instalujemy.

## Ograniczenia pokazane w UI
- Android 12 kończy `screenrecord` po 180 s. Podgląd wznawia się sam, a nagranie ma widoczny licznik.
- Brak dźwięku.
- Obraz chroniony DRM jest czarny.
- Gdy strumień H.264 nie ruszy, podgląd przechodzi na serię zrzutów `screencap`.

## Odrzucone
Serwer w stylu scrcpy: mniejsze opóźnienie i dźwięk, ale wymaga stałego komponentu na TV. Do rozważenia po wersji 1.0.
