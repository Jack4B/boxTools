# ADR-004: Przechowywanie klucza ADB

Status: zaakceptowane

## Decyzja
Klucz RSA 2048 powstaje na telefonie. Część prywatna jest szyfrowana AES-256-GCM kluczem z Android Keystore (StrongBox, a gdy go brak TEE) i zapisywana w `noBackupFilesDir`. `allowBackup="false"` oraz `dataExtractionRules` wykluczają ją z kopii.

## Dlaczego nie RSA bezpośrednio w Keystore
Ten sam klucz podpisuje gotowy skrót SHA-1 w ADB AUTH i służy jako certyfikat klienta TLS 1.3 (RSA-PSS). Zestaw dozwolonych trybów różni się między implementacjami Keystore, co groziłoby awarią na części telefonów. Klucz opakowany działa wszędzie.

## Konsekwencja
Odszyfrowany klucz jest w pamięci procesu na czas połączenia. Reset klucza w ustawieniach wymaga ponownej zgody na TV.
