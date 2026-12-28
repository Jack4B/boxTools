# ADR-005: Baza debloat

Status: do akceptacji

## Decyzja
Wersjonowany plik `debloat.json` w APK: pakiet, opis PL/EN, poziom (Zalecane / Zaawansowane / Ekspert / Niebezpieczne), skutek wyłączenia. Opisy piszemy sami, bez kopiowania list UAD (GPL-3.0). Własną listę można zaimportować z pliku. Niczego nie pobieramy z internetu.

## Zabezpieczenia
- Lista chroniona jest w kodzie, nie w JSON, więc import jej nie osłabi.
- Dodatkowo chronione są pakiety wykryte na żywo: aktywny launcher, klawiatura, WebView i instalator.
- Pakiet spoza bazy ma poziom „Nieznane” i nie wchodzi do profili „Lekki” i „Zalecany”.
- Bez snapshotu bazowego przycisk „Zastosuj” jest nieaktywny.
- Domyślnie `pm disable-user --user 0`.
