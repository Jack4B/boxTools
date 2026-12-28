# ADR-007: Moduły, DI, nawigacja

Status: zaakceptowane

- **8 modułów zamiast 22.** Granica biegnie tam, gdzie coś daje: między czystym JVM a Androidem. Ekrany są pakietami `feature.*` w `:app`. Wydzielenie ich później to przeniesienie katalogu.
- **DI ręczne** (`AppGraph`). Graf ma kilkanaście obiektów o jednym cyklu życia, więc Hilt dodałby generowanie kodu bez zysku.
- **Navigation 3** 1.2.2 (stabilna): trasy `@Serializable`, stos jako zwykła lista, Predictive Back wbudowany.
