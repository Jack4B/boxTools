package io.github.jack4b.leelboxpilot

import io.github.jack4b.leelboxpilot.tools.InstalledApp
import io.github.jack4b.leelboxpilot.tools.Snapshot
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** Kopia do pliku: dane dla aplikacji i lista czytelna dla człowieka. */
object BackupArchive {
    private const val DATA = "snapshot.json"
    private const val MAX_SIZE = 16 * 1024 * 1024

    fun write(output: OutputStream, snapshot: Snapshot, appList: String) = ZipOutputStream(output).use { zip ->
        mapOf(DATA to snapshot.encode(), "aplikacje.md" to appList).forEach { (name, text) ->
            zip.putNextEntry(ZipEntry(name))
            zip.write(text.encodeToByteArray())
            zip.closeEntry()
        }
    }

    /** Plik mógł przyjść skądkolwiek, więc czytamy tylko jeden wpis, z limitem rozmiaru. */
    fun read(input: InputStream): Snapshot = ZipInputStream(input).use { zip ->
        repeat(64) {
            val entry = zip.nextEntry ?: throw IOException("Brak $DATA")
            if (entry.name != DATA) return@repeat
            val bytes = zip.readAtMost(MAX_SIZE + 1)
            if (bytes.size > MAX_SIZE) throw IOException("Za duży plik")
            return try {
                Snapshot.decode(bytes.decodeToString())
            } catch (e: IllegalArgumentException) {
                throw IOException("Uszkodzona kopia", e)
            }
        }
        throw IOException("Brak $DATA")
    }

    /** `readNBytes` jest w Androidzie dopiero od wersji 13. */
    private fun InputStream.readAtMost(limit: Int): ByteArray {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(64 * 1024)
        while (output.size() < limit) {
            val read = read(buffer, 0, minOf(buffer.size, limit - output.size()))
            if (read < 0) break
            output.write(buffer, 0, read)
        }
        return output.toByteArray()
    }

    fun markdown(title: String, apps: List<Pair<InstalledApp, String>>): String = buildString {
        appendLine("# $title")
        appendLine()
        appendLine("| Nazwa | Pakiet | Wersja | Stan |")
        appendLine("|---|---|---|---|")
        apps.forEach { (app, name) ->
            val state = when { !app.isInstalled -> "usunięta"; !app.isEnabled -> "wyłączona"; else -> "włączona" }
            appendLine("| ${name.replace("|", "\\|")} | `${app.packageName}` | ${app.versionCode} | $state |")
        }
    }
}
