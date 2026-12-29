# Wydania

## Jednorazowo: klucz podpisu

Wszystkie wersje musi podpisywać ten sam klucz. Utrata klucza oznacza, że aktualizacja wymaga odinstalowania aplikacji, więc zachowaj jego kopię poza GitHubem.

1. Utwórz klucz:
   ```sh
   keytool -genkeypair -v -keystore pilot.keystore -storetype PKCS12 -alias pilot \
     -keyalg RSA -keysize 4096 -validity 10000 -dname "CN=Jack4B"
   ```
2. Zamień plik na tekst: `base64 -w0 pilot.keystore` (macOS: `base64 -i pilot.keystore`).
3. W repozytorium otwórz Settings → Secrets and variables → Actions i dodaj:

| Sekret | Wartość |
|---|---|
| `SIGNING_KEYSTORE_BASE64` | tekst z kroku 2 |
| `SIGNING_STORE_PASSWORD` | hasło podane w kroku 1 |
| `SIGNING_KEY_ALIAS` | `pilot` |
| `SIGNING_KEY_PASSWORD` | to samo hasło |

Bez tych sekretów workflow zatrzymuje się i niczego nie publikuje.

## Nowa wersja

1. Zmień `pilot.version` w `gradle.properties` i dopisz sekcję w `CHANGELOG.md`.
2. Po zielonym CI utwórz tag: `git tag v1.0.0 && git push origin v1.0.0`. Bez komputera: Releases → Draft a new release → wpisz nowy tag → Publish release. Opis i pliki doda workflow.
3. Workflow „Wydanie” sprawdza zgodność tagu z wersją, uruchamia testy, podpisuje APK i publikuje `kanapilot-<wersja>.apk` (i jego kopię pod dawną nazwą) oraz `SHA256SUMS`.

Wersję testową publikuje ręczne uruchomienie workflow (Actions → Wydanie → Run workflow). Jest oznaczona jako pre-release i podpisana tym samym kluczem.
