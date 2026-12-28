package io.github.jack4b.leelboxpilot.tools

import io.github.jack4b.leelboxpilot.adb.AdbConnection
import io.github.jack4b.leelboxpilot.adb.shell
import io.github.jack4b.leelboxpilot.packages.InstalledVersion
import kotlinx.serialization.Serializable

@Serializable
data class InstalledApp(
    val packageName: String,
    val versionCode: Long,
    val path: String,
    val isSystem: Boolean,
    val isEnabled: Boolean,
    /** false: usunięta dla użytkownika, ale nadal obecna w partycji systemowej. */
    val isInstalled: Boolean = true,
)

data class AppPermission(val name: String, val granted: Boolean, val isRuntime: Boolean)

data class AppDetails(
    val versionName: String,
    val versionCode: Long,
    val minSdk: Int,
    val targetSdk: Int,
    val signatureHash: String?,
    val splits: List<String>,
    val firstInstall: String,
    val lastUpdate: String,
    val permissions: List<AppPermission>,
)

/** Rozmiar aplikacji w bajtach, liczony przez system raz na dobę. */
data class AppSize(val code: Long, val data: Long, val cache: Long) {
    val total get() = code + data
}

object AppCatalog {
    const val DISK_STATS = "dumpsys diskstats"

    /** Pusta mapa, gdy system nie policzył jeszcze rozmiarów (np. tuż po pierwszym uruchomieniu). */
    fun parseSizes(text: String): Map<String, AppSize> {
        fun row(name: String) = Regex("^$name: \\[(.*)]$", RegexOption.MULTILINE).find(text)?.groupValues?.get(1)?.split(',').orEmpty().map { it.trim().trim('"') }
        val code = row("App Sizes")
        val data = row("App Data Sizes")
        val cache = row("Cache Sizes")
        fun List<String>.at(i: Int) = getOrNull(i)?.toLongOrNull() ?: 0
        return row("Package Names").withIndex().filter { it.value.isNotEmpty() }.associate { (i, name) -> name to AppSize(code.at(i), data.at(i), cache.at(i)) }
    }

    suspend fun list(connection: AdbConnection): List<InstalledApp> {
        val (all, disabled, user, everything) = connection.batch(
            "pm list packages -f --show-versioncode --user 0", "pm list packages -d --user 0",
            "pm list packages -3 --user 0", "pm list packages -u -f --show-versioncode --user 0",
        )
        return parse(all, disabled, user, everything)
    }

    // Ścieżka w /data/app zawiera „==”, dlatego dzielimy po ostatnim znaku równości.
    private val LINE = Regex("^package:(.+)=([A-Za-z0-9_.]+) versionCode:(\\d+)", RegexOption.MULTILINE)

    fun parse(all: String, disabled: String, user: String, everything: String): List<InstalledApp> {
        fun names(text: String) = text.lineSequence().filter { it.startsWith("package:") }.map { it.removePrefix("package:").trim() }.toSet()
        val off = names(disabled)
        val userApps = names(user)
        val installed = LINE.findAll(all).associateBy { it.groupValues[2] }
        return LINE.findAll(everything).associateBy { it.groupValues[2] }.plus(installed).map { (name, match) ->
            InstalledApp(
                packageName = name,
                versionCode = match.groupValues[3].toLong(),
                path = match.groupValues[1],
                isSystem = name !in userApps,
                isEnabled = name !in off,
                isInstalled = name in installed,
            )
        }.sortedBy { it.packageName }
    }

    suspend fun details(connection: AdbConnection, packageName: String): AppDetails? =
        parseDetails(connection.shell("dumpsys package ${Shell.pkg(packageName)}").stdout, packageName)

    fun parseDetails(dump: String, packageName: String): AppDetails? {
        val block = dump.substringAfter("  Package [$packageName]", "").substringBefore("\n  Package [").substringBefore("\nHidden system packages:")
        if (block.isEmpty()) return null
        fun value(key: String) = Regex("\\b$key=(\\S+)").find(block)?.groupValues?.get(1).orEmpty()
        val runtime = block.substringAfter("runtime permissions:", "")
        fun permissions(text: String, isRuntime: Boolean) = Regex("^\\s+([A-Za-z0-9_.]+): granted=(true|false)", RegexOption.MULTILINE)
            .findAll(text).map { AppPermission(it.groupValues[1], it.groupValues[2] == "true", isRuntime) }
        return AppDetails(
            versionName = value("versionName"),
            versionCode = value("versionCode").toLongOrNull() ?: 0,
            minSdk = value("minSdk").toIntOrNull() ?: 0,
            targetSdk = value("targetSdk").toIntOrNull() ?: 0,
            signatureHash = Regex("signatures:\\[([0-9a-f]+)").find(block)?.groupValues?.get(1),
            splits = Regex("splits=\\[(.*?)]").find(block)?.groupValues?.get(1)?.split(", ").orEmpty(),
            firstInstall = Regex("firstInstallTime=(.+)").find(block)?.groupValues?.get(1)?.trim().orEmpty(),
            lastUpdate = Regex("lastUpdateTime=(.+)").find(block)?.groupValues?.get(1)?.trim().orEmpty(),
            permissions = (permissions(block.substringBefore("runtime permissions:"), false) + permissions(runtime, true))
                .distinctBy { it.name }.toList(),
        )
    }

    suspend fun installedVersion(connection: AdbConnection, packageName: String): InstalledVersion? =
        details(connection, packageName)?.let { InstalledVersion(it.versionCode, it.signatureHash) }

    /** Wszystkie pliki APK aplikacji, razem ze splitami. */
    suspend fun apkPaths(connection: AdbConnection, packageName: String): List<String> =
        connection.shell("pm path --user 0 ${Shell.pkg(packageName)}").stdout.lines()
            .filter { it.startsWith("package:/") }.map { it.removePrefix("package:").trim() }

    private val APP_OP = Regex("^(?:Uid mode: )?([A-Z_0-9]+): (allow|ignore|deny|default|foreground)", RegexOption.MULTILINE)

    fun parseAppOps(text: String): Map<String, String> = APP_OP.findAll(text).associate { it.groupValues[1] to it.groupValues[2] }
}

/** Polecenia menedżera aplikacji. Każde zwraca gotowy tekst, który można pokazać przed wykonaniem. */
object AppCommands {
    /** Najpierw ekran startowy dla TV, potem zwykły. */
    fun launch(p: String): String {
        fun resolve(category: String) =
            "\$(cmd package resolve-activity --brief --user 0 -a android.intent.action.MAIN -c android.intent.category.$category ${Shell.pkg(p)} | tail -n 1)"
        return "a=${resolve("LEANBACK_LAUNCHER")}; case \"\$a\" in */*) ;; *) a=${resolve("LAUNCHER")} ;; esac; " +
            "case \"\$a\" in */*) am start --user 0 -n \"\$a\" ;; *) echo 'No launcher activity' >&2; exit 1 ;; esac"
    }

    fun info(p: String) = "am start -a android.settings.APPLICATION_DETAILS_SETTINGS -d package:${Shell.pkg(p)}"
    fun stop(p: String) = "am force-stop ${Shell.pkg(p)}"
    fun disable(p: String) = "pm disable-user --user 0 ${Shell.pkg(p)}"
    fun enable(p: String) = "pm enable --user 0 ${Shell.pkg(p)}"
    fun uninstall(app: InstalledApp) =
        if (app.isSystem) uninstallKeepingData(app.packageName) else "pm uninstall ${Shell.pkg(app.packageName)}"
    fun uninstallKeepingData(p: String) = "pm uninstall -k --user 0 ${Shell.pkg(p)}"
    fun restore(p: String) = "cmd package install-existing --user 0 ${Shell.pkg(p)}"
    fun clearData(p: String) = "pm clear --user 0 ${Shell.pkg(p)}"
    fun grant(p: String, permission: String) = "pm grant --user 0 ${Shell.pkg(p)} ${Shell.permission(permission)}"
    fun revoke(p: String, permission: String) = "pm revoke --user 0 ${Shell.pkg(p)} ${Shell.permission(permission)}"
    fun appOps(p: String) = "cmd appops get --user 0 ${Shell.pkg(p)}"
    fun setAppOp(p: String, op: String, allowed: Boolean) =
        "cmd appops set --user 0 ${Shell.pkg(p)} ${Shell.permission(op)} ${if (allowed) "allow" else "ignore"}"
    fun restrictBackground(p: String, restricted: Boolean) = setAppOp(p, "RUN_ANY_IN_BACKGROUND", !restricted)

    /** Rzadsze budzenie w tle. Nie działa na aplikacje, które system sam zwolnił z oszczędzania. */
    fun setStandby(p: String, restricted: Boolean) = "am set-standby-bucket ${Shell.pkg(p)} ${if (restricted) "restricted" else "active"}"

    /** Prosi system o zwolnienie cache wszystkich aplikacji. Wartość to żądane wolne miejsce, więc „jak najwięcej”. */
    const val TRIM_CACHES = "pm trim-caches 999999999999"
}
