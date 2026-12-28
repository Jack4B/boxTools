package io.github.jack4b.leelboxpilot.tools

import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Usuwa z tekstu dane, po których można rozpoznać osobę, sieć lub konkretny egzemplarz urządzenia. */
class Redactor(secrets: Collection<String> = emptyList()) {
    private val known = secrets.filter { it.length >= 4 }.sortedByDescending { it.length }

    fun redact(text: String): String {
        var result = text
        known.forEach { result = result.replace(it, "<ukryte>", ignoreCase = true) }
        RULES.forEach { (pattern, replacement) -> result = pattern.replace(result, replacement) }
        return result
    }

    private companion object {
        val RULES: List<Pair<Regex, String>> = listOf(
            Regex("\\b([0-9A-Fa-f]{2}[:-]){5}[0-9A-Fa-f]{2}\\b") to "xx:xx:xx:xx:xx:xx",
            // Adresy prywatne zachowują typ podsieci, bo pomaga to w diagnozie. Resztę ukrywamy całkowicie.
            Regex("\\b192\\.168\\.\\d{1,3}\\.\\d{1,3}\\b") to "192.168.x.x",
            Regex("\\b10\\.\\d{1,3}\\.\\d{1,3}\\.\\d{1,3}\\b") to "10.x.x.x",
            Regex("\\b172\\.(1[6-9]|2\\d|3[01])\\.\\d{1,3}\\.\\d{1,3}\\b") to "172.x.x.x",
            Regex("(?<![\\d.])(?!127\\.0\\.0\\.1\\b)(?:(?:25[0-5]|2[0-4]\\d|1?\\d?\\d)\\.){3}(?:25[0-5]|2[0-4]\\d|1?\\d?\\d)(?![\\d.])") to "x.x.x.x",
            Regex("\\b(?:fe80|f[cd][0-9a-f]{2}|2[0-9a-f]{3})(?::[0-9a-f]{0,4}){2,7}", RegexOption.IGNORE_CASE) to "<ipv6>",
            Regex("[A-Za-z0-9._%+-]+@[A-Za-z0-9-]+(?:\\.[A-Za-z0-9-]+)*\\.[A-Za-z]{2,}") to "<email>",
            Regex("(\\b(?:SSID|BSSID|ssid)[:=] ?)(\"[^\"]*\"|[^,\\s]+)") to "$1<ukryte>",
            Regex("(Account ?\\{name=)[^,}]*") to "$1<ukryte>",
            Regex("(\\[(?:ro\\.(?:boot\\.)?serialno|[\\w.]*(?:mac|imei|serial)[\\w.]*)]: \\[)[^]]*") to "$1<ukryte>",
            Regex("(/(?:sdcard|storage/emulated/\\d+|storage/[0-9A-F]{4}-[0-9A-F]{4})/)(?!Android/)[^\\s'\"]+") to "$1<ukryte>",
        )
    }
}

/** Pakuje pliki raportu. Każdy przechodzi przez [Redactor]. */
object ReportArchive {
    fun write(output: OutputStream, files: Map<String, String>, redactor: Redactor) {
        ZipOutputStream(output).use { zip ->
            files.forEach { (name, content) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(redactor.redact(content).encodeToByteArray())
                zip.closeEntry()
            }
        }
    }
}

/** Zawartość raportu błędu jednej aplikacji. */
data class BugReport(val specs: DeviceSpecs, val packageName: String, val details: AppDetails?, val exits: List<ProcessExit>, val log: List<LogEntry>, val createdAt: String) {
    val crash = Logcat.crashSummary(log)

    fun markdown(): String = buildString {
        appendLine("# Raport: $packageName")
        appendLine()
        appendLine("- Utworzono: $createdAt")
        appendLine("- Aplikacja: ${details?.versionName ?: "?"} (${details?.versionCode ?: "?"}), targetSdk ${details?.targetSdk ?: "?"}")
        appendLine("- Urządzenie: ${specs.model}, Android ${specs.androidRelease} (API ${specs.sdk}), ${specs.abis.joinToString()}")
        appendLine("- Błąd: ${crash ?: "nie znaleziono wyjątku w logu"}")
        appendLine()
        appendLine("## Ostatnie zakończenia procesu")
        appendLine()
        if (exits.isEmpty()) appendLine("Brak zapisanych zakończeń.") else {
            appendLine("| Czas | Proces | Przyczyna | Opis |")
            appendLine("|---|---|---|---|")
            exits.take(15).forEach { appendLine("| ${it.time} | ${it.process} | ${it.reason} | ${it.description.replace("|", "\\|")} |") }
        }
        val errors = log.filter { it.level >= LogLevel.ERROR }
        appendLine()
        appendLine("## Błędy z logu (${errors.size})")
        appendLine()
        appendLine("```")
        errors.takeLast(60).forEach { appendLine(Logcat.format(it)) }
        appendLine("```")
    }
}
