package io.github.jack4b.leelboxpilot.tools

import io.github.jack4b.leelboxpilot.adb.AdbConnection
import io.github.jack4b.leelboxpilot.adb.shell
import java.io.IOException

/**
 * Fabryczny backdoor XCPE i moduły, które doinstalowuje. Pliki porównujemy z sumami znanych próbek w telefonie,
 * więc nic nie opuszcza sieci domowej.
 *
 * Zabezpieczenie działa na poziomie użytkownika Androida: plik zostaje w partycji systemowej, bo bez roota nie da się jej zmienić.
 */
object Backdoor {
    const val SOURCE = "https://github.com/synthient/public-research/tree/main/2026/11/Videostrong"
    const val SAFE_DNS = "dns.quad9.net"

    /** Nazwy z raportów Google i Synthient. Sama nazwa to podejrzenie, dowodem jest dopiero suma pliku. */
    val PACKAGES = setOf(
        "com.oemservice", "x.cpe", "com.abc.nexus", "com.vs.grass", "com.bird.cc", "com.android.system.ntp", "com.android.sso.auth.handler",
    )

    /** Suma SHA-256 znanego pliku i jego nazwa z wersją. */
    val KNOWN: Map<String, String> by lazy {
        Backdoor::class.java.getResource("/security/xcpe.txt")!!.readText().lines()
            .filter { it.isNotBlank() && !it.startsWith("#") }.associate { it.substringBefore(' ') to it.substringAfter(' ') }
    }

    enum class State { ACTIVE, DISABLED, REMOVED }

    /** @property sample znana próbka o tej samej sumie; null, gdy pasuje tylko nazwa. */
    data class Finding(val app: InstalledApp, val sha256: String?, val sample: String?, val isRunning: Boolean) {
        val packageName get() = app.packageName
        val state get() = when {
            !app.isInstalled -> State.REMOVED
            !app.isEnabled -> State.DISABLED
            else -> State.ACTIVE
        }
    }

    /** @property unreadable aplikacje, których pliku nie udało się odczytać, więc nic o nich nie wiadomo. */
    data class Scan(val findings: List<Finding>, val checked: Int, val unreadable: List<String>)

    /** Szybkie sprawdzenie samych nazw, przy każdym połączeniu. */
    suspend fun quick(c: AdbConnection, names: Set<String> = PACKAGES): List<Finding> {
        val apps = AppCatalog.list(c).filter { it.packageName in names }
        return if (apps.isEmpty()) emptyList() else findings(c, apps, hashes(c, apps), names)
    }

    /** Porównuje pliki wszystkich aplikacji, także tych pod niewinną nazwą. */
    suspend fun scan(c: AdbConnection, names: Set<String> = PACKAGES, onProgress: (done: Int, total: Int) -> Unit = { _, _ -> }): Scan {
        val apps = AppCatalog.list(c)
        val sums = mutableMapOf<String, String>()
        apps.chunked(BATCH).forEachIndexed { i, part ->
            onProgress(i * BATCH, apps.size)
            sums += hashes(c, part)
        }
        onProgress(apps.size, apps.size)
        return Scan(findings(c, apps, sums, names), sums.size, apps.filter { it.packageName !in sums }.map { it.packageName })
    }

    private suspend fun hashes(c: AdbConnection, apps: List<InstalledApp>): Map<String, String> {
        val out = c.shell("sha256sum ${apps.joinToString(" ") { Shell.path(it.path) }} 2>/dev/null", 180_000).stdout
        return parseSums(out).let { sums -> apps.mapNotNull { app -> sums[app.path]?.let { app.packageName to it } }.toMap() }
    }

    fun parseSums(text: String): Map<String, String> =
        Regex("^([0-9a-f]{64}) [ *](/.+)$", RegexOption.MULTILINE).findAll(text).associate { it.groupValues[2].trim() to it.groupValues[1] }

    private suspend fun findings(c: AdbConnection, apps: List<InstalledApp>, sums: Map<String, String>, names: Set<String>): List<Finding> {
        val suspects = apps.filter { it.packageName in names || sums[it.packageName] in KNOWN }
        if (suspects.isEmpty()) return emptyList()
        val processes = c.shell("ps -A -o NAME").stdout.lines().map { it.trim().substringBefore(':') }.toSet()
        return suspects.map { app -> Finding(app, sums[app.packageName], KNOWN[sums[app.packageName]], app.packageName in processes) }
            .sortedWith(compareBy({ it.state }, { it.sample == null }))
    }

    /**
     * Zatrzymuje, wyłącza i odinstalowuje dla użytkownika. Dwa zamki zamiast jednego, bo aplikacja systemowa z uprawnieniami
     * może sama włączyć wyłączony pakiet. Samo wyłączenie też wystarcza do sukcesu, bo część systemów nie pozwala na więcej.
     */
    suspend fun secure(c: AdbConnection, packageName: String): State {
        c.shell(AppCommands.stop(packageName))
        val disabled = c.shell(AppCommands.disable(packageName))
        val removed = c.shell(AppCommands.uninstallKeepingData(packageName), 60_000)
        val state = state(c, packageName)
        if (state == State.ACTIVE) throw IOException(disabled.message.ifBlank { removed.message })
        return state
    }

    suspend fun restore(c: AdbConnection, packageName: String): State {
        c.shell(AppCommands.restore(packageName), 60_000)
        c.shell(AppCommands.enable(packageName))
        return state(c, packageName)
    }

    private suspend fun state(c: AdbConnection, packageName: String): State =
        AppCatalog.list(c).firstOrNull { it.packageName == packageName }?.let { Finding(it, null, null, false).state } ?: State.REMOVED

    /** Backdoor wyłącza ochronę Google Play, więc jej stan jest częścią sprawdzenia. */
    const val VERIFIER_STATE = "settings get global package_verifier_enable; settings get global package_verifier_user_consent"
    const val VERIFIER_ON = "settings put global package_verifier_enable 1 && settings put global package_verifier_user_consent 1"

    /** Brak wartości to ustawienie domyślne, czyli włączona ochrona. */
    fun isVerifierOff(text: String): Boolean {
        val lines = text.lines().map(String::trim)
        return lines.getOrNull(0) == "0" || lines.getOrNull(1) == "-1"
    }

    /** Dowód dla sprzedawcy. Bez numeru seryjnego i adresów. */
    fun report(specs: DeviceSpecs, findings: List<Finding>): String = buildString {
        appendLine("${specs.manufacturer} ${specs.model}")
        appendLine(specs.fingerprint)
        appendLine("Security patch: ${specs.securityPatch}")
        findings.forEach {
            appendLine()
            appendLine("${it.packageName}: ${it.state}")
            appendLine(it.app.path)
            it.sha256?.let { sum -> appendLine("SHA-256: $sum") }
            appendLine(if (it.sample != null) "Known malware: ${it.sample}" else "Name match only")
        }
        appendLine()
        append(SOURCE)
    }

    private const val BATCH = 16
}
