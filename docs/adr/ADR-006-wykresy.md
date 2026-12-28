# ADR-006: Wykresy

Status: zaakceptowane

Własny komponent na Compose `Canvas`. Potrzebujemy jednego typu: linii z ostatnich 5 minut. Vico daje osie, przewijanie i znaczniki, których nie użyjemy, a dokłada zależność i czas kompozycji przy odświeżaniu co 2 s. Jeśli dojdą wykresy z interakcją, wrócimy do Vico.
