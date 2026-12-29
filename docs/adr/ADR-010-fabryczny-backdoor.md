# ADR-010: Fabryczny backdoor

Status: zaakceptowane

- Dotyczy boxów wielu marek, więc wykrywanie działa bez modułu. Moduł Leelbox L1 tylko prowadzi na ten sam ekran.
- **Dowodem jest suma SHA-256**, nazwa pakietu to podejrzenie. `com.oemservice` może być na innym boxie zwykłą usługą.
- Lista w `core/tools/src/main/resources/security/xcpe.txt` obejmuje tylko pliki, które raporty Google i Synthient opisują jako backdoora, serwer pośredniczący lub automat klikający. Launchery, odtwarzacze i usługi Skyworth z tych raportów pominięto, bo ich wyłączenie psuje box.
- Połączenia porównujemy tylko z adresami serwerów z raportu Google. Sam port 3885–3887 to za mało, bo używają go też inne programy.
- ShizuWall i podobne zapory bez VPN odpadają: polecenia `cmd connectivity set-chain3-enabled` nie ma w Androidzie 12 ani 13.
- Lista jest w aplikacji i nie pobiera się z internetu. Wersja spoza listy przejdzie więc niezauważona, i ekran to mówi.
- **Zabezpieczenie to `pm disable-user` i `am force-stop`, bez odinstalowania.** Według Google odinstalowany XCPE wraca po restarcie z partycji `/oem`, a `markPackageUninstalledForUserLPw` w Androidzie 12 kasuje przy okazji wyłączenie, więc wróciłby włączony. Aplikacja nie usuwa pliku z partycji systemowej, bo wymagałoby to roota i odblokowanego bootloadera.
- Pierwsza zmiana wymaga dotknięcia przycisku. Strażnik przy łączeniu wyłącza ponownie tylko pakiety, które ktoś zabezpieczył na tym samym boxie. Lista jest w ustawieniach jako „urządzenie|pakiet”, a „Włącz z powrotem” usuwa z niej pakiet.
- **Strażnik na boxie (`:tv-guard`) jest opcjonalny.** Zwykła aplikacja nie dostanie uprawnienia do wyłączania innych, więc łączy się z adbd tego samego urządzenia pod stałym adresem 127.0.0.1:5555. Zgodę daje człowiek na ekranie TV.
  - Ma przez to na stałe dostęp powłoki do TV, dlatego nic nie przyjmuje z zewnątrz: ekran ignoruje dane z intencji, a listę pakietów czyta z `settings global`, które zmieni tylko ADB albo system.
  - Nie ma stale działającej usługi. `JobScheduler` budzi go po starcie i co 15 minut, a z adbd łączy się po starcie, raz dziennie (Android zapomina zgodę nieużywaną przez tydzień) i wtedy, gdy ma coś do wyłączenia.
  - Po odmowie nie pyta ponownie w tle, bo okno zasłaniałoby TV.
  - Backdoor z uprawnieniami systemu mógłby odinstalować strażnika. To ochrona przed powrotem, a nie granica bezpieczeństwa.
- Przegląd uprawnień nie ocenia aplikacji. Pokazuje fakty i pozwala wyłączyć.
- Kopia zrobiona przed zabezpieczeniem pamięta backdoora jako włączonego, dlatego przywracanie i skrypty ratunkowe pomijają znane pakiety.
- Prywatny DNS Quad9 jest domyślnie wyłączony: przekazuje nazwy domen innej firmie, a połączeń po adresie IP nie zatrzyma.
