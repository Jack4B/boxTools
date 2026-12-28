package io.github.jack4b.leelboxpilot.tools

import io.github.jack4b.leelboxpilot.adb.AdbConnection

data class SettingChange(val namespace: String, val key: String, val before: String?, val after: String?)

/** Ustawienia systemu (`settings list`). Czytamy wszystkie, zapisujemy tylko znane i bezpieczne. */
object DeviceSettings {
    val NAMESPACES = listOf("system", "secure", "global")

    /**
     * Klucze, które wolno przywrócić: wygląd, wygaszacz, dźwięk i DNS. Nie ma tu niczego, co mogłoby
     * odciąć dostęp do przystawki (ADB, Wi-Fi, klawiatura, blokady).
     */
    val RESTORABLE: Set<Pair<String, String>> = setOf(
        "system" to "screen_off_timeout", "system" to "font_scale", "system" to "sound_effects_enabled", "system" to "time_12_24",
        "secure" to "screensaver_enabled", "secure" to "screensaver_components", "secure" to "screensaver_activate_on_sleep",
        "secure" to "sleep_timeout", "secure" to "attentive_timeout",
        "global" to "window_animation_scale", "global" to "transition_animation_scale", "global" to "animator_duration_scale",
        "global" to "private_dns_mode", "global" to "private_dns_specifier", "global" to "stay_on_while_plugged_in",
        "global" to "encoded_surround_output",
    )

    suspend fun read(connection: AdbConnection): Map<String, Map<String, String>> =
        NAMESPACES.zip(connection.batch(*NAMESPACES.map { "settings list $it" }.toTypedArray())).associate { (name, text) -> name to parse(text) }

    private val KEY = Regex("[A-Za-z0-9_.:/-]+")

    fun parse(text: String): Map<String, String> = text.lineSequence()
        .filter { '=' in it && KEY.matches(it.substringBefore('=')) }
        .associate { it.substringBefore('=') to it.substringAfter('=') }

    fun diff(before: Map<String, Map<String, String>>, after: Map<String, Map<String, String>>): List<SettingChange> =
        NAMESPACES.flatMap { name ->
            val a = before[name].orEmpty()
            val b = after[name].orEmpty()
            (a.keys + b.keys).sorted().filter { a[it] != b[it] }.map { SettingChange(name, it, a[it], b[it]) }
        }

    fun isRestorable(change: SettingChange) = (change.namespace to change.key) in RESTORABLE

    /** Polecenia cofające [changes] do wartości `before`, wyłącznie dla kluczy z białej listy. */
    fun restoreCommands(changes: List<SettingChange>): List<String> = changes.filter(::isRestorable).map { c ->
        val value = c.before
        if (value == null || value == "null") "settings delete ${c.namespace} ${c.key}" else "settings put ${c.namespace} ${c.key} ${Shell.quote(value)}"
    }
}
