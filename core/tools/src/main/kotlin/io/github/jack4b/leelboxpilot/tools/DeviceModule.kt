package io.github.jack4b.leelboxpilot.tools

/**
 * Dodatek dla jednego modelu boxa, domyślnie wyłączony. Aplikacja działa bez niego na każdym urządzeniu.
 *
 * Nowy model to wpis tutaj i jego opis w `ModuleTexts.kt`. Bez opisu aplikacja się nie skompiluje.
 *
 * @property id zapisywany w ustawieniach, więc nie wolno go zmieniać.
 * @property matches czy połączona przystawka ma parametry tego modelu.
 */
enum class DeviceModule(val id: String, val device: String, val matches: (DeviceSpecs) -> Boolean) {
    // System widzi mniej niż 4 GB, bo część rezerwuje układ graficzny.
    LEELBOX_L1("leelbox_l1", "Leelbox L1", { it.abis.firstOrNull() == "armeabi-v7a" && it.sdk == 31 && it.ramBytes in 3_000_000_000..4_400_000_000 }),
}
