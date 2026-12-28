package io.github.jack4b.leelboxpilot.packages

import java.io.File
import java.io.IOException
import java.util.zip.ZipException
import java.util.zip.ZipFile

/** Parametry przystawki, od których zależy zgodność i wybór splitów. */
data class TargetDevice(
    val abis: List<String>,
    val sdk: Int,
    val densityDpi: Int = 320,
    val languages: List<String> = listOf("pl", "en"),
    val freeBytes: Long? = null,
)

data class BundleApk(val file: File, val info: ApkInfo)

/** Dodatkowe dane gry (OBB) z paczki XAPK. */
data class ObbFile(val file: File, val name: String)

/** Paczka do instalacji: pojedynczy APK albo baza ze splitami. */
class AppBundle(val base: BundleApk, val splits: List<BundleApk>, val obb: List<ObbFile> = emptyList()) {
    val packageName get() = base.info.packageName

    /** ABI, dla których paczka ma kod natywny. Pusty zbiór: brak kodu natywnego. */
    val abis: Set<String> = buildSet {
        addAll(base.info.abis)
        splits.forEach { addAll(it.info.abis) }
        splits.mapNotNullTo(this) { (SplitKind.of(it.info.split!!) as? SplitKind.Abi)?.abi }
    }

    /** Pliki, które trafią na [device]. */
    fun select(device: TargetDevice): List<BundleApk> {
        val byKind = splits.associateWith { SplitKind.of(it.info.split!!) }
        val chosen = mutableListOf(base)
        // Splity konfiguracyjne wybiera się osobno dla każdego modułu.
        byKind.entries.groupBy { it.value.module }.forEach { (_, entries) ->
            entries.filter { it.value is SplitKind.Feature }.mapTo(chosen) { it.key }
            val abis = entries.filter { it.value is SplitKind.Abi }.associate { (it.value as SplitKind.Abi).abi to it.key }
            device.abis.firstNotNullOfOrNull(abis::get)?.let(chosen::add)
            val densities = entries.filter { it.value is SplitKind.Density }.associate { (it.value as SplitKind.Density).dpi to it.key }
            (densities.keys.filter { it >= device.densityDpi }.minOrNull() ?: densities.keys.maxOrNull())
                ?.let { chosen += densities.getValue(it) }
            entries.filter { (it.value as? SplitKind.Language)?.code in device.languages }.mapTo(chosen) { it.key }
        }
        return chosen
    }

    companion object {
        private const val MAX_APKS = 400

        fun ofApk(file: File): AppBundle {
            val info = ApkFile.read(file)
            if (info.split != null) throw PackageFormatException("To tylko część aplikacji (split „${info.split}”). Wybierz pełną paczkę.")
            return AppBundle(BundleApk(file, info), emptyList())
        }

        /**
         * Rozpoznaje format po zawartości, a nie po rozszerzeniu.
         *
         * @param workDir pusty katalog na pliki wypakowane z XAPK/APKS/APKM; sprząta go wywołujący
         */
        fun open(file: File, workDir: File, device: TargetDevice): AppBundle = try {
            ZipFile(file).use { zip ->
                if (zip.getEntry("AndroidManifest.xml") != null) return ofApk(file)
                val apks = zip.entries().asSequence()
                    .filter { !it.isDirectory && it.name.endsWith(".apk", ignoreCase = true) }.toList()
                if (apks.isEmpty()) throw PackageFormatException("W archiwum nie ma plików APK")
                if (apks.size > MAX_APKS) throw PackageFormatException("Archiwum ma podejrzanie dużo plików")
                val splitsOnly = apks.filterNot { it.name.startsWith("standalones/") }.ifEmpty { apks }
                val obbEntries = zip.entries().asSequence().filter { !it.isDirectory && it.name.endsWith(".obb") }.toList()
                val required = (splitsOnly + obbEntries).sumOf { maxOf(it.size, 0) }
                if (required > workDir.usableSpace) throw IOException("Za mało miejsca na telefonie, aby rozpakować archiwum")
                // Nazwy z archiwum nigdy nie stają się ścieżkami, więc „../” nic nie da.
                fun extract(entry: java.util.zip.ZipEntry, name: String): File = File(workDir, name).also { target ->
                    zip.getInputStream(entry).use { input ->
                        target.outputStream().use { output -> copyExactly(input, output, entry.size) }
                    }
                }
                val files = splitsOnly.mapIndexed { i, entry -> extract(entry, "$i.apk") }
                val obb = obbEntries.mapIndexedNotNull { i, entry ->
                    val name = entry.name.substringAfterLast('/')
                    if (OBB_NAME.matches(name)) ObbFile(extract(entry, "$i.obb"), name) else null
                }
                of(files, device, obb)
            }
        } catch (e: ZipException) {
            throw PackageFormatException("Plik jest uszkodzony lub nie jest paczką aplikacji", e)
        }

        /** Składa paczkę z luźnych plików, np. z folderu wybranego przez użytkownika. */
        fun of(files: List<File>, device: TargetDevice, obb: List<ObbFile> = emptyList()): AppBundle {
            val all = files.map { BundleApk(it, ApkFile.read(it)) }
            // bundletool dołącza kilka wariantów tej samej części dla różnych wersji Androida.
            val unique = all.groupBy { it.info.split }.values.map { variants ->
                val runnable = variants.filter { it.info.minSdk <= device.sdk }.ifEmpty { variants }
                val compatible = runnable.filter { v -> v.info.abis.isEmpty() || v.info.abis.any(device.abis::contains) }.ifEmpty { runnable }
                compatible.maxBy { it.info.minSdk }
            }
            val base = unique.firstOrNull { it.info.split == null } ?: throw PackageFormatException("Brak głównego pliku APK")
            val splits = unique.filter { it.info.split != null }
            if (splits.any { it.info.packageName != base.info.packageName || it.info.versionCode != base.info.versionCode }) {
                throw PackageFormatException("Pliki pochodzą z różnych aplikacji lub wersji")
            }
            return AppBundle(base, splits, obb)
        }

        private val OBB_NAME = Regex("(main|patch)\\.\\d+\\.[A-Za-z0-9_.]+\\.obb")

        private fun copyExactly(input: java.io.InputStream, output: java.io.OutputStream, declared: Long) {
            val buffer = ByteArray(128 * 1024)
            var total = 0L
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                total += read
                if (declared in 0 until total) throw PackageFormatException("Archiwum podaje fałszywy rozmiar pliku")
                output.write(buffer, 0, read)
            }
        }
    }
}

/** Rodzaj splitu odczytany z nazwy, np. `config.armeabi_v7a` albo `kamera.config.xhdpi`. */
internal sealed interface SplitKind {
    val module: String

    data class Feature(override val module: String) : SplitKind
    data class Abi(override val module: String, val abi: String) : SplitKind
    data class Density(override val module: String, val dpi: Int) : SplitKind
    data class Language(override val module: String, val code: String) : SplitKind

    companion object {
        private val ABIS = listOf("armeabi_v7a", "arm64_v8a", "x86_64", "x86", "armeabi", "mips64", "mips", "riscv64")
            .associateWith { if (it == "x86_64") it else it.replace('_', '-') }
        private val DENSITIES = mapOf(
            "ldpi" to 120, "mdpi" to 160, "tvdpi" to 213, "hdpi" to 240, "xhdpi" to 320, "xxhdpi" to 480, "xxxhdpi" to 640,
        )

        fun of(split: String): SplitKind {
            if (!split.startsWith("config.") && ".config." !in split) return Feature(split)
            val module = split.substringBeforeLast("config.").trimEnd('.')
            val config = split.substringAfterLast("config.")
            ABIS[config]?.let { return Abi(module, it) }
            DENSITIES[config]?.let { return Density(module, it) }
            val language = config.substringBefore('_').substringBefore("-r")
            return if (language.length in 2..3 && language.all { it in 'a'..'z' }) Language(module, language) else Feature(module)
        }
    }
}
