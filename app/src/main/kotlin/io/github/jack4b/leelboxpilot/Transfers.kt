package io.github.jack4b.leelboxpilot

import android.net.Uri
import io.github.jack4b.leelboxpilot.adb.AdbConnection
import io.github.jack4b.leelboxpilot.adb.AdbSync
import io.github.jack4b.leelboxpilot.adb.RemoteFile
import io.github.jack4b.leelboxpilot.adb.sync
import java.io.BufferedOutputStream
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

data class RemoteEntry(val path: String, val relative: String, val file: RemoteFile)

/** Kopiowanie między telefonem a TV razem z podfolderami. */
class Transfers(private val files: PhoneFiles) {
    /** Płaska lista plików i folderów pod [paths], w kolejności „folder przed zawartością”. */
    private fun AdbSync.walk(paths: List<String>): List<RemoteEntry> = buildList {
        fun visit(path: String, relative: String, file: RemoteFile, depth: Int) {
            add(RemoteEntry(path, relative, file))
            // Dowiązań nie śledzimy: potrafią tworzyć pętle.
            if (!file.isDirectory || file.isLink || depth > 40) return
            list(path).filter { it.name != "." && it.name != ".." }.forEach { visit("$path/${it.name}", "$relative/${it.name}", it, depth + 1) }
        }
        paths.forEach { path ->
            val stat = stat(path)
            if (!stat.exists) throw IOException("Nie ma pliku $path")
            val name = path.trimEnd('/').substringAfterLast('/')
            visit(path, name, stat, 0)
        }
    }

    /** Pobiera do folderu wybranego przez użytkownika. */
    suspend fun download(connection: AdbConnection, paths: List<String>, tree: Uri, progress: ProgressReporter) = connection.sync { sync ->
        val entries = sync.walk(paths)
        progress.start(entries.filterNot { it.file.isDirectory }.sumOf { it.file.size })
        val directories = HashMap<String, Uri>().apply { put("", files.rootOf(tree)) }
        entries.forEach { entry ->
            val parent = directories.getValue(entry.relative.substringBeforeLast('/', ""))
            val name = PhoneFiles.safeName(entry.file.name.ifEmpty { entry.relative.substringAfterLast('/') })
            if (entry.file.isDirectory) {
                directories[entry.relative] = files.createDirectory(tree, parent, name)
            } else {
                files.write(files.createIn(tree, parent, name)).use { sync.pull(entry.path, it, progress::update) }
                progress.advance(entry.file.size)
            }
        }
    }

    suspend fun download(connection: AdbConnection, path: String, target: File, progress: ProgressReporter? = null) = connection.sync { sync ->
        progress?.start(sync.stat(path).size)
        target.parentFile?.mkdirs()
        BufferedOutputStream(target.outputStream()).use { sync.pull(path, it) { n -> progress?.update(n) } }
    }

    suspend fun upload(connection: AdbConnection, sources: List<PhoneFile>, directory: String, progress: ProgressReporter) {
        progress.start(sources.sumOf { it.size.coerceAtLeast(0) })
        connection.sync { sync ->
            sources.forEach { source ->
                val sent = files.open(source.uri).use { input ->
                    var last = 0L
                    sync.push(input, "$directory/${source.name}", (if (source.modified > 0) source.modified else System.currentTimeMillis()) / 1000) {
                        last = it
                        progress.update(it)
                    }
                    last
                }
                progress.advance(maxOf(sent, source.size))
            }
        }
    }

    /**
     * Android TV nie ma programu `zip`, więc pakujemy na telefonie: dane przechodzą przez pamięć strumieniem,
     * a gotowe archiwum wraca na TV.
     */
    suspend fun zip(connection: AdbConnection, paths: List<String>, archive: String, workspace: File, progress: ProgressReporter) {
        val local = File.createTempFile("zip", ".zip", workspace.apply { mkdirs() })
        try {
            connection.sync { sync ->
                val entries = sync.walk(paths)
                progress.start(entries.filterNot { it.file.isDirectory }.sumOf { it.file.size } * 2)
                ZipOutputStream(BufferedOutputStream(local.outputStream())).use { zip ->
                    entries.forEach { entry ->
                        zip.putNextEntry(ZipEntry(entry.relative + if (entry.file.isDirectory) "/" else "").apply { time = entry.file.modifiedSeconds * 1000 })
                        if (!entry.file.isDirectory) {
                            sync.pull(entry.path, NonClosing(zip), progress::update)
                            progress.advance(entry.file.size)
                        }
                        zip.closeEntry()
                    }
                }
            }
            connection.sync { sync -> local.inputStream().use { sync.push(it, archive, System.currentTimeMillis() / 1000, progress = progress::update) } }
        } finally {
            local.delete()
        }
    }

    private class NonClosing(private val target: OutputStream) : OutputStream() {
        override fun write(b: Int) = target.write(b)
        override fun write(b: ByteArray, off: Int, len: Int) = target.write(b, off, len)
        override fun close() = Unit
    }

    /** Wszystkie pliki APK aplikacji do jednego archiwum .apks, które ta aplikacja potrafi zainstalować z powrotem. */
    suspend fun saveApks(connection: AdbConnection, apkPaths: List<String>, target: OutputStream, progress: ProgressReporter) =
        connection.sync { sync ->
            progress.start(apkPaths.sumOf { sync.stat(it).size })
            if (apkPaths.size == 1) {
                sync.pull(apkPaths[0], target, progress::update)
            } else {
                ZipOutputStream(BufferedOutputStream(target)).use { zip ->
                    apkPaths.forEach { path ->
                        zip.putNextEntry(ZipEntry(path.substringAfterLast('/')))
                        sync.pull(path, NonClosing(zip), progress::update)
                        zip.closeEntry()
                        progress.advance(sync.stat(path).size)
                    }
                }
            }
        }
}
