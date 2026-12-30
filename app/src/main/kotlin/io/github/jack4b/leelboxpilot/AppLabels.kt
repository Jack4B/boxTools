package io.github.jack4b.leelboxpilot

import io.github.jack4b.leelboxpilot.adb.AdbException
import io.github.jack4b.leelboxpilot.data.HelperState
import io.github.jack4b.leelboxpilot.tools.DebloatDatabase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.io.File
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/** Nazwy i ikony aplikacji z TV. Pewne nazwy daje pomocnik; bez niego zgadujemy z nazwy pakietu. */
class AppLabels(scope: CoroutineScope, private val iconDirectory: File, private val helper: StateFlow<HelperState>) {
    private val _names = MutableStateFlow<Map<String, String>>(emptyMap())
    val names: StateFlow<Map<String, String>> = _names.asStateFlow()

    private val missing = ConcurrentHashMap.newKeySet<String>()
    private val limit = Semaphore(2)

    init {
        scope.launch {
            helper.collectLatest { state ->
                if (state is HelperState.Ready) refresh(state)
            }
        }
    }

    suspend fun refresh() {
        (helper.value as? HelperState.Ready)?.let { refresh(it) }
    }

    private suspend fun refresh(state: HelperState.Ready) = try {
        _names.value = state.helper.apps().associate { it.packageName to it.label }
        missing.clear()
    } catch (_: AdbException) {
        // Zostają dotychczasowe nazwy.
    }

    fun name(packageName: String, names: Map<String, String> = _names.value): String =
        names[packageName]?.takeIf { it.isNotBlank() && it != packageName } ?: guess(packageName)

    /** PNG z pamięci podręcznej albo z TV. null, gdy ikony nie da się pobrać. */
    suspend fun icon(packageName: String, version: Long): File? {
        val file = File(iconDirectory, "$packageName-$version.png")
        if (file.exists()) return file
        val ready = helper.value as? HelperState.Ready ?: return null
        if (packageName in missing) return null
        return limit.withPermit {
            try {
                val png = ready.helper.icon(packageName)
                iconDirectory.mkdirs()
                val temporary = File(iconDirectory, "$packageName.part")
                temporary.writeBytes(png)
                temporary.renameTo(file)
                file
            } catch (_: AdbException) {
                missing += packageName
                null
            }
        }
    }

    companion object {
        /** Części systemu, których nazwy pakietów i procesów nic nie mówią. Obejmuje też procesy podrzędne. */
        private val WELL_KNOWN = listOf(
            Triple("com.google.android.gms", "Usługi Google Play", "Google Play services"),
            Triple("com.google.android.gsf", "Usługi Google", "Google services"),
            Triple("com.android.vending", "Sklep Play", "Play Store"),
            Triple("com.google.android.apps.tv.launcherx", "Ekran główny Google TV", "Google TV home"),
            Triple("com.google.android.tvlauncher", "Ekran główny Android TV", "Android TV home"),
            Triple("com.android.systemui", "Interfejs systemu", "System UI"),
            Triple("com.android.tv.settings", "Ustawienia", "Settings"),
            Triple("com.android.providers.media", "Biblioteka multimediów", "Media library"),
            Triple("com.google.android.providers.media.module", "Biblioteka multimediów", "Media library"),
            Triple("com.android.bluetooth", "Bluetooth", "Bluetooth"),
            Triple("com.google.android.webview", "WebView", "WebView"),
            Triple("com.google.android.packageinstaller", "Instalator pakietów", "Package installer"),
            Triple("com.google.android.permissioncontroller", "Uprawnienia", "Permissions"),
            Triple("com.google.android.youtube.tv", "YouTube", "YouTube"),
            Triple("ar.tvplayer.tv", "TiviMate", "TiviMate"),
            Triple("com.google.android.youtube.tvmusic", "YouTube Music", "YouTube Music"),
        )
        private val GENERIC = setOf("com", "org", "net", "io", "pl", "tv", "android", "app", "apps", "google", "mobile", "client", "main", "free", "androidtv", "leanback", "atv")

        fun guess(packageName: String, polish: Boolean = Locale.getDefault().language == "pl"): String {
            WELL_KNOWN.firstOrNull { packageName == it.first || packageName.startsWith("${it.first}.") }?.let { return if (polish) it.second else it.third }
            DebloatDatabase.builtIn.entries.firstOrNull { it.packageName == packageName }?.let { return (if (polish) it.pl else it.en).name }
            val parts = packageName.split('.')
            val best = parts.drop(1).lastOrNull { it.lowercase() !in GENERIC } ?: parts.last()
            return best.replace('_', ' ').replaceFirstChar { it.titlecase() }
        }
    }
}
