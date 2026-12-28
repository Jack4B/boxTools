# ADR-008: Wydania i podpis

Status: do akceptacji

- Tag `vX.Y.Z`: podpisany release, `leelbox-pilot-<wersja>.apk` i `SHA256SUMS`.
- Push na gałąź roboczą: pre-release podpisany tym samym kluczem, żeby Obtainium mogło aktualizować między kanałami.
- Klucz podpisu wyłącznie w GitHub Secrets. Repozytorium jest publiczne, więc klucza nie ma ani w kodzie, ani w artefaktach.
- Gdy sekretów brak, workflow buduje i testuje, ale **nie publikuje**. APK podpisany przypadkowym kluczem zablokowałby późniejsze aktualizacje.
