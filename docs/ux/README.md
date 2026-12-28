# Makiety i przepływy

![Przegląd ekranów](mockups/00-przeglad.png)

Makiety pokazują układ, hierarchię i teksty. Dane na nich są przykładowe.

## Zasady

- Jedna główna akcja na ekran, w zasięgu kciuka. Akcje rzadkie są w arkuszu od dołu.
- Kolor domyślny: morska zieleń, a bursztyn to druga seria danych i ostrzeżenia. Dynamic Color do włączenia w ustawieniach. Motywy: systemowy, jasny, ciemny, AMOLED.
- Stan nigdy nie zależy od samego koloru: zawsze jest też ikona i tekst.
- Dane techniczne (pakiety, adresy, polecenia) pismem o stałej szerokości.
- Wybrany segment i naciśnięty klawisz zmieniają kształt ze sprężyną. Przy wyłączonych animacjach systemowych zmiana jest natychmiastowa.
- Cele dotykowe ≥ 48 dp, kontrast AA, opisy TalkBack, każdy gest ma odpowiednik w przycisku.

## Mapa nawigacji

```mermaid
flowchart TD
  Start{Zapisana przystawka?} -- nie --> Welcome[Powitanie i prywatność] --> Find[Znajdź przystawkę]
  Start -- tak --> Dash
  Find --> Pair[Parowanie kodem] --> Dash
  Find --> Auth[Czekam na zgodę na TV] --> Dash
  Dash[Pulpit] --- Remote[Pilot] --- Apps[Aplikacje] --- Files[Pliki] --- Tools[Narzędzia]
  Dash --> Settings[Ustawienia]
  Dash --> Find
  Remote --> Full[Podgląd pełnoekranowy]
  Apps --> AppSheet[Arkusz aplikacji] --> Perms[Uprawnienia i AppOps]
  Apps --> Guard[ABI Guard] --> Install[Postęp] --> Result[Uruchom / Logcat]
  Share([Udostępnij z innej aplikacji]) --> Guard
  Files --> Guard
  Files --> Term[Terminal]
  Files --> Editor[Edytor tekstu]
  Tools --> Debloat --> Dry[Dry-Run] --> Report[Wynik] --> Rollback
  Tools --> QA[Logcat] --> Zip[Raport .zip/.md]
  Tools --> Macros[Makra]
  Tools --> Backup
  Tools --> Mem[Pamięć i procesy]
  Tools --> Net[Sieć]
  Tools --> Codec[Obraz i kodeki]
  Tools --> Sys[System]
  Tile([Kafelek / widżet]) --> Remote
```

## Stany ekranów

| Ekran | Ładowanie | Pusto | Błąd |
|---|---|---|---|
| Znajdź przystawkę | wiersze shimmer, postęp skanu z „Przerwij” | „Nie widać przystawek” + Wpisz adres IP | brak Wi-Fi, brak zgody na sieć lokalną, adres publiczny zablokowany |
| Zgoda na TV | „Na TV pojawiło się pytanie. Zaznacz «Zawsze zezwalaj» i wybierz OK” | nie dotyczy | odrzucono lub minął czas + Spróbuj ponownie |
| Pulpit | wartości shimmer | brak przystawki: przejście do wyszukiwania | „Połączenie przerwane, łączę ponownie (2)”; ostatnie dane przygaszone |
| Pilot | klawisze aktywne od razu | nie dotyczy | klawisze nieaktywne + pasek „Brak połączenia” |
| Podgląd ekranu | „Uruchamiam podgląd” | nie dotyczy | tryb zrzutów albo „Ekran chroniony przez aplikację” |
| Aplikacje | 8 wierszy shimmer | „Brak aplikacji w tym filtrze” | treść błędu `pm` + Ponów |
| ABI Guard | „Sprawdzam paczkę” | nie dotyczy | „Plik jest uszkodzony lub nie jest paczką aplikacji” |
| Pliki | wiersze shimmer | „Ten folder jest pusty” + Wyślij z telefonu | „Brak dostępu do tego folderu” |
| Logcat | „Czekam na wpisy” | „Żaden wpis nie pasuje do filtra” | przerwany strumień + Wznów |
| Debloat | odczyt pakietów | „Nic do wyłączenia w tym profilu” | wynik każdego polecenia osobno |
| Makra, Backup | shimmer | zachęta z jedną akcją | krok, na którym stanęło, i powód |

## Makiety

| Ekran | Plik |
|---|---|
| Połączenie | [01](mockups/01-polaczenie.png) |
| Pulpit | [02](mockups/02-pulpit.png) |
| Pilot | [03](mockups/03-pilot.png) |
| Podgląd i touchpad | [04](mockups/04-ekran.png) |
| Aplikacje | [05](mockups/05-aplikacje.png) |
| ABI Guard | [06](mockups/06-abi-guard.png) |
| Pliki i terminal | [07](mockups/07-pliki.png) |
| Debloat | [08](mockups/08-debloat.png) |
| Konsola QA | [09](mockups/09-qa.png) |
| Narzędzia, AMOLED | [10](mockups/10-narzedzia.png) |
