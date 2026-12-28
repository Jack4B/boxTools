package io.github.jack4b.leelboxpilot.tools

import io.github.jack4b.leelboxpilot.adb.AdbConnection

data class MemoryInfo(val total: Long, val available: Long, val swapTotal: Long, val swapFree: Long) {
    val used get() = total - available

    companion object {
        fun parse(text: String): MemoryInfo {
            fun value(name: String) =
                Regex("^$name:\\s+(\\d+) kB", RegexOption.MULTILINE).find(text)?.groupValues?.get(1)?.toLong()?.times(1024) ?: 0
            return MemoryInfo(value("MemTotal"), value("MemAvailable"), value("SwapTotal"), value("SwapFree"))
        }
    }
}

data class DiskSpace(val total: Long, val free: Long) {
    val used get() = total - free

    companion object {
        /** Wynik `df -k <ścieżka>`: ostatni wiersz, kolumny od końca, bo nazwa urządzenia może mieć spacje. */
        fun parse(text: String): DiskSpace? {
            val columns = text.trim().lines().lastOrNull()?.trim()?.split(Regex("\\s+")) ?: return null
            val percent = columns.indexOfLast { it.endsWith("%") }
            if (percent < 3) return null
            val used = columns[percent - 2].toLongOrNull() ?: return null
            val free = columns[percent - 1].toLongOrNull() ?: return null
            return DiskSpace((used + free) * 1024, free * 1024)
        }
    }
}

data class Temperature(val name: String, val celsius: Float, val kind: Kind) {
    enum class Kind { CPU, GPU, OTHER }

    companion object {
        private val SERVICE = Regex("Temperature\\{mValue=([-0-9.]+), mType=(-?\\d+), mName=([^,}]*)")
        private val ZONE = Regex("^(\\S+) (-?\\d+)$", RegexOption.MULTILINE)

        fun parse(service: String, zones: String): List<Temperature> {
            val current = service.substringAfter("Current temperatures from HAL:", service).substringBefore("cooling devices")
            val fromService = SERVICE.findAll(current).map { m ->
                val kind = when (m.groupValues[2]) { "0" -> Kind.CPU; "1" -> Kind.GPU; else -> Kind.OTHER }
                Temperature(m.groupValues[3], m.groupValues[1].toFloatOrNull() ?: Float.NaN, kind)
            }.toList()
            val readings = fromService.ifEmpty {
                ZONE.findAll(zones).map { m ->
                    val raw = m.groupValues[2].toFloat()
                    val name = m.groupValues[1]
                    val kind = when { "cpu" in name.lowercase() || "soc" in name.lowercase() -> Kind.CPU; "gpu" in name.lowercase() -> Kind.GPU; else -> Kind.OTHER }
                    Temperature(name, if (raw > 1000) raw / 1000 else raw, kind)
                }.toList()
            }
            return readings.filter { it.celsius in 1f..150f }
        }
    }
}

/** Surowy odczyt liczników; wartości chwilowe powstają z różnicy dwóch odczytów. */
data class StatsSample(
    val uptimeSeconds: Double,
    val cpu: Map<String, CpuTimes>,
    val memory: MemoryInfo,
    val disk: DiskSpace?,
    val temperatures: List<Temperature>,
    val traffic: Map<String, Traffic>,
) {
    data class CpuTimes(val busy: Long, val total: Long)
    data class Traffic(val received: Long, val sent: Long)

    companion object {
        private const val ZONES = "for z in /sys/class/thermal/thermal_zone*; do echo \"\$(cat \$z/type) \$(cat \$z/temp)\"; done"

        suspend fun read(connection: AdbConnection): StatsSample {
            val r = connection.batch(
                "cat /proc/uptime", "grep ^cpu /proc/stat", "cat /proc/meminfo", "df -k /data",
                "dumpsys thermalservice", ZONES, "cat /proc/net/dev", timeoutMs = 10_000,
            )
            return parse(r[0], r[1], r[2], r[3], r[4], r[5], r[6])
        }

        fun parse(uptime: String, stat: String, memory: String, df: String, thermal: String, zones: String, net: String) = StatsSample(
            uptimeSeconds = uptime.substringBefore(' ').toDoubleOrNull() ?: 0.0,
            cpu = stat.lines().filter { it.startsWith("cpu") }.associate { line ->
                val parts = line.trim().split(Regex("\\s+"))
                // guest (9., 10. kolumna) jest już wliczony w user i nice.
                val times = parts.drop(1).take(8).map { it.toLongOrNull() ?: 0 }
                val idle = times.getOrElse(3) { 0 } + times.getOrElse(4) { 0 }
                parts[0] to CpuTimes(times.sum() - idle, times.sum())
            },
            memory = MemoryInfo.parse(memory),
            disk = DiskSpace.parse(df),
            temperatures = Temperature.parse(thermal, zones),
            traffic = net.lines().filter { ':' in it }.mapNotNull { line ->
                val values = line.substringAfter(':').trim().split(Regex("\\s+")).mapNotNull(String::toLongOrNull)
                if (values.size < 9) null else line.substringBefore(':').trim() to Traffic(values[0], values[8])
            }.toMap(),
        )
    }
}

/** Dane na pulpit. */
data class LiveStats(
    val cpuPercent: Float,
    val coresPercent: List<Float>,
    val memory: MemoryInfo,
    val disk: DiskSpace?,
    val temperature: Temperature?,
    val receivedPerSecond: Long,
    val sentPerSecond: Long,
    val uptimeSeconds: Long,
) {
    companion object {
        private val PHYSICAL = Regex("(eth|wlan|en)\\w*")

        fun between(before: StatsSample, after: StatsSample): LiveStats {
            fun load(core: String): Float {
                val a = before.cpu[core] ?: return 0f
                val b = after.cpu[core] ?: return 0f
                val total = b.total - a.total
                return if (total <= 0) 0f else (100f * (b.busy - a.busy) / total).coerceIn(0f, 100f)
            }
            val seconds = (after.uptimeSeconds - before.uptimeSeconds).coerceAtLeast(0.1)
            fun rate(value: (StatsSample.Traffic) -> Long): Long {
                val change = after.traffic.filterKeys(PHYSICAL::matches).entries.sumOf { (name, now) ->
                    before.traffic[name]?.let { (value(now) - value(it)).coerceAtLeast(0) } ?: 0
                }
                return (change / seconds).toLong()
            }
            return LiveStats(
                cpuPercent = load("cpu"),
                coresPercent = after.cpu.keys.filter { it != "cpu" }.sortedBy { it.drop(3).toIntOrNull() }.map(::load),
                memory = after.memory,
                disk = after.disk,
                temperature = after.temperatures.let { all -> all.filter { it.kind == Temperature.Kind.CPU }.maxByOrNull { it.celsius } ?: all.maxByOrNull { it.celsius } },
                receivedPerSecond = rate { it.received },
                sentPerSecond = rate { it.sent },
                uptimeSeconds = after.uptimeSeconds.toLong(),
            )
        }
    }
}
