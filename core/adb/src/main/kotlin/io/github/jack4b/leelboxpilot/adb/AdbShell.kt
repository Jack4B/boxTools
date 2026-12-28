package io.github.jack4b.leelboxpilot.adb

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withTimeout
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.DataInputStream
import java.io.EOFException
import java.nio.ByteBuffer
import java.nio.ByteOrder

data class ShellResult(val exitCode: Int, val stdout: String, val stderr: String) {
    val isSuccess get() = exitCode == 0

    /** Treść do pokazania użytkownikowi: błąd, a gdy go nie ma, zwykły wynik. */
    val message get() = stderr.ifBlank { stdout }.trim()
}

/** Sesja `shell,v2`, w której stdout, stderr i kod wyjścia są rozdzielone. */
class ShellSession internal constructor(private val stream: AdbStream) : Closeable {
    sealed interface Event {
        class Output(val data: ByteArray, val isError: Boolean) : Event
        class Exit(val code: Int) : Event
    }

    private val input = DataInputStream(stream.inputStream)

    /** Następne zdarzenie albo null, gdy połączenie się skończyło bez kodu wyjścia. */
    fun next(): Event? {
        while (true) {
            val id = input.read()
            if (id < 0) return null
            val size = Integer.reverseBytes(input.readInt())
            if (size !in 0..AdbMessage.MAX_PAYLOAD) throw AdbProtocolException("Nieprawidłowy pakiet shell")
            val data = ByteArray(size).also(input::readFully)
            when (id) {
                STDOUT -> return Event.Output(data, false)
                STDERR -> return Event.Output(data, true)
                EXIT -> return Event.Exit(data.firstOrNull()?.toInt()?.and(0xff) ?: 0)
            }
        }
    }

    fun write(data: ByteArray) = send(STDIN, data)

    fun closeInput() = send(CLOSE_STDIN, ByteArray(0))

    fun resize(rows: Int, columns: Int) = send(WINDOW_SIZE, "${rows}x$columns,0x0\u0000".encodeToByteArray())

    private fun send(id: Int, data: ByteArray) {
        val packet = ByteBuffer.allocate(5 + data.size).order(ByteOrder.LITTLE_ENDIAN)
        stream.write(packet.put(id.toByte()).putInt(data.size).put(data).array())
    }

    override fun close() = stream.close()

    private companion object {
        const val STDIN = 0
        const val STDOUT = 1
        const val STDERR = 2
        const val EXIT = 3
        const val CLOSE_STDIN = 4
        const val WINDOW_SIZE = 5
    }
}

class AdbTimeoutException(command: String) : AdbException("Przekroczono czas polecenia: ${command.take(80)}")

/** Otwiera powłokę. Pusty [command] z [pty] daje terminal interaktywny. */
fun AdbConnection.openShell(command: String = "", pty: Boolean = false): ShellSession {
    val mode = if (pty) "TERM=xterm-256color,pty" else "raw"
    return ShellSession(open("shell,v2,$mode:$command"))
}

/** Surowy strumień wyjścia bez rozdzielania stderr; do danych binarnych. */
fun AdbConnection.exec(command: String): AdbStream = open("exec:$command")

/** Wykonuje polecenie i zbiera cały wynik. */
suspend fun AdbConnection.shell(command: String, timeoutMs: Long = 30_000): ShellResult = try {
    withTimeout(timeoutMs) {
        runInterruptible(Dispatchers.IO) {
            openShell(command).use { session ->
                val out = ByteArrayOutputStream()
                val err = ByteArrayOutputStream()
                while (true) {
                    when (val event = session.next()) {
                        is ShellSession.Event.Output -> (if (event.isError) err else out).write(event.data)
                        is ShellSession.Event.Exit ->
                            return@use ShellResult(event.code, out.toString("UTF-8"), err.toString("UTF-8"))
                        null -> throw AdbClosedException("Polecenie przerwane", EOFException())
                    }
                }
                @Suppress("UNREACHABLE_CODE")
                error("")
            }
        }
    }
} catch (_: TimeoutCancellationException) {
    throw AdbTimeoutException(command)
}
