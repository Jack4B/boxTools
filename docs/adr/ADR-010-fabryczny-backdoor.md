# ADR-010: Fabryczny backdoor

Status: zaakceptowane

- Dotyczy boxów wielu marek, więc wykrywanie działa bez modułu. Moduł Leelbox L1 tylko prowadzi na ten sam ekran.
- **Dowodem jest suma SHA-256**, nazwa pakietu to podejrzenie. `com.oemservice` może być na innym boxie zwykłą usługą.
- Lista w `core/tools/src/main/resources/security/xcpe.txt` obejmuje tylko pliki, które raport Synthient opisuje jako backdoora, serwer pośredniczący lub automat klikający. Launchery, odtwarzacze i usługi Skyworth z tego samego raportu pominięto, bo ich wyłączenie psuje box.
- Lista jest w aplikacji i nie pobiera się z internetu. Wersja spoza listy przejdzie więc niezauważona, i ekran to mówi.
- **Zabezpieczenie**: zatrzymanie, `pm disable-user` i `pm uninstall -k --user 0`. Samo wyłączenie może cofnąć aplikacja z uprawnieniami systemu. Aplikacja nie usuwa pliku z partycji systemowej, bo wymagałoby to roota i odblokowanego bootloadera.
- Zmiana wymaga dotknięcia przycisku. Przy łączeniu aplikacja tylko czyta.
- Kopia zrobiona przed zabezpieczeniem pamięta backdoora jako włączonego, dlatego przywracanie i skrypty ratunkowe pomijają znane pakiety.
- Prywatny DNS Quad9 jest domyślnie wyłączony: przekazuje nazwy domen innej firmie, a połączeń po adresie IP nie zatrzyma.
