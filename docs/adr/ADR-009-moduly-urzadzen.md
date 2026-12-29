# ADR-009: Moduły urządzeń

Status: zaakceptowane

- Aplikacja jest uniwersalna: rdzeń nie zna żadnego modelu i działa na wartościach odczytanych z boxa.
- Funkcja dla jednego modelu trafia do modułu: wpis w `DeviceModule` (identyfikator, nazwa, warunek zgodności) i dwa teksty w `ModuleTexts.kt`. Kompilator nie przepuści modułu bez opisu, a lista w Ustawieniach i baner na pulpicie powstają z tego samego wpisu.
- Moduły są domyślnie wyłączone i widać je tylko w Ustawienia → Moduły urządzeń.
- Moduł włączony na innym boxie ostrzega, ale niczego nie blokuje.
- Prośby o moduły zbiera [formularz](../../.github/ISSUE_TEMPLATE/modul.yml). Gdy moduł będzie potrzebował czegoś więcej niż opis i skrót, dostanie własny ekran. Zapas na przyszłość bez użytkownika nie powstaje.

## Nazwa i zgodność

Od wersji 1.2.0 aplikacja nazywa się Kanapilot. Dawne `leelboxpilot` zostaje w miejscach, których nie widać, a których zmiana coś by popsuła:

| Miejsce | Skutek zmiany |
|---|---|
| identyfikator pakietu i nazwy klas | osobna aplikacja zamiast aktualizacji, utrata ustawień i widżetów |
| nazwa w certyfikacie pilota Wi-Fi | ponowne parowanie każdego TV |
| druga kopia APK w wydaniu | 1.1.0 nie znajdzie aktualizacji |
