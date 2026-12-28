package io.github.jack4b.leelboxpilot.tools

/**
 * Ekrany ustawień Androida, do których producenci przystawek często nie dają wejścia z menu.
 * Sam ekran zwykle nadal jest w systemie, więc da się go otworzyć przez ADB.
 */
enum class SettingsScreen(val action: String) {
    ALL("android.settings.SETTINGS"),
    DEVELOPER("android.settings.APPLICATION_DEVELOPMENT_SETTINGS"),
    NETWORK("android.settings.WIFI_SETTINGS"),
    BLUETOOTH("android.settings.BLUETOOTH_SETTINGS"),
    DISPLAY("android.settings.DISPLAY_SETTINGS"),
    SOUND("android.settings.SOUND_SETTINGS"),
    APPS("android.settings.MANAGE_ALL_APPLICATIONS_SETTINGS"),
    STORAGE("android.settings.INTERNAL_STORAGE_SETTINGS"),
    UNKNOWN_SOURCES("android.settings.MANAGE_UNKNOWN_APP_SOURCES"),
    OVERLAY("android.settings.action.MANAGE_OVERLAY_PERMISSION"),
    USAGE_ACCESS("android.settings.USAGE_ACCESS_SETTINGS"),
    ACCESSIBILITY("android.settings.ACCESSIBILITY_SETTINGS"),
    KEYBOARD("android.settings.INPUT_METHOD_SETTINGS"),
    LANGUAGE("android.settings.LOCALE_SETTINGS"),
    DATE("android.settings.DATE_SETTINGS"),
    LOCATION("android.settings.LOCATION_SOURCE_SETTINGS"),
    SECURITY("android.settings.SECURITY_SETTINGS"),
    ACCOUNTS("android.settings.SYNC_SETTINGS"),
    HOME("android.settings.HOME_SETTINGS"),
    UPDATE("android.settings.SYSTEM_UPDATE_SETTINGS"),
    ABOUT("android.settings.DEVICE_INFO_SETTINGS");

    val openCommand get() = "am start -a $action"

    companion object {
        val FIND = entries.joinToString("; ") { "echo \"${it.name} \$(cmd package resolve-activity --brief --user 0 -a ${it.action} | tail -n 1)\"" }

        /** Pomija brakujące ekrany oraz zaślepki, które otwierają się i nic nie robią. */
        fun parse(text: String): List<SettingsScreen> {
            val found = text.lineSequence().map { it.trim().split(' ', limit = 2) }.filter { it.size == 2 }.associate { it[0] to it[1] }
            return entries.filter { screen -> found[screen.name]?.let { '/' in it && "Stub" !in it && "ResolverActivity" !in it } == true }
        }
    }
}

/** Opcje programisty sterowane z telefonu. Działają także tam, gdzie producent wyciął sam ekran. */
enum class DeveloperOption(val namespace: String, val key: String, private val on: String, private val off: String) {
    MENU("global", "development_settings_enabled", "1", "0"),

    /** 7 = przy każdym rodzaju zasilania. Przystawka jest zasilana zawsze, więc ekran nigdy nie zgaśnie. */
    STAY_AWAKE("global", "stay_on_while_plugged_in", "7", "0"),
    SHOW_TOUCHES("system", "show_touches", "1", "0"),
    POINTER_LOCATION("system", "pointer_location", "1", "0");

    fun set(enabled: Boolean) = "settings put $namespace $key ${if (enabled) on else off}"
}

data class DeveloperState(val enabled: Set<DeveloperOption>, val animationScale: Float)

object DeveloperOptions {
    private val ANIMATIONS = listOf("window_animation_scale", "transition_animation_scale", "animator_duration_scale")
    val SCALES = listOf(0f, 0.5f, 1f)

    val STATE = (DeveloperOption.entries.map { "${it.namespace} ${it.key}" } + "global ${ANIMATIONS[0]}").joinToString("; ") { "echo \"\$(settings get $it)\"" }

    fun parse(text: String): DeveloperState {
        val values = text.trim().lines().map(String::trim)
        return DeveloperState(
            DeveloperOption.entries.filterIndexed { i, _ -> (values.getOrNull(i)?.toIntOrNull() ?: 0) != 0 }.toSet(),
            values.getOrNull(DeveloperOption.entries.size)?.toFloatOrNull() ?: 1f,
        )
    }

    fun setAnimations(scale: Float): String {
        require(scale in 0f..10f) { "Nieprawidłowa skala" }
        return ANIMATIONS.joinToString("; ") { "settings put global $it $scale" }
    }
}
