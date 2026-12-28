package io.github.jack4b.leelboxpilot.adb

import java.io.Closeable
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** Dwukierunkowy strumień w ramach [AdbConnection]. Metody blokują i dają się przerwać. */
class AdbStream internal constructor(
    private val connection: AdbConnection,
    internal val localId: Int,
    private val service: String,
    private val chunk: Int,
) : Closeable {
    @Volatile private var remoteId = 0
    @Volatile private var remoteClosed = false
    private val opened = CountDownLatch(1)
    private val incoming = LinkedBlockingQueue<ByteArray>()
    private val writable = Semaphore(0)
    private val closing = AtomicBoolean(false)

    internal fun awaitOpen(timeoutMs: Long) {
        if (!opened.await(timeoutMs, TimeUnit.MILLISECONDS)) throw AdbClosedException("Przystawka nie odpowiada")
        if (remoteId == 0) {
            if (connection.isClosed) throw AdbClosedException("Połączenie z przystawką zostało przerwane")
            throw AdbServiceException(service)
        }
    }

    internal fun onOkay(id: Int) {
        if (remoteId == 0) remoteId = id
        opened.countDown()
        writable.release()
    }

    internal fun onData(data: ByteArray) {
        incoming.offer(data)
    }

    internal fun onRemoteClose() {
        remoteClosed = true
        incoming.offer(END)
        opened.countDown()
        writable.release()
        connection.forget(this)
    }

    /** Następna porcja danych albo null na końcu strumienia. */
    fun read(): ByteArray? {
        val data = incoming.take()
        if (data === END) {
            incoming.offer(END)
            return null
        }
        // Potwierdzenie dopiero po odebraniu przez czytelnika ogranicza zużycie pamięci.
        if (!remoteClosed && !closing.get()) {
            connection.send(AdbMessage(AdbMessage.OKAY, localId, remoteId))
        }
        return data
    }

    fun write(data: ByteArray, offset: Int = 0, length: Int = data.size) {
        var position = offset
        val end = offset + length
        while (position < end) {
            writable.acquire()
            if (remoteClosed || closing.get()) {
                writable.release()
                throw AdbClosedException("Strumień został zamknięty")
            }
            val size = minOf(chunk, end - position)
            connection.send(
                AdbMessage(AdbMessage.WRTE, localId, remoteId, data.copyOfRange(position, position + size)),
            )
            position += size
        }
    }

    override fun close() {
        if (!closing.compareAndSet(false, true)) return
        if (!remoteClosed && !connection.isClosed) {
            runCatching { connection.send(AdbMessage(AdbMessage.CLSE, localId, remoteId)) }
        }
        connection.forget(this)
        incoming.offer(END)
        writable.release()
    }

    val inputStream: InputStream = object : InputStream() {
        private var current = END
        private var position = 0

        private fun fill(): Boolean {
            while (position == current.size) {
                current = this@AdbStream.read() ?: return false
                position = 0
            }
            return true
        }

        override fun read(): Int = if (fill()) current[position++].toInt() and 0xff else -1

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (len == 0) return 0
            if (!fill()) return -1
            val size = minOf(len, current.size - position)
            current.copyInto(b, off, position, position + size)
            position += size
            return size
        }

        override fun available() = current.size - position
        override fun close() = this@AdbStream.close()
    }

    val outputStream: OutputStream = object : OutputStream() {
        override fun write(b: Int) = this@AdbStream.write(byteArrayOf(b.toByte()))
        override fun write(b: ByteArray, off: Int, len: Int) = this@AdbStream.write(b, off, len)
        override fun close() = this@AdbStream.close()
    }

    private companion object {
        /** Znacznik końca, porównywany tożsamościowo. */
        val END = ByteArray(0)
    }
}
