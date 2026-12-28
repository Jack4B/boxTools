package io.github.jack4b.leelboxpilot.adb

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.thread
import kotlin.concurrent.withLock

/**
 * Jedno uwierzytelnione połączenie z `adbd`. Strumienie są multipleksowane: jeden wątek czyta
 * ramki, a zapis chroni blokada trzymana tylko na czas jednej ramki.
 */
class AdbConnection private constructor(
    private val socket: Socket,
    private val input: InputStream,
    private val output: OutputStream,
    peer: AdbMessage,
    val isTls: Boolean,
) : Closeable {

    val features: Set<String>
    val properties: Map<String, String>
    private val maxPayload = peer.arg1.coerceIn(4096, AdbMessage.MAX_PAYLOAD)

    private val writeLock = ReentrantLock()
    private val nextId = AtomicInteger(1)
    private val streams = ConcurrentHashMap<Int, AdbStream>()
    private val closeSignal = CompletableDeferred<Throwable?>()

    /** Kończy się, gdy połączenie zostanie zamknięte; wartością jest przyczyna lub null. */
    val closed: Deferred<Throwable?> get() = closeSignal
    val isClosed: Boolean get() = closeSignal.isCompleted

    init {
        val banner = peer.payload.decodeToString().trimEnd('\u0000').substringAfter("::", "")
        properties = banner.split(';').filter { '=' in it }.associate { it.substringBefore('=') to it.substringAfter('=') }
        features = properties["features"].orEmpty().split(',').filter(String::isNotEmpty).toSet()
        thread(name = "adb-reader", isDaemon = true) { readLoop() }
    }

    private fun readLoop() {
        try {
            while (true) {
                val message = AdbMessage.read(input)
                val stream = streams[message.arg1]
                when (message.command) {
                    AdbMessage.OKAY -> stream?.onOkay(message.arg0)
                    AdbMessage.WRTE -> stream?.onData(message.payload)
                        ?: send(AdbMessage(AdbMessage.CLSE, message.arg1, message.arg0))
                    AdbMessage.CLSE -> stream?.onRemoteClose()
                    else -> Unit
                }
            }
        } catch (e: IOException) {
            shutdown(e)
        }
    }

    internal fun send(message: AdbMessage) {
        try {
            writeLock.withLock { message.writeTo(output) }
        } catch (e: IOException) {
            shutdown(e)
            throw AdbClosedException("Połączenie z przystawką zostało przerwane", e)
        }
    }

    /** Otwiera usługę, np. `shell,v2,raw:ls`. Blokuje do odpowiedzi przystawki. */
    fun open(service: String): AdbStream {
        if (isClosed) throw AdbClosedException("Połączenie z przystawką jest zamknięte")
        val stream = AdbStream(this, nextId.getAndIncrement(), service, minOf(maxPayload, STREAM_CHUNK))
        streams[stream.localId] = stream
        try {
            send(AdbMessage(AdbMessage.OPEN, stream.localId, 0, service.encodeToByteArray() + 0))
            stream.awaitOpen(OPEN_TIMEOUT_MS)
        } catch (e: Throwable) {
            stream.close()
            throw e
        }
        // Połączenie mogło paść między sprawdzeniem a rejestracją strumienia.
        if (isClosed) stream.onRemoteClose()
        return stream
    }

    internal fun forget(stream: AdbStream) {
        streams.remove(stream.localId)
    }

    private fun shutdown(cause: Throwable?) {
        if (!closeSignal.complete(cause)) return
        runCatching { socket.close() }
        streams.values.toList().forEach(AdbStream::onRemoteClose)
    }

    override fun close() = shutdown(null)

    companion object {
        const val DEFAULT_PORT = 5555
        private const val CONNECT_TIMEOUT_MS = 5_000
        private const val HANDSHAKE_TIMEOUT_MS = 10_000
        private const val APPROVAL_TIMEOUT_MS = 90_000
        private const val OPEN_TIMEOUT_MS = 10_000L

        /**
         * Rozmiar jednej ramki danych. 256 KB przy 100 Mb/s to ok. 20 ms, więc klawisz pilota
         * nie czeka zauważalnie na trwający transfer.
         */
        private const val STREAM_CHUNK = 256 * 1024

        private const val BANNER = "host::features=shell_v2,cmd,stat_v2,ls_v2,fixed_push_mkdir,abb,abb_exec"

        /**
         * Łączy się i uwierzytelnia. Anulowanie korutyny zamyka gniazdo.
         *
         * @param onApprovalNeeded wywoływane, gdy na TV pojawia się pytanie o zgodę
         * @param newSocket tworzy niepołączone gniazdo, np. związane z siecią Wi-Fi
         */
        suspend fun connect(
            host: String,
            port: Int,
            key: AdbKey,
            tls: AdbTls,
            keyName: String,
            onApprovalNeeded: () -> Unit = {},
            newSocket: () -> Socket = ::Socket,
        ): AdbConnection {
            val address = runInterruptible(Dispatchers.IO) { LanGuard.resolve(host) }
            val socket = newSocket()
            return cancellableIo(socket) {
                socket.tcpNoDelay = true
                socket.keepAlive = true
                socket.connect(InetSocketAddress(address, port), CONNECT_TIMEOUT_MS)
                handshake(socket, key, tls, keyName, onApprovalNeeded)
            }
        }

        private fun handshake(
            plain: Socket,
            key: AdbKey,
            tls: AdbTls,
            keyName: String,
            onApprovalNeeded: () -> Unit,
        ): AdbConnection {
            plain.soTimeout = HANDSHAKE_TIMEOUT_MS
            var socket = plain
            var input = plain.getInputStream().buffered(64 * 1024)
            var output = plain.getOutputStream()
            var secured = false
            var signatureSent = false
            var keySent = false
            AdbMessage(AdbMessage.CNXN, AdbMessage.VERSION, AdbMessage.MAX_PAYLOAD, BANNER.encodeToByteArray())
                .writeTo(output)
            while (true) {
                val message = try {
                    AdbMessage.read(input)
                } catch (e: SocketTimeoutException) {
                    if (keySent) throw AdbAuthException(AdbAuthException.Reason.NOT_APPROVED)
                    throw AdbClosedException("Przystawka nie odpowiada na protokół ADB", e)
                } catch (e: IOException) {
                    if (e is AdbException) throw e
                    // W TLS 1.3 odrzucenie certyfikatu klienta widać dopiero przy pierwszym odczycie.
                    if (secured) throw AdbAuthException(AdbAuthException.Reason.NOT_PAIRED)
                    if (keySent) throw AdbAuthException(AdbAuthException.Reason.NOT_APPROVED)
                    throw AdbClosedException("Przystawka zamknęła połączenie", e)
                }
                when (message.command) {
                    AdbMessage.CNXN -> {
                        socket.soTimeout = 0
                        return AdbConnection(socket, input, output, message, secured)
                    }

                    AdbMessage.STLS -> {
                        if (secured) throw AdbProtocolException("Powtórzone żądanie TLS")
                        AdbMessage(AdbMessage.STLS, AdbMessage.STLS_VERSION, 0).writeTo(output)
                        val session = try {
                            tls.upgrade(plain, key)
                        } catch (e: IOException) {
                            throw AdbAuthException(AdbAuthException.Reason.NOT_PAIRED).apply { initCause(e) }
                        }
                        socket = session.socket
                        input = socket.getInputStream().buffered(64 * 1024)
                        output = socket.getOutputStream()
                        secured = true
                    }

                    AdbMessage.AUTH -> {
                        if (message.arg0 != AdbMessage.AUTH_TOKEN) throw AdbProtocolException("Nieznany typ AUTH")
                        if (!signatureSent) {
                            signatureSent = true
                            AdbMessage(AdbMessage.AUTH, AdbMessage.AUTH_SIGNATURE, 0, key.sign(message.payload)).writeTo(output)
                        } else if (!keySent) {
                            keySent = true
                            plain.soTimeout = APPROVAL_TIMEOUT_MS
                            val publicKey = key.androidPublicKey(keyName).encodeToByteArray() + 0
                            AdbMessage(AdbMessage.AUTH, AdbMessage.AUTH_RSAPUBLICKEY, 0, publicKey).writeTo(output)
                            onApprovalNeeded()
                        } else {
                            throw AdbAuthException(AdbAuthException.Reason.NOT_APPROVED)
                        }
                    }

                    else -> throw AdbProtocolException("Nieoczekiwana ramka podczas łączenia")
                }
            }
        }
    }
}

/** Wykonuje blokujące I/O w tle; anulowanie zamyka [resource], co przerywa odczyt i zapis. */
internal suspend fun <T> cancellableIo(resource: Closeable, block: () -> T): T {
    val result = suspendCancellableCoroutine { continuation ->
        continuation.invokeOnCancellation { runCatching { resource.close() } }
        Dispatchers.IO.dispatch(continuation.context) {
            val outcome = runCatching(block)
            if (outcome.isFailure) runCatching { resource.close() }
            continuation.resume(outcome) { _, _, _ -> runCatching { resource.close() } }
        }
    }
    return result.getOrThrow()
}
