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
    // Odcisk systemu z prawdziwego L1: Leelbox/HPR322-Leelbox/RMQ:12/… Sama płytka RMQ jest też w boxach innych marek.
    LEELBOX_L1("leelbox_l1", "Leelbox L1", { "/HPR322-Leelbox/" in it.fingerprint }),
}
