package io.github.jack4b.leelboxpilot.adb

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import java.io.Closeable
import java.io.DataInputStream
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

data class RemoteFile(val name: String, val mode: Int, val size: Long, val modifiedSeconds: Long) {
    val isDirectory get() = mode and TYPE_MASK == 0x4000
    val isLink get() = mode and TYPE_MASK == 0xA000
    val exists get() = mode != 0

    private companion object {
        const val TYPE_MASK = 0xF000
    }
}

/** Postęp w bajtach. Wywoływany z wątku I/O. */
typealias Progress = (transferred: Long) -> Unit

/** Usługa `sync:`: listowanie, wysyłanie i pobieranie plików. */
class AdbSync internal constructor(private val stream: AdbStream, private val features: Set<String>) : Closeable {
    private val input = DataInputStream(stream.inputStream)

    fun list(path: String): List<RemoteFile> {
        val v2 = "ls_v2" in features
        request(if (v2) "LIS2" else "LIST", path)
        val files = mutableListOf<RemoteFile>()
        while (true) {
            val id = readId()
            val header = readBytes(if (v2) 72 else 16)
            if (id == "DONE") return files
            if (id != (if (v2) "DNT2" else "DENT")) throw AdbSyncException("Nieoczekiwana odpowiedź: $id")
            val (file, error) = parse(header, v2)
            val name = readBytes(header.getInt(header.capacity() - 4)).array().decodeToString()
            if (name != "." && name != ".." && error == 0) files += file.copy(name = name)
        }
    }

    /** Podąża za dowiązaniami, jeśli przystawka to potrafi. */
    fun stat(path: String): RemoteFile {
        val v2 = "stat_v2" in features
        request(if (v2) "STA2" else "STAT", path)
        readId()
        return parse(readBytes(if (v2) 68 else 12), v2).first.copy(name = path.substringAfterLast('/'))
    }

    private fun parse(data: ByteBuffer, v2: Boolean): Pair<RemoteFile, Int> = if (v2) {
        val error = data.getInt(0)
        val mode = if (error == 0) data.getInt(20) else 0
        RemoteFile("", mode, data.getLong(36), data.getLong(52)) to error
    } else {
        RemoteFile("", data.getInt(0), data.getInt(4).toLong() and 0xffffffffL, data.getInt(8).toLong()) to 0
    }

    fun push(source: InputStream, path: String, modifiedSeconds: Long, mode: Int = 0x1A4, progress: Progress = {}) {
        request("SEND", "$path,${mode or 0x8000}")
        val chunk = ByteArray(8 + DATA_SIZE)
        val header = ByteBuffer.wrap(chunk).order(ByteOrder.LITTLE_ENDIAN)
        var total = 0L
        while (true) {
            val size = source.readUpTo(chunk, 8, DATA_SIZE)
            if (size == 0) break
            header.putInt(0, id("DATA")).putInt(4, size)
            // Przystawka może przerwać wysyłanie komunikatem FAIL, np. przy braku miejsca.
            if (input.available() > 0) finish()
            try {
                stream.write(chunk, 0, 8 + size)
            } catch (e: AdbClosedException) {
                finish()
                throw e
            }
            total += size
            progress(total)
        }
        send("DONE", modifiedSeconds.toInt())
        finish()
    }

    private fun finish() {
        val id = readId()
        val size = readBytes(4).getInt(0)
        if (id == "FAIL") throw AdbSyncException(readBytes(size).array().decodeToString())
        if (id != "OKAY") throw AdbSyncException("Nieoczekiwana odpowiedź: $id")
    }

    fun pull(path: String, target: OutputStream, progress: Progress = {}) {
        request("RECV", path)
        val buffer = ByteArray(DATA_SIZE)
        var total = 0L
        while (true) {
            val id = readId()
            val size = readBytes(4).getInt(0)
            when (id) {
                "DATA" -> {
                    if (size !in 0..DATA_SIZE) throw AdbSyncException("Nieprawidłowy blok danych")
                    input.readFully(buffer, 0, size)
                    target.write(buffer, 0, size)
                    total += size
                    progress(total)
                }
                "DONE" -> return
                "FAIL" -> throw AdbSyncException(readBytes(size).array().decodeToString())
                else -> throw AdbSyncException("Nieoczekiwana odpowiedź: $id")
            }
        }
    }

    private fun request(id: String, path: String) {
        val bytes = path.encodeToByteArray()
        if (bytes.size > 1024) throw AdbSyncException("Zbyt długa ścieżka")
        send(id, bytes.size, bytes)
    }

    private fun send(id: String, value: Int, data: ByteArray = ByteArray(0)) = stream.write(
        ByteBuffer.allocate(8 + data.size).order(ByteOrder.LITTLE_ENDIAN).putInt(id(id)).putInt(value).put(data).array(),
    )

    private fun readId() = ByteArray(4).also(input::readFully).decodeToString()

    private fun readBytes(size: Int): ByteBuffer {
        if (size !in 0..DATA_SIZE) throw AdbSyncException("Nieprawidłowy rozmiar odpowiedzi")
        return ByteBuffer.wrap(ByteArray(size).also(input::readFully)).order(ByteOrder.LITTLE_ENDIAN)
    }

    override fun close() = stream.close()

    private companion object {
        const val DATA_SIZE = 64 * 1024
        fun id(name: String) = name.foldRight(0) { c, acc -> (acc shl 8) or c.code }
    }
}

/** Czyta do pełnego bufora lub końca danych; `readNBytes` na Androidzie jest dopiero od API 33. */
internal fun InputStream.readUpTo(buffer: ByteArray, offset: Int, length: Int): Int {
    var total = 0
    while (total < length) {
        val read = read(buffer, offset + total, length - total)
        if (read < 0) break
        total += read
    }
    return total
}

/** Otwiera sesję sync na czas [block]. Anulowanie przerywa transfer. */
suspend fun <T> AdbConnection.sync(block: (AdbSync) -> T): T = runInterruptible(Dispatchers.IO) {
    AdbSync(open("sync:"), features).use(block)
}
