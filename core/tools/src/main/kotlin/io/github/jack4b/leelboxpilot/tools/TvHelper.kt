package io.github.jack4b.leelboxpilot.tools

import io.github.jack4b.leelboxpilot.adb.AdbClosedException
import io.github.jack4b.leelboxpilot.adb.AdbConnection
import io.github.jack4b.leelboxpilot.adb.AdbException
import io.github.jack4b.leelboxpilot.adb.ShellSession
import io.github.jack4b.leelboxpilot.adb.openShell
import io.github.jack4b.leelboxpilot.adb.shell
import io.github.jack4b.leelboxpilot.adb.sync
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.Closeable
import java.io.IOException
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

class HelperException(message: String) : AdbException(message)

data class TvApp(val packageName: String, val label: String, val onTvLauncher: Boolean, val onPhoneLauncher: Boolean)

enum class KeyAction { DOWN, UP, CLICK }
enum class TouchAction { DOWN, UP, MOVE }

/** Klient pomocnika na TV. Kanałem jest stdin/stdout sesji ADB. */
class TvHelper private constructor(private val session: ShellSession) : Closeable {
    private val nextId = AtomicInteger(1)
    private val pending = ConcurrentHashMap<Int, CompletableDeferred<ByteArray>>()
    private val end = CompletableDeferred<Unit>()

    var hasMouse = false
        private set

    val closed: Deferred<Unit> get() = end

    init {
        thread(name = "tv-helper", isDaemon = true) { readLoop() }
    }

    private fun readLoop() {
        val errors = StringBuilder()
        var buffer = ByteArray(0)
        try {
            while (true) {
                val event = session.next() ?: break
                if (event !is ShellSession.Event.Output) break
                if (event.isError) {
                    if (errors.length < 4000) errors.append(event.data.decodeToString())
                    continue
                }
                buffer += event.data
                var position = 0
                while (buffer.size - position >= HEADER) {
                    val header = ByteBuffer.wrap(buffer, position, HEADER)
                    val id = header.int
                    val status = header.get()
                    val size = header.int
                    if (size !in 0..MAX_REPLY) throw HelperException("Nieprawidłowa odpowiedź pomocnika")
                    if (buffer.size - position - HEADER < size) break
                    val data = buffer.copyOfRange(position + HEADER, position + HEADER + size)
                    position += HEADER + size
                    val waiting = pending.remove(id) ?: continue
                    if (status == 0.toByte()) waiting.complete(data)
                    else waiting.completeExceptionally(HelperException(data.decodeToString()))
                }
                buffer = buffer.copyOfRange(position, buffer.size)
            }
        } catch (_: IOException) {
            // Zerwane połączenie zgłaszamy niżej wszystkim oczekującym.
        }
        end.complete(Unit)
        val reason = errors.lineSequence().firstOrNull { it.isNotBlank() } ?: "Pomocnik zakończył pracę"
        pending.values.forEach { it.completeExceptionally(HelperException(reason)) }
        pending.clear()
    }

    private suspend fun request(operation: Int, data: ByteArray = ByteArray(0), timeoutMs: Long = 5_000): ByteArray {
        val id = nextId.getAndIncrement()
        val reply = CompletableDeferred<ByteArray>()
        pending[id] = reply
        try {
            withContext(Dispatchers.IO) { send(id, operation, data) }
            if (end.isCompleted) throw AdbClosedException("Pomocnik zakończył pracę")
            return withTimeout(timeoutMs) { reply.await() }
        } catch (_: TimeoutCancellationException) {
            throw HelperException("Przystawka nie odpowiedziała na czas")
        } finally {
            pending.remove(id)
        }
    }

    private fun send(id: Int, operation: Int, data: ByteArray) =
        session.write(ByteBuffer.allocate(HEADER + data.size).putInt(id).put(operation.toByte()).putInt(data.size).put(data).array())

    /** Bez odpowiedzi: przy ruchu liczy się szybkość, a zgubiony krok nie ma znaczenia. */
    private suspend fun post(operation: Int, data: ByteArray) = withContext(Dispatchers.IO) { send(0, operation, data) }

    suspend fun key(code: Int, action: KeyAction, meta: Int = 0) =
        post(KEY, ByteBuffer.allocate(9).put(action.ordinal.toByte()).putInt(code).putInt(meta).array())

    /** Kasuje znaki przed kursorem i wpisuje tekst. Wraca, gdy pole na TV przetworzyło zmianę. */
    suspend fun text(delta: TextDelta) {
        val insertion = delta.insertion.encodeToByteArray()
        request(TEXT, ByteBuffer.allocate(4 + insertion.size).putInt(delta.deletions).put(insertion).array(), 30_000)
    }

    suspend fun text(value: String) = text(TextDelta(0, value))

    suspend fun clipboard(): String = request(CLIPBOARD_GET).decodeToString()

    suspend fun setClipboard(value: String) {
        request(CLIPBOARD_SET, value.encodeToByteArray())
    }

    suspend fun touch(action: TouchAction, x: Float, y: Float) =
        post(TOUCH, ByteBuffer.allocate(9).put(action.ordinal.toByte()).putFloat(x).putFloat(y).array())

    suspend fun mouse(dx: Int, dy: Int, wheel: Int = 0, pressed: Boolean = false) = post(
        MOUSE,
        ByteBuffer.allocate(6).put(if (pressed) 1 else 0).putShort(dx.coerceIn(-4000, 4000).toShort())
            .putShort(dy.coerceIn(-4000, 4000).toShort()).put(wheel.coerceIn(-127, 127).toByte()).array(),
    )

    suspend fun apps(): List<TvApp> = request(APPS, timeoutMs = 60_000).decodeToString().lineSequence().mapNotNull { line ->
        val parts = line.split('\t', limit = 3)
        if (parts.size < 3 || !Shell.isPackageName(parts[0])) null else TvApp(parts[0], parts[2], 'T' in parts[1], 'P' in parts[1])
    }.toList()

    /** Ikona PNG 144 × 144. */
    suspend fun icon(packageName: String): ByteArray = request(ICON, Shell.pkg(packageName).encodeToByteArray(), 30_000)

    /** Odtwarzacze działające na TV, od najważniejszego. */
    suspend fun media(): List<TvNowPlaying> = MediaSessions.parseHelper(request(MEDIA, timeoutMs = 6_000).decodeToString())

    override fun close() = session.close()

    companion object {
        private const val HEADER = 9
        private const val MAX_REPLY = 8 * 1024 * 1024
        private const val VERSION = 1

        private const val PING = 1
        private const val KEY = 2
        private const val TEXT = 3
        private const val CLIPBOARD_GET = 4
        private const val CLIPBOARD_SET = 5
        private const val TOUCH = 6
        private const val MOUSE = 7
        private const val APPS = 8
        private const val ICON = 9
        private const val MEDIA = 10

        private const val DIRECTORY = "/data/local/tmp"
        private const val PREFIX = "leelbox-pilot-"

        /** Wysyła [binary], jeśli tej wersji jeszcze nie ma, i uruchamia proces. */
        suspend fun start(connection: AdbConnection, binary: ByteArray): TvHelper {
            val hash = MessageDigest.getInstance("SHA-256").digest(binary).joinToString("") { "%02x".format(it) }
            val path = "$DIRECTORY/$PREFIX${hash.take(16)}.apk"
            val present = connection.shell("sha256sum $path 2>/dev/null").stdout.startsWith(hash)
            if (!present) {
                remove(connection)
                connection.sync { it.push(binary.inputStream(), path, 0, mode = 0x124) }
            }
            val session = runInterruptible(Dispatchers.IO) {
                connection.openShell("CLASSPATH=$path exec app_process / io.github.jack4b.leelboxpilot.helper.Main")
            }
            val helper = TvHelper(session)
            try {
                val hello = ByteBuffer.wrap(helper.request(PING, timeoutMs = 20_000))
                if (hello.int != VERSION) throw HelperException("Niezgodna wersja pomocnika")
                helper.hasMouse = hello.get() == 1.toByte()
            } catch (e: Throwable) {
                helper.close()
                throw e
            }
            return helper
        }

        suspend fun remove(connection: AdbConnection) {
            connection.shell("rm -f $DIRECTORY/$PREFIX*.apk")
        }
    }
}
