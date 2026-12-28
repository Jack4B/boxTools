package io.github.jack4b.leelboxpilot.adb

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import java.io.InputStream

data class InstallOptions(
    val replace: Boolean = true,
    val downgrade: Boolean = false,
    val grantPermissions: Boolean = false,
) {
    fun flags(): List<String> = buildList {
        if (replace) add("-r")
        if (downgrade) add("-d")
        if (grantPermissions) add("-g")
    }
}

/** Jeden plik APK do wysłania. [name] trafia do polecenia, więc jest ograniczony do bezpiecznych znaków. */
class ApkSource(name: String, val size: Long, val open: () -> InputStream) {
    val name: String = name.replace(Regex("[^A-Za-z0-9._-]"), "_").ifEmpty { "base.apk" }
}

class InstallException(val code: String, message: String) : AdbException(message)

/** Instalacja strumieniowa: APK trafia prosto do menedżera pakietów, bez pliku tymczasowego na TV. */
suspend fun AdbConnection.install(
    apks: List<ApkSource>,
    options: InstallOptions = InstallOptions(),
    progress: Progress = {},
) = runInterruptible(Dispatchers.IO) {
    require(apks.isNotEmpty())
    val flags = options.flags().joinToString("") { " $it" }
    val created = packageCommand("install-create$flags -S ${apks.sumOf { it.size }}")
    val session = Regex("\\[(\\d+)]").find(created)?.groupValues?.get(1) ?: throw installError(created)
    try {
        var done = 0L
        for (apk in apks) {
            val reply = packageCommand("install-write -S ${apk.size} $session ${apk.name} -") { stream ->
                apk.open().use { source ->
                    val buffer = ByteArray(256 * 1024)
                    var left = apk.size
                    while (left > 0) {
                        val read = source.read(buffer, 0, minOf(left, buffer.size.toLong()).toInt())
                        if (read < 0) throw AdbException("Plik jest krótszy niż zapowiedziano: ${apk.name}")
                        stream.write(buffer, 0, read)
                        left -= read
                        done += read
                        progress(done)
                    }
                }
            }
            if (!reply.startsWith("Success")) throw installError(reply)
        }
        val result = packageCommand("install-commit $session")
        if (!result.startsWith("Success")) throw installError(result)
    } catch (e: Throwable) {
        // Bez tego porzucona sesja zajmowałaby miejsce na TV do restartu.
        val interrupted = Thread.interrupted()
        runCatching { packageCommand("install-abandon $session") }
        if (interrupted) Thread.currentThread().interrupt()
        throw e
    }
}

private fun AdbConnection.packageCommand(arguments: String, body: (AdbStream) -> Unit = {}): String =
    exec("cmd package $arguments").use { stream ->
        try {
            body(stream)
        } catch (e: AdbClosedException) {
            // Menedżer pakietów zakończył wcześniej; powód jest w jego odpowiedzi.
            val reply = stream.inputStream.readBytes().decodeToString().trim()
            if (reply.isEmpty()) throw e
            return@use reply
        }
        stream.inputStream.readBytes().decodeToString().trim()
    }

private fun installError(output: String): InstallException {
    val code = Regex("INSTALL_[A-Z_]+").find(output)?.value ?: "UNKNOWN"
    return InstallException(code, output.ifBlank { "Brak odpowiedzi menedżera pakietów" })
}
