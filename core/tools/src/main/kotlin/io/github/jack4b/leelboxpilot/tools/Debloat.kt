package io.github.jack4b.leelboxpilot.tools

import io.github.jack4b.leelboxpilot.adb.AdbConnection
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
enum class RiskLevel {
    @SerialName("recommended") RECOMMENDED,
    @SerialName("advanced") ADVANCED,
    @SerialName("expert") EXPERT,
    @SerialName("unsafe") UNSAFE,
}

@Serializable
data class DebloatEntry(
    @SerialName("package") val packageName: String,
    val level: RiskLevel,
    val pl: Text,
    val en: Text,
    /** Należy też do najostrożniejszego profilu „Lekki”. */
    val light: Boolean = false,
) {
    @Serializable
    data class Text(val name: String, val effect: String)
}

@Serializable
data class DebloatDatabase(val version: Int, val entries: List<DebloatEntry>) {
    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        val builtIn: DebloatDatabase by lazy {
            parse(DebloatDatabase::class.java.getResource("/debloat/database.json")!!.readText())
        }

        /** Rzuca IllegalArgumentException przy błędnym pliku. */
        fun parse(text: String): DebloatDatabase = json.decodeFromString<DebloatDatabase>(text).also { db ->
            db.entries.forEach { Shell.pkg(it.packageName) }
        }
    }
}

/**
 * Lista chroniona. Jest w kodzie, więc żaden importowany plik jej nie osłabi. Sprawdza ją zarówno
 * ekran, jak i [DebloatPlan], przez który przechodzi każde polecenie.
 */
class BootloopGuard(private val inUse: Set<String> = emptySet()) {
    fun isProtected(packageName: String) = packageName in inUse || PROTECTED.any { it.matches(packageName) }

    companion object {
        private val PROTECTED = listOf(
            "android", "com\\.android\\.systemui(\\..*)?", "com\\.android\\.shell", "com\\.android\\.settings(\\..*)?",
            "com\\.android\\.tv\\.settings(\\..*)?", "com\\.android\\.tv\\.provision", "com\\.google\\.android\\.tungsten\\..*",
            "com\\.google\\.android\\.gms(\\..*)?", "com\\.google\\.android\\.gsf(\\..*)?", "com\\.android\\.vending",
            "com\\.google\\.android\\.apps\\.tv\\.launcherx", "com\\.google\\.android\\.tvlauncher", "com\\.google\\.android\\.leanbacklauncher",
            "com\\.(google\\.)?android\\.webview(\\..*)?", "com\\.google\\.android\\.trichromelibrary(_\\d+)?",
            "com\\.(google\\.)?android\\.packageinstaller", "com\\.(google\\.)?android\\.permissioncontroller",
            "com\\.android\\.bluetooth", "com\\.(google\\.)?android\\.(networkstack|connectivity|wifi|ethernet)(\\..*)?",
            "com\\.(google\\.)?android\\.providers\\..*", "com\\.(google\\.)?android\\.ext\\.(services|shared)",
            "com\\.google\\.android\\.modulemetadata", "com\\.android\\.(keychain|certinstaller|inputdevices|externalstorage|se|location\\.fused|pacprocessor|proxyhandler)",
            "com\\.google\\.android\\.tv\\.axel",
            // Nakładki konfiguracji: bez nich system traci ustawienia producenta.
            ".*(auto_generated_rro|\\.overlay\\.|\\.resoverlay).*", ".*\\.overlay",
            // Aktualizacje systemu i sterowniki producenta układu.
            ".*\\.(ota|fota|systemupdate|systemupdater|updater|upgrade)(\\..*)?", "com\\.(sdt|dolby|realtek|rtk|leelbox|droidlogic|amlogic|rockchip|softwinner|allwinner|mediatek|hisilicon|broadcom|nvidia|unisoc)\\..*",
        ).map(::Regex)

        /** Pakiety używane w tej chwili: ekran główny, klawiatura, WebView, dostawca wygaszacza. */
        suspend fun detect(connection: AdbConnection): BootloopGuard {
            val (home, keyboard, webView, admin) = connection.batch(
                SystemCommands.CURRENT_HOME, "settings get secure default_input_method",
                "dumpsys webviewupdate | grep 'Current WebView package'", "dpm list-owners",
            )
            return BootloopGuard(parseInUse(home, keyboard, webView, admin))
        }

        fun parseInUse(home: String, keyboard: String, webView: String, admin: String): Set<String> = buildSet {
            home.lines().lastOrNull { '/' in it }?.let { add(it.trim().substringBefore('/')) }
            if ('/' in keyboard) add(keyboard.trim().substringBefore('/'))
            Regex("\\(([A-Za-z0-9_]+(?:\\.[A-Za-z0-9_]+)+), ").find(webView)?.let { add(it.groupValues[1]) }
            Regex("([A-Za-z0-9_.]+)/").findAll(admin).forEach { add(it.groupValues[1]) }
        }.filter(Shell::isPackageName).toSet()
    }
}

enum class DebloatProfile { LIGHT, RECOMMENDED, CUSTOM }

data class DebloatItem(val app: InstalledApp, val entry: DebloatEntry?, val isProtected: Boolean, val isExcluded: Boolean) {
    val canSelect get() = !isProtected && !isExcluded && app.isInstalled
}

object Debloat {
    fun items(apps: List<InstalledApp>, database: List<DebloatEntry>, guard: BootloopGuard, excluded: Set<String>): List<DebloatItem> {
        val entries = database.associateBy { it.packageName }
        return apps.filter { it.packageName in entries || it.isSystem || !it.isEnabled }
            .map { DebloatItem(it, entries[it.packageName], guard.isProtected(it.packageName), it.packageName in excluded) }
            .sortedWith(compareBy<DebloatItem>({ it.isProtected }, { it.entry?.level?.ordinal ?: 9 }).thenBy { it.app.packageName })
    }

    fun preset(profile: DebloatProfile, items: List<DebloatItem>): Set<String> = items.filter {
        it.canSelect && it.app.isEnabled && when (profile) {
            DebloatProfile.LIGHT -> it.entry?.light == true && it.entry.level == RiskLevel.RECOMMENDED
            DebloatProfile.RECOMMENDED -> it.entry?.level == RiskLevel.RECOMMENDED
            DebloatProfile.CUSTOM -> false
        }
    }.map { it.app.packageName }.toSet()
}

enum class RemovalMethod { DISABLE, UNINSTALL_FOR_USER }

@Serializable
data class PlannedCommand(val packageName: String, val command: String)

/** Podgląd Dry-Run i zarazem dokładnie to, co zostanie wykonane. */
@ConsistentCopyVisibility
data class DebloatPlan private constructor(val commands: List<PlannedCommand>) {
    companion object {
        /** Rzuca wyjątek, zamiast po cichu pominąć pakiet chroniony: taki wybór to błąd w kodzie. */
        fun create(packages: Collection<String>, guard: BootloopGuard, method: RemovalMethod): DebloatPlan {
            packages.firstOrNull(guard::isProtected)?.let { throw IllegalArgumentException("Pakiet chroniony: $it") }
            return DebloatPlan(
                packages.sorted().map {
                    PlannedCommand(it, if (method == RemovalMethod.DISABLE) AppCommands.disable(it) else AppCommands.uninstallKeepingData(it))
                },
            )
        }
    }
}

/** Stan pakietów i ustawień w jednej chwili. */
@Serializable
data class Snapshot(
    val format: Int = 1,
    val createdAt: Long,
    val device: String,
    val fingerprint: String,
    val packages: List<InstalledApp>,
    val settings: Map<String, Map<String, String>> = emptyMap(),
) {
    fun encode(): String = json.encodeToString(serializer(), this)

    /** Polecenia, które doprowadzą [current] do stanu z migawki. Tylko stan pakietów; dane aplikacji nie wracają. */
    fun restorePlan(current: List<InstalledApp>): List<PlannedCommand> {
        val now = current.associateBy { it.packageName }
        // Kopia sprzed zabezpieczenia pamięta backdoora jako włączonego.
        return packages.filter { it.packageName !in Backdoor.PACKAGES }.flatMap { then ->
            val p = then.packageName
            val present = now[p]
            buildList {
                if (then.isInstalled && present != null && !present.isInstalled) add(PlannedCommand(p, AppCommands.restore(p)))
                if (then.isInstalled && present != null && then.isEnabled != present.isEnabled) {
                    add(PlannedCommand(p, if (then.isEnabled) AppCommands.enable(p) else AppCommands.disable(p)))
                }
            }
        }
    }

    /** Aplikacje z migawki, których nie ma już w systemie: przywróci je tylko ponowna instalacja APK. */
    fun missing(current: List<InstalledApp>): List<InstalledApp> {
        val now = current.map { it.packageName }.toSet()
        return packages.filter { it.isInstalled && it.packageName !in now }
    }

    companion object {
        private val json = Json { ignoreUnknownKeys = true; prettyPrint = true }

        fun decode(text: String): Snapshot = json.decodeFromString(serializer(), text).also { s -> s.packages.forEach { Shell.pkg(it.packageName) } }

        suspend fun take(connection: AdbConnection, specs: DeviceSpecs, now: Long, withSettings: Boolean = true) = Snapshot(
            createdAt = now, device = specs.identity, fingerprint = specs.fingerprint, packages = AppCatalog.list(connection),
            settings = if (withSettings) DeviceSettings.read(connection) else emptyMap(),
        )
    }
}

/** Skrypty na komputer, gdy TV nie daje się już obsłużyć z telefonu. */
object RescueScript {
    /**
     * Włącza każdy pakiet aktywny w migawce. Nie zależy od bieżącego stanu, bo w chwili awarii
     * nie wiadomo, jaki on jest; włączenie już włączonego pakietu nic nie zmienia.
     */
    private fun packages(snapshot: Snapshot, touched: Set<String>) =
        snapshot.packages.filter { it.isInstalled && it.isEnabled && it.packageName !in Backdoor.PACKAGES && (touched.isEmpty() || it.packageName in touched) }.map { Shell.pkg(it.packageName) }

    fun shell(snapshot: Snapshot, touched: Set<String> = emptySet()): String = buildString {
        appendLine("#!/bin/sh")
        appendLine("# Kanapilot: przywracanie pakietow. Uzycie: sh restore_packages.sh ADRES_IP[:PORT]")
        appendLine("# Bez adresu uzywa przystawki podlaczonej kablem USB.")
        appendLine("command -v adb >/dev/null || { echo 'Brak programu adb: https://developer.android.com/tools/releases/platform-tools'; exit 1; }")
        appendLine("if [ -n \"\$1\" ]; then case \"\$1\" in *:*) T=\"\$1\" ;; *) T=\"\$1:5555\" ;; esac; adb connect \"\$T\"; set -- -s \"\$T\"; fi")
        appendLine("adb \"\$@\" wait-for-device")
        packages(snapshot, touched).forEach { p ->
            appendLine("echo '$p'")
            appendLine("adb \"\$@\" shell '${AppCommands.restore(p)}; ${AppCommands.enable(p)}' </dev/null")
        }
        appendLine("adb \"\$@\" reboot")
        appendLine("echo 'Gotowe. Przystawka uruchamia sie ponownie.'")
    }

    fun batch(snapshot: Snapshot, touched: Set<String> = emptySet()): String = buildString {
        fun line(text: String) = append(text).append("\r\n")
        line("@echo off")
        line("rem Kanapilot: przywracanie pakietow. Uzycie: restore_packages.bat ADRES_IP[:PORT]")
        line("where adb >nul 2>nul || (echo Brak programu adb: https://developer.android.com/tools/releases/platform-tools & pause & exit /b 1)")
        line("set T=%~1")
        line("set S=")
        line("if \"%T%\"==\"\" goto ready")
        line("echo %T%| find \":\" >nul || set T=%T%:5555")
        line("adb connect %T%")
        line("set S=-s %T%")
        line(":ready")
        line("adb %S% wait-for-device")
        packages(snapshot, touched).forEach { p ->
            line("echo $p")
            line("adb %S% shell \"${AppCommands.restore(p)}; ${AppCommands.enable(p)}\"")
        }
        line("adb %S% reboot")
        line("echo Gotowe. Przystawka uruchamia sie ponownie.")
        line("pause")
    }
}
