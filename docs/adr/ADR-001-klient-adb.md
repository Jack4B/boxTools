# ADR-001: Klient ADB

Status: zaakceptowane

## Decyzja
Własny moduł `:core:adb` w czystym Kotlinie, bez bibliotek natywnych.

## Porównanie
| Kryterium | `dadb` 2.0.0 | Własny moduł | Binarne `adb` |
|---|---|---|---|
| TLS (Wireless debugging) | brak | tak | tak |
| Parowanie kodem | brak | tak | tak |
| `shell,v2`, `sync`, instalacja | tak | tak | tak |
| Kod natywny | nie | nie | tak, osobny dla każdego ABI |
| Test na atrapie | częściowo | pełny | nie |

Zawartość `dadb` sprawdzono w artefakcie z Maven Central: nie ma klas TLS ani parowania.

## Szczegóły
- Handshake: `CNXN` → `AUTH` (podpis RSA tokenu, potem klucz publiczny) albo `STLS` → TLS 1.3 z certyfikatem klienta.
- Parowanie: TLS 1.3, eksport klucza sesji, SPAKE2 na Ed25519 zgodny z BoringSSL, HKDF-SHA256, AES-128-GCM.
- SPAKE2 piszemy sami, bo Android nie ma publicznego API. Poprawność potwierdza test z oficjalnym klientem `adb pair`.

## Konsekwencje
Więcej kodu do utrzymania. W zamian APK bez `.so` i pełna kontrola nad timeoutami, anulowaniem i adresami.
