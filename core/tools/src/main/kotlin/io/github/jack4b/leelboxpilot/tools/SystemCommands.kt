package io.github.jack4b.leelboxpilot.tools

/** Zasilanie, DNS, wygaszacz i ekran główny. */
object SystemCommands {
    const val REBOOT = "reboot"
    const val REBOOT_RECOVERY = "reboot recovery"
    const val REBOOT_BOOTLOADER = "reboot bootloader"
    const val SHUTDOWN = "reboot -p"

    const val BLUETOOTH_ADDRESS = "settings get secure bluetooth_address"

    const val CURRENT_HOME = "cmd package resolve-activity --brief --user 0 -a android.intent.action.MAIN -c android.intent.category.HOME | tail -n 1"
    const val LIST_HOMES = "cmd package query-activities --brief --user 0 -a android.intent.action.MAIN -c android.intent.category.HOME"
    fun setHome(component: String) = "cmd package set-home-activity --user 0 ${Shell.component(component)}"

    /** Komponenty `pakiet/klasa` z wyniku `query-activities --brief`. */
    fun parseComponents(text: String): List<String> = text.lineSequence().map(String::trim)
        .filter { Regex("[A-Za-z0-9_.]+/[A-Za-z0-9_.$]+").matches(it) }
        // Awaryjny „ekran” z ustawień nie jest prawdziwym launcherem.
        .filterNot { it.endsWith("FallbackHome") }.distinct().toList()

    const val DNS_STATE = "settings get global private_dns_mode; settings get global private_dns_specifier"
    const val DNS_OFF = "settings put global private_dns_mode off"
    const val DNS_AUTO = "settings put global private_dns_mode opportunistic"

    private val HOSTNAME = Regex("(?=.{4,253}$)([A-Za-z0-9]([A-Za-z0-9-]{0,61}[A-Za-z0-9])?\\.)+[A-Za-z]{2,63}")

    fun isHostname(value: String) = HOSTNAME.matches(value)

    /** Najpierw nazwa, potem tryb: odwrotna kolejność na chwilę odcięłaby DNS. */
    fun setDns(host: String): String {
        require(isHostname(host)) { "Nieprawidłowa nazwa serwera DNS" }
        return "settings put global private_dns_specifier $host && settings put global private_dns_mode hostname"
    }

    const val SCREENSAVER_STATE = "settings get secure screensaver_enabled; settings get secure screensaver_components; settings get system screen_off_timeout"
    const val LIST_SCREENSAVERS = "cmd package query-services --brief --user 0 -a android.service.dreams.DreamService"
    const val START_SCREENSAVER = "cmd dreams start-dreaming 2>/dev/null || am start -n com.android.systemui/.Somnambulator"
    fun enableScreensaver(enabled: Boolean) = "settings put secure screensaver_enabled ${if (enabled) 1 else 0}"
    fun setScreensaver(component: String) = "settings put secure screensaver_components ${Shell.component(component)}"
    fun setScreenTimeout(minutes: Int): String {
        require(minutes in 1..1440)
        return "settings put system screen_off_timeout ${minutes * 60_000}"
    }

    /** Android kończy nagranie po 180 sekundach. */
    const val RECORD_LIMIT_SECONDS = 180
    fun record(path: String, seconds: Int = RECORD_LIMIT_SECONDS) =
        "screenrecord --bit-rate 8000000 --time-limit ${seconds.coerceIn(1, RECORD_LIMIT_SECONDS)} ${Shell.path(path)}"

    /** Strumień H.264 na stdout. Mniejszy obraz i krótszy bufor zmniejszają opóźnienie. */
    fun mirror(width: Int, height: Int, bitRate: Int = 4_000_000) =
        "screenrecord --output-format=h264 --size ${width}x$height --bit-rate $bitRate --time-limit $RECORD_LIMIT_SECONDS -"
}

/** Polecenia na plikach TV. Ścieżki pochodzą z listy katalogu, więc mogą zawierać dowolne znaki. */
object FileCommands {
    fun delete(paths: List<String>) = "rm -rf -- " + paths.joinToString(" ") { checked(it) }
    fun makeDirectory(path: String) = "mkdir -p -- ${Shell.path(path)}"
    fun move(from: List<String>, to: String) = "mv -n -- ${from.joinToString(" ") { checked(it) }} ${Shell.path(to)}"
    fun copy(from: List<String>, to: String) = "cp -R -- ${from.joinToString(" ") { checked(it) }} ${Shell.path(to)}"
    fun checksum(path: String, algorithm: String): String {
        require(algorithm in setOf("md5", "sha1", "sha256"))
        return "${algorithm}sum -- ${Shell.path(path)}"
    }
    fun size(path: String) = "du -s -k -- ${Shell.path(path)}"
    fun unzip(archive: String, target: String) = "unzip -o -q ${Shell.path(archive)} -d ${Shell.path(target)}"
    fun find(root: String, name: String) =
        "find ${Shell.path(root)} -iname ${Shell.quote("*" + name.replace(Regex("[\\\\*?\\[]"), "\\\\$0") + "*")} 2>/dev/null | head -n 300"
    const val VOLUMES = "ls -1 /storage"

    private val FORBIDDEN = setOf("/", "/sdcard", "/storage", "/storage/emulated", "/storage/emulated/0", "/data", "/system", "/vendor", "/product")

    /** Kasowanie lub przeniesienie całej pamięci to zawsze pomyłka. */
    private fun checked(path: String): String {
        val normalized = path.replace(Regex("/+"), "/").trimEnd('/').ifEmpty { "/" }
        require(normalized !in FORBIDDEN && normalized.split('/').none { it == ".." || it == "." }) { "Tej ścieżki nie można zmienić" }
        return Shell.path(path)
    }
}
