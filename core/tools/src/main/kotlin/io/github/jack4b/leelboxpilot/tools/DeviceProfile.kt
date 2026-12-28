package io.github.jack4b.leelboxpilot.tools

import io.github.jack4b.leelboxpilot.adb.AdbConnection
import io.github.jack4b.leelboxpilot.packages.TargetDevice
import kotlinx.serialization.Serializable

/** Parametry odczytane z przystawki. Nic tu nie jest zgadywane; brak danych to pusta wartość lub 0. */
@Serializable
data class DeviceSpecs(
    val model: String,
    val manufacturer: String,
    val androidRelease: String,
    val sdk: Int,
    val abis: List<String>,
    val soc: String,
    val serial: String,
    val fingerprint: String,
    val securityPatch: String,
    val ramBytes: Long,
    val densityDpi: Int,
    val width: Int,
    val height: Int,
    val languages: List<String>,
) {
    val is32Bit get() = abis.isNotEmpty() && abis.none { "64" in it }

    /** Rozpoznaje to samo urządzenie po zmianie adresu lub kabla. */
    val identity get() = "$serial|$model"

    fun target(freeBytes: Long?) = TargetDevice(abis, sdk, densityDpi, (languages + listOf("pl", "en")).distinct(), freeBytes)

    companion object {
        suspend fun read(connection: AdbConnection): DeviceSpecs {
            val (props, memory, size, density) = connection.batch("getprop", "cat /proc/meminfo", "wm size", "wm density")
            return parse(props, memory, size, density)
        }

        fun parse(props: String, memory: String, size: String, density: String): DeviceSpecs {
            val map = Regex("^\\[(.+?)]: \\[(.*)]$", RegexOption.MULTILINE).findAll(props).associate { it.groupValues[1] to it.groupValues[2] }
            fun prop(vararg names: String) = names.firstNotNullOfOrNull { map[it]?.takeIf(String::isNotBlank) }.orEmpty()
            // „Override size” jest po „Physical size”, więc ostatnie dopasowanie to wartość obowiązująca.
            val dimensions = Regex("(\\d+)x(\\d+)").findAll(size).lastOrNull()
            return DeviceSpecs(
                model = prop("ro.product.model"),
                manufacturer = prop("ro.product.manufacturer", "ro.product.brand"),
                androidRelease = prop("ro.build.version.release"),
                sdk = prop("ro.build.version.sdk").toIntOrNull() ?: 0,
                abis = prop("ro.product.cpu.abilist", "ro.product.cpu.abi").split(',').filter(String::isNotEmpty),
                soc = prop("ro.soc.model", "ro.board.platform", "ro.hardware"),
                serial = prop("ro.serialno", "ro.boot.serialno"),
                fingerprint = prop("ro.build.fingerprint"),
                securityPatch = prop("ro.build.version.security_patch"),
                ramBytes = MemoryInfo.parse(memory).total,
                densityDpi = Regex("\\d+").findAll(density).lastOrNull()?.value?.toInt() ?: 320,
                width = dimensions?.groupValues?.get(1)?.toInt() ?: 1920,
                height = dimensions?.groupValues?.get(2)?.toInt() ?: 1080,
                languages = prop("persist.sys.locale", "ro.product.locale").substringBefore('-').let { if (it.isEmpty()) emptyList() else listOf(it) },
            )
        }
    }
}

/** Czego spodziewamy się po Leelbox L1. Służy tylko do ostrzeżenia o rozbieżności. */
object LeelboxL1 {
    const val NAME = "Leelbox L1"
    private const val ABI = "armeabi-v7a"
    private const val SDK = 31

    enum class Mismatch { ABI, SDK, RAM }

    fun mismatches(specs: DeviceSpecs): Set<Mismatch> = buildSet {
        if (specs.abis.firstOrNull() != ABI) add(Mismatch.ABI)
        if (specs.sdk != SDK) add(Mismatch.SDK)
        // System widzi mniej niż 4 GB, bo część rezerwuje układ graficzny.
        if (specs.ramBytes !in 3_000_000_000..4_400_000_000) add(Mismatch.RAM)
    }
}
