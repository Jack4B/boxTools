package io.github.jack4b.leelboxpilot.tools

import kotlin.math.roundToInt

enum class ExitReason(val code: Int) {
    UNKNOWN(0), SELF(1), SIGNALED(2), LOW_MEMORY(3), CRASH(4), NATIVE_CRASH(5), ANR(6), INIT_FAILURE(7),
    PERMISSION_CHANGE(8), EXCESSIVE_RESOURCES(9), USER_REQUESTED(10), USER_STOPPED(11), DEPENDENCY_DIED(12), OTHER(13), FREEZER(14);

    /** Zakończenia, które świadczą o problemie, a nie o zwykłej pracy systemu. */
    val isProblem get() = this in setOf(LOW_MEMORY, CRASH, NATIVE_CRASH, ANR, INIT_FAILURE, EXCESSIVE_RESOURCES)

    companion object {
        fun of(code: Int) = entries.firstOrNull { it.code == code } ?: UNKNOWN
    }
}

data class ProcessExit(val packageName: String, val process: String, val time: String, val reason: ExitReason, val description: String, val rssKb: Long)

data class ProcessRow(val pid: Int, val user: String, val rssKb: Long, val cpuPercent: Float, val name: String) {
    /** Aplikacje mają użytkownika `u0_a…`; reszta to usługi systemu, których nie zatrzymujemy. */
    val isApp get() = user.startsWith("u0_a")
    val packageName get() = name.substringBefore(':')
}

data class PssRow(val process: String, val pid: Int, val pssKb: Long)

data class Restart(val process: String, val oldPid: Int, val newPid: Int)

/** Jeden wiersz rankingu „co obciąża przystawkę”. */
data class LoadRank(
    val packageName: String,
    val memoryKb: Long,
    val cpuPercent: Float,
    val lowMemoryKills: Int,
    val problems: Int,
    val restarts: Int,
)

object Processes {
    const val EXIT_INFO = "dumpsys activity exit-info"
    const val LIST = "ps -A -o PID,USER,RSS,%CPU,NAME"
    const val MEMINFO = "dumpsys meminfo"

    fun parseExits(text: String): List<ProcessExit> {
        val exits = mutableListOf<ProcessExit>()
        var packageName = ""
        var fields = HashMap<String, String>()
        fun flush() {
            if (fields.isNotEmpty()) {
                exits += ProcessExit(
                    packageName, fields["process"].orEmpty(), fields["timestamp"].orEmpty().substringBeforeLast('.'),
                    ExitReason.of(fields["reason"]?.substringBefore(' ')?.toIntOrNull() ?: 0),
                    fields["description"].orEmpty().takeIf { it != "null" }.orEmpty(), kilobytes(fields["rss"].orEmpty()),
                )
            }
            fields = HashMap()
        }
        for (raw in text.lineSequence()) {
            val line = raw.trim()
            when {
                line.startsWith("package: ") -> { flush(); packageName = line.removePrefix("package: ") }
                line.startsWith("ApplicationExitInfo #") -> flush()
                packageName.isNotEmpty() && '=' in line -> fields[line.substringBefore('=')] = line.substringAfter('=')
            }
        }
        flush()
        return exits.sortedByDescending { it.time }
    }

    /** „23MB”, „1.2GB”, „0.00” → KB. */
    private fun kilobytes(text: String): Long {
        val number = text.takeWhile { it.isDigit() || it == '.' }.toDoubleOrNull() ?: return 0
        val factor = when { "GB" in text -> 1024.0 * 1024; "MB" in text -> 1024.0; "KB" in text -> 1.0; else -> 1.0 / 1024 }
        return (number * factor).toLong()
    }

    fun parseList(text: String): List<ProcessRow> = text.lineSequence().drop(1).mapNotNull { line ->
        val parts = line.trim().split(Regex("\\s+"), limit = 5)
        if (parts.size < 5) return@mapNotNull null
        ProcessRow(parts[0].toIntOrNull() ?: return@mapNotNull null, parts[1], parts[2].toLongOrNull() ?: 0, parts[3].toFloatOrNull() ?: 0f, parts[4])
    }.toList()

    private val PSS = Regex("^\\s*([\\d,]+)K: (\\S+) \\(pid (\\d+)", RegexOption.MULTILINE)

    fun parsePss(text: String): List<PssRow> = PSS.findAll(text.substringBefore("Total PSS by OOM adjustment"))
        .map { PssRow(it.groupValues[2], it.groupValues[3].toInt(), it.groupValues[1].replace(",", "").toLong()) }
        .distinctBy { it.pid }.sortedByDescending { it.pssKb }.toList()

    /** Ten sam proces pod nowym PID oznacza, że w międzyczasie go ubito i uruchomiono ponownie. */
    fun restarts(before: List<ProcessRow>, after: List<ProcessRow>): List<Restart> {
        val alive = after.map { it.pid }.toSet()
        // Nazwy z kilkoma instancjami naraz są niejednoznaczne.
        val old = before.filter { it.isApp }.groupBy { it.name }.filterValues { it.size == 1 }
        return after.filter { it.isApp }.groupBy { it.name }.filterValues { it.size == 1 }.mapNotNull { (name, rows) ->
            val previous = old[name]?.single() ?: return@mapNotNull null
            if (previous.pid != rows.single().pid && previous.pid !in alive) Restart(name, previous.pid, rows.single().pid) else null
        }
    }

    const val ALARMS = "dumpsys alarm"
    const val JOBS = "dumpsys jobscheduler"
    const val STANDBY = "am get-standby-bucket"

    /** Ile razy budziki aplikacji wybudziły przystawkę od jej uruchomienia. */
    fun parseAlarms(text: String): Map<String, Int> = Regex("^\\s*(?:\\*ACTIVE\\* )?(?:u\\d+a\\d+|\\d+):([A-Za-z0-9_.]+) .*?(\\d+) wakeups:", RegexOption.MULTILINE)
        .findAll(text.substringAfter("Alarm Stats:", "")).groupBy({ it.groupValues[1] }, { it.groupValues[2].toInt() }).mapValues { it.value.sum() }

    /** Liczba zaplanowanych zadań w tle na aplikację. */
    fun parseJobs(text: String): Map<String, Int> = Regex("^\\s*JOB #\\S+: \\S+ (?:<[^>]*> )?([A-Za-z0-9_.]+)/", RegexOption.MULTILINE).findAll(text).groupingBy { it.groupValues[1] }.eachCount()

    /** Poziom uśpienia wg Androida: 10 aktywna, 45 maksymalnie ograniczona. */
    fun parseStandby(text: String): Map<String, Int> = Regex("^([A-Za-z0-9_.]+): (\\d+)$", RegexOption.MULTILINE).findAll(text).associate { it.groupValues[1] to it.groupValues[2].toInt() }

    fun rank(processes: List<ProcessRow>, pss: List<PssRow>, exits: List<ProcessExit>, restarts: List<Restart> = emptyList()): List<LoadRank> {
        val memory = pss.associate { it.pid to it.pssKb }
        val apps = processes.filter { it.isApp && Shell.isPackageName(it.packageName) }.groupBy { it.packageName }
        return (apps.keys + exits.filter { it.reason.isProblem }.map { it.packageName }).map { name ->
            val rows = apps[name].orEmpty()
            val own = exits.filter { it.packageName == name }
            LoadRank(
                name, rows.sumOf { memory[it.pid] ?: it.rssKb }, rows.map { it.cpuPercent }.sum(),
                own.count { it.reason == ExitReason.LOW_MEMORY }, own.count { it.reason.isProblem },
                restarts.count { it.process.substringBefore(':') == name },
            )
        }.sortedWith(compareByDescending<LoadRank> { it.memoryKb }.thenByDescending { it.problems })
    }
}

data class DisplayMode(val width: Int, val height: Int, val refreshRate: Float)
enum class HdrType(val code: Int, val label: String) { DOLBY_VISION(1, "Dolby Vision"), HDR10(2, "HDR10"), HLG(3, "HLG"), HDR10_PLUS(4, "HDR10+") }

data class DisplayReport(val active: DisplayMode?, val modes: List<DisplayMode>, val hdr: List<HdrType>, val maxLuminance: Float?, val connection: String)

data class Codec(val mime: String, val name: String, val isEncoder: Boolean, val isHardware: Boolean?, val maxSize: String, val profiles: List<String>)

object Media {
    const val DISPLAY = "dumpsys display"
    const val CODECS = "dumpsys media.player"

    fun parseDisplay(text: String): DisplayReport {
        val info = text.lineSequence().firstOrNull { "DisplayDeviceInfo{" in it }.orEmpty()
        val modes = Regex("\\{id=(\\d+), width=(\\d+), height=(\\d+), fps=([\\d.]+)").findAll(info)
            .map { it.groupValues[1] to DisplayMode(it.groupValues[2].toInt(), it.groupValues[3].toInt(), (it.groupValues[4].toFloat() * 100).roundToInt() / 100f) }
            .toList()
        val active = Regex("mActiveModeId=(\\d+)").find(text)?.groupValues?.get(1) ?: Regex("modeId (\\d+)").find(info)?.groupValues?.get(1)
        val types = Regex("mSupportedHdrTypes=\\[([^]]*)]").find(info)?.groupValues?.get(1).orEmpty().split(',').mapNotNull { it.trim().toIntOrNull() }
        return DisplayReport(
            active = modes.firstOrNull { it.first == active }?.second,
            modes = modes.map { it.second }.distinct().sortedWith(compareByDescending<DisplayMode> { it.width * it.height }.thenByDescending { it.refreshRate }),
            hdr = HdrType.entries.filter { it.code in types },
            maxLuminance = Regex("mMaxLuminance=([\\d.]+)").find(info)?.groupValues?.get(1)?.toFloatOrNull(),
            connection = Regex("\\btype (INTERNAL|EXTERNAL|HDMI|BUILT_IN)").find(info)?.groupValues?.get(1).orEmpty(),
        )
    }

    private val CODEC = Regex("^  (Decoder|Encoder) \"([^\"]+)\" supports\\n(.*?)(?=^  (?:Decoder|Encoder) \"|^Media type|\\z)", setOf(RegexOption.MULTILINE, RegexOption.DOT_MATCHES_ALL))

    fun parseCodecs(text: String): List<Codec> = Regex("^Media type '([^']+)':\\n", RegexOption.MULTILINE).findAll(text).toList().let { types ->
        types.flatMapIndexed { index, type ->
            val body = text.substring(type.range.last + 1, types.getOrNull(index + 1)?.range?.first ?: text.length)
            CODEC.findAll(body).map { m ->
                val details = m.groupValues[3]
                fun flag(name: String) = Regex("$name: (\\d)").find(details)?.groupValues?.get(1) == "1"
                // Starsze kodeki OMX nie ustawiają znaczników, więc wtedy rozstrzyga nazwa.
                val hardware = when {
                    flag("hw-accelerated") -> true
                    flag("software-only") || m.groupValues[2].startsWith("OMX.google.") || m.groupValues[2].startsWith("c2.android.") -> false
                    else -> null
                }
                Codec(
                    type.groupValues[1], m.groupValues[2], m.groupValues[1] == "Encoder", hardware,
                    Regex("size-range = \"[^\"]*-(\\d+x\\d+)\"").find(details)?.groupValues?.get(1).orEmpty(),
                    Regex("\\(([^()]+/[^()]+)\\)").findAll(details.substringBefore("colors:")).map { it.groupValues[1] }.toList(),
                )
            }.toList()
        }
    }.distinct()
}

enum class LinkType { ETHERNET, WIFI, OTHER }

data class NetworkReport(
    val active: LinkType,
    val interfaceName: String,
    val address: String,
    val gateway: String,
    val ethernetMbps: Int?,
    val wifi: Wifi?,
    val ping: Ping?,
) {
    data class Wifi(val ssid: String, val rssi: Int, val txMbps: Int, val rxMbps: Int, val frequencyMhz: Int, val standard: Int) {
        val generation get() = when (standard) { 4 -> "Wi-Fi 4"; 5 -> "Wi-Fi 5"; 6 -> "Wi-Fi 6"; 8 -> "Wi-Fi 7"; else -> "Wi-Fi" }
    }

    data class Ping(val averageMs: Float, val maxMs: Float, val lossPercent: Int)

    companion object {
        /** Samo sprawdzenie trasy w tablicy jądra; nic nie wychodzi do sieci. */
        const val ROUTE = "ip route get 1.1.1.1"
        const val ETHERNET_SPEED = "cat /sys/class/net/eth0/speed"
        const val WIFI = "dumpsys wifi | grep -m 1 mWifiInfo"
        fun ping(gateway: String): String {
            require(Regex("[0-9a-fA-F.:]+").matches(gateway)) { "Nieprawidłowy adres" }
            return "ping -c 5 -i 0.3 -W 2 $gateway"
        }

        fun parse(route: String, speed: String, wifi: String, ping: String): NetworkReport {
            fun after(key: String) = Regex("\\b$key (\\S+)").find(route)?.groupValues?.get(1).orEmpty()
            val name = after("dev")
            fun wifiValue(key: String) = Regex("\\b$key: ?(-?\\d+)").find(wifi)?.groupValues?.get(1)?.toInt() ?: 0
            return NetworkReport(
                active = when { name.startsWith("eth") -> LinkType.ETHERNET; name.startsWith("wlan") -> LinkType.WIFI; else -> LinkType.OTHER },
                interfaceName = name,
                address = after("src"),
                gateway = after("via"),
                ethernetMbps = speed.trim().toIntOrNull()?.takeIf { it > 0 },
                wifi = if (wifiValue("Frequency") <= 0) null else Wifi(
                    Regex("SSID: \"?(.*?)\"?, BSSID").find(wifi)?.groupValues?.get(1).orEmpty(), wifiValue("RSSI"),
                    wifiValue("Tx Link speed"), wifiValue("Rx Link speed"), wifiValue("Frequency"), wifiValue("Wi-Fi standard"),
                ),
                ping = Regex("= [\\d.]+/([\\d.]+)/([\\d.]+)").find(ping)?.let { m ->
                    Ping(m.groupValues[1].toFloat(), m.groupValues[2].toFloat(), Regex("(\\d+)% packet loss").find(ping)?.groupValues?.get(1)?.toInt() ?: 0)
                },
            )
        }
    }
}
