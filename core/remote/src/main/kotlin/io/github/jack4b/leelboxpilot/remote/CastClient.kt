package io.github.jack4b.leelboxpilot.remote

import io.github.jack4b.leelboxpilot.adb.LanGuard
import io.github.jack4b.leelboxpilot.adb.cancellableIo
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import java.io.Closeable
import java.io.DataInputStream
import java.io.EOFException
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.locks.ReentrantLock
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509TrustManager
import kotlin.concurrent.thread
import kotlin.concurrent.withLock

enum class CastPlayerState { IDLE, BUFFERING, PLAYING, PAUSED }

/** Na TV zamknięto odbiornik Cast, np. przyciskiem Home. */
class ReceiverClosedException : IOException("Odtwarzanie zakończono na TV")

/** Stan odtwarzania na odbiorniku Google Cast (Chromecast / Google TV / Android TV). */
data class CastMediaStatus(
    val mediaSessionId: Int = 0,
    val playerState: CastPlayerState = CastPlayerState.IDLE,
    val idleReason: String? = null,
    val currentTimeSec: Double = 0.0,
    val durationSec: Double? = null,
    val updatedAtNanos: Long = System.nanoTime(),
) {
    /** Szacowana bieżąca pozycja w sekundach między kolejnymi pakietami statusu. */
    fun estimatedPositionSec(nowNanos: Long = System.nanoTime()): Double {
        if (playerState != CastPlayerState.PLAYING) return currentTimeSec.coerceAtLeast(0.0)
        val elapsed = ((nowNanos - updatedAtNanos).coerceAtLeast(0L)) / 1_000_000_000.0
        val estimate = currentTimeSec + elapsed
        return durationSec?.let { estimate.coerceIn(0.0, it) } ?: estimate.coerceAtLeast(0.0)
    }
}

/** Odbiornik Cast w sieci lokalnej używa certyfikatu urządzenia (nie publicznego CA). Zapamiętujemy jego klucz w sesji. */
private class CastPeerTrustManager(private var pinnedFingerprint: String? = null) : X509TrustManager {
    override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) =
        throw CertificateException("Odbiornik Cast nie uwierzytelnia klienta")

    override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
        val cert = chain?.firstOrNull() ?: throw CertificateException("Brak certyfikatu odbiornika Cast")
        val pin = pinOf(cert)
        val expected = pinnedFingerprint
        if (expected == null) pinnedFingerprint = pin
        else if (expected != pin) throw CertificateException("Zmienił się certyfikat odbiornika Cast")
    }

    override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
}

/**
 * Klient protokołu Google Cast v2 (port TCP 8009, TLS + ramki protobuf + JSON).
 * Działa na certyfikowanych boxach Google TV / Android TV i Chromecastach bez żadnych dodatkowych aplikacji
 * ani ADB, korzystając wyłącznie z wbudowanego Default Media Receiver (`CC1AD845`).
 */
class CastClient private constructor(
    private val socket: SSLSocket,
    private val input: DataInputStream,
) : Closeable {
    private val writeLock = ReentrantLock()
    private val closed = AtomicBoolean(false)
    private val requestIds = AtomicInteger(1)
    private val pendingReplies = ConcurrentHashMap<Int, CompletableDeferred<JsonObject>>()
    private val receiverReady = ConcurrentHashMap<Int, CompletableDeferred<CastAppSession>>()

    @Volatile private var appSession: CastAppSession? = null

    /** Odbiornik, do którego poszło już CONNECT. Bez tego ignoruje każde polecenie. */
    @Volatile private var connectedTransport: String? = null
    private val receiverEnd = CompletableDeferred<Unit>()

    private val _status = MutableStateFlow(CastMediaStatus())
    val status: StateFlow<CastMediaStatus> = _status.asStateFlow()

    val isClosed: Boolean get() = closed.get()

    /** Kończy się, gdy ktoś zamknie odbiornik na TV, a nie ta aplikacja. */
    val receiverClosed: Deferred<Unit> get() = receiverEnd

    private data class CastAppSession(val sessionId: String, val transportId: String)

    private fun startLoops() {
        thread(name = "cast-reader", isDaemon = true) { readLoop() }
        thread(name = "cast-heartbeat", isDaemon = true) { heartbeatLoop() }
    }

    private fun heartbeatLoop() {
        while (!closed.get()) {
            try {
                Thread.sleep(HEARTBEAT_MS)
                if (closed.get()) break
                sendJson(RECEIVER_ID, NS_HEARTBEAT, buildJsonObject { put("type", "PING") })
            } catch (_: InterruptedException) {
                break
            } catch (_: IOException) {
                break
            }
        }
    }

    private fun readLoop() {
        try {
            while (!closed.get()) {
                val len = input.readInt()
                if (len !in 1..MAX_FRAME_BYTES) throw IOException("Nieprawidłowy rozmiar ramki Cast ($len)")
                val data = ByteArray(len)
                input.readFully(data)
                handleFrame(ProtoMessage.parse(data))
            }
        } catch (e: IOException) {
            shutdown(e)
        }
    }

    private fun handleFrame(frame: ProtoMessage) {
        val namespace = frame.string(4)
        val payload = frame.string(6)
        if (payload.isEmpty()) return
        val json = runCatching { JSON.parseToJsonElement(payload) as? JsonObject }.getOrNull() ?: return
        val type = (json["type"] as? JsonPrimitive)?.content.orEmpty()

        when (namespace) {
            NS_HEARTBEAT -> if (type == "PING") {
                runCatching { sendJson(RECEIVER_ID, NS_HEARTBEAT, buildJsonObject { put("type", "PONG") }) }.let {}
            }
            NS_CONNECTION -> if (type == "CLOSE" && frame.string(2) == appSession?.transportId) receiverGone()
            NS_RECEIVER -> if (type == "RECEIVER_STATUS") {
                val found = extractDefaultReceiver(json)
                if (found != null) {
                    appSession = found
                    receiverReady.values.forEach { it.complete(found) }
                } else if (appSession != null) {
                    receiverGone()
                }
                completeReply(json)
            }
            NS_MEDIA -> {
                if (type == "MEDIA_STATUS") updateMediaStatus(json)
                completeReply(json)
            }
        }
    }

    private fun receiverGone() {
        appSession = null
        connectedTransport = null
        _status.value = CastMediaStatus()
        receiverEnd.complete(Unit)
    }

    private fun completeReply(json: JsonObject) {
        val reqId = (json["requestId"] as? JsonPrimitive)?.intOrNull ?: return
        pendingReplies.remove(reqId)?.complete(json)
    }

    private fun extractDefaultReceiver(json: JsonObject): CastAppSession? {
        val status = json["status"] as? JsonObject ?: return null
        val apps = status["applications"] as? JsonArray ?: return null
        for (el in apps) {
            val obj = el as? JsonObject ?: continue
            if ((obj["appId"] as? JsonPrimitive)?.content == DEFAULT_MEDIA_RECEIVER_APP_ID) {
                val sessionId = (obj["sessionId"] as? JsonPrimitive)?.content.orEmpty()
                val transportId = (obj["transportId"] as? JsonPrimitive)?.content.orEmpty()
                if (sessionId.isNotEmpty() && transportId.isNotEmpty()) return CastAppSession(sessionId, transportId)
            }
        }
        return null
    }

    private fun updateMediaStatus(json: JsonObject) {
        val list = json["status"] as? JsonArray ?: return
        val first = list.firstOrNull() as? JsonObject ?: run {
            _status.value = CastMediaStatus()
            return
        }
        val mediaSessionId = (first["mediaSessionId"] as? JsonPrimitive)?.intOrNull ?: _status.value.mediaSessionId
        val stateName = (first["playerState"] as? JsonPrimitive)?.content.orEmpty()
        val state = when (stateName) {
            "PLAYING" -> CastPlayerState.PLAYING
            "PAUSED" -> CastPlayerState.PAUSED
            "BUFFERING" -> CastPlayerState.BUFFERING
            else -> CastPlayerState.IDLE
        }
        val idleReason = (first["idleReason"] as? JsonPrimitive)?.content?.takeIf { it != "null" }
        val currentTime = (first["currentTime"] as? JsonPrimitive)?.doubleOrNull ?: 0.0
        val duration = ((first["media"] as? JsonObject)?.get("duration") as? JsonPrimitive)?.doubleOrNull
            ?: _status.value.durationSec?.takeIf { mediaSessionId == _status.value.mediaSessionId }
        _status.value = CastMediaStatus(
            mediaSessionId = mediaSessionId,
            playerState = state,
            idleReason = idleReason,
            currentTimeSec = currentTime,
            durationSec = duration,
            updatedAtNanos = System.nanoTime(),
        )
    }

    /**
     * Ładuje zdjęcie albo film we wbudowanym odbiorniku Default Media Receiver.
     * @param launch czy uruchomić odbiornik, gdy nie działa
     * @throws ReceiverClosedException gdy odbiornik nie działa, a [launch] na to nie pozwala
     */
    suspend fun load(
        url: String,
        contentType: String,
        title: String,
        isImage: Boolean,
        launch: Boolean = true,
    ): CastMediaStatus {
        val session = ensureReceiver(launch)
        val reqId = requestIds.getAndIncrement()
        val reply = CompletableDeferred<JsonObject>()
        pendingReplies[reqId] = reply
        try {
            val payload = buildJsonObject {
                put("type", "LOAD")
                put("requestId", reqId)
                put("autoplay", true)
                put("currentTime", 0)
                putJsonObject("media") {
                    put("contentId", url)
                    put("streamType", "BUFFERED")
                    put("contentType", contentType)
                    putJsonObject("metadata") {
                        put("metadataType", if (isImage) 4 else 0)
                        put("title", title)
                    }
                }
            }
            runInterruptible(Dispatchers.IO) { sendJson(session.transportId, NS_MEDIA, payload) }
            val response = withTimeoutOrNull(LOAD_TIMEOUT_MS) { reply.await() }
                ?: throw IOException("Odbiornik TV nie odpowiedział na polecenie odtwarzania")
            val type = (response["type"] as? JsonPrimitive)?.content.orEmpty()
            if (type == "LOAD_FAILED" || type == "INVALID_REQUEST") {
                val reason = (response["reason"] as? JsonPrimitive)?.content ?: type
                throw IOException("TV nie mogło odtworzyć tego pliku ($reason)")
            }
            return _status.value
        } finally {
            pendingReplies.remove(reqId)
        }
    }

    suspend fun play() = mediaCommand("PLAY")
    suspend fun pause() = mediaCommand("PAUSE")

    suspend fun seek(seconds: Double) {
        val session = appSession ?: return
        val mediaId = _status.value.mediaSessionId
        if (mediaId <= 0) return
        val reqId = requestIds.getAndIncrement()
        runInterruptible(Dispatchers.IO) {
            sendJson(
                session.transportId,
                NS_MEDIA,
                buildJsonObject {
                    put("type", "SEEK")
                    put("requestId", reqId)
                    put("mediaSessionId", mediaId)
                    put("currentTime", seconds.coerceAtLeast(0.0))
                },
            )
        }
    }

    suspend fun refreshStatus() {
        val session = appSession ?: return
        val reqId = requestIds.getAndIncrement()
        runInterruptible(Dispatchers.IO) {
            sendJson(
                session.transportId,
                NS_MEDIA,
                buildJsonObject {
                    put("type", "GET_STATUS")
                    put("requestId", reqId)
                },
            )
        }
    }

    /** Zamyka aplikację odbiornika na TV, wracając na ekran główny. */
    suspend fun stopReceiver() {
        val session = appSession ?: return
        // Zerowane przed wysłaniem, żeby własne zamknięcie nie wyglądało jak zamknięcie z pilota TV.
        appSession = null
        connectedTransport = null
        val reqId = requestIds.getAndIncrement()
        runInterruptible(Dispatchers.IO) {
            runCatching {
                sendJson(
                    RECEIVER_ID,
                    NS_RECEIVER,
                    buildJsonObject {
                        put("type", "STOP")
                        put("requestId", reqId)
                        put("sessionId", session.sessionId)
                    },
                )
            }.let {}
        }
        _status.value = CastMediaStatus()
    }

    private suspend fun mediaCommand(type: String) {
        val session = appSession ?: return
        val mediaId = _status.value.mediaSessionId
        if (mediaId <= 0) return
        val reqId = requestIds.getAndIncrement()
        runInterruptible(Dispatchers.IO) {
            sendJson(
                session.transportId,
                NS_MEDIA,
                buildJsonObject {
                    put("type", type)
                    put("requestId", reqId)
                    put("mediaSessionId", mediaId)
                },
            )
        }
    }

    /** Sesja mogła pojawić się sama, z samego statusu, więc połączenie z nią sprawdzamy za każdym razem. */
    private suspend fun connectTo(session: CastAppSession): CastAppSession {
        if (connectedTransport != session.transportId) {
            runInterruptible(Dispatchers.IO) { sendJson(session.transportId, NS_CONNECTION, CONNECT_JSON) }
            connectedTransport = session.transportId
        }
        return session
    }

    private suspend fun ensureReceiver(launch: Boolean): CastAppSession {
        appSession?.let { return connectTo(it) }
        // Najpierw sprawdzamy, czy odbiornik CC1AD845 już działa.
        val statusReqId = requestIds.getAndIncrement()
        val statusReply = CompletableDeferred<JsonObject>()
        pendingReplies[statusReqId] = statusReply
        try {
            runInterruptible(Dispatchers.IO) {
                sendJson(RECEIVER_ID, NS_RECEIVER, buildJsonObject { put("type", "GET_STATUS"); put("requestId", statusReqId) })
            }
            withTimeoutOrNull(STATUS_TIMEOUT_MS) { statusReply.await() }
        } finally {
            pendingReplies.remove(statusReqId)
        }
        appSession?.let { return connectTo(it) }
        if (!launch) throw ReceiverClosedException()

        val launchReqId = requestIds.getAndIncrement()
        val launched = CompletableDeferred<CastAppSession>()
        receiverReady[launchReqId] = launched
        try {
            runInterruptible(Dispatchers.IO) {
                sendJson(
                    RECEIVER_ID,
                    NS_RECEIVER,
                    buildJsonObject {
                        put("type", "LAUNCH")
                        put("requestId", launchReqId)
                        put("appId", DEFAULT_MEDIA_RECEIVER_APP_ID)
                    },
                )
            }
            val session = withTimeoutOrNull(LAUNCH_TIMEOUT_MS) { launched.await() }
                ?: throw IOException("Nie udało się uruchomić odbiornika Google Cast na TV")
            return connectTo(session)
        } finally {
            receiverReady.remove(launchReqId)
        }
    }

    private fun sendJson(destinationId: String, namespace: String, payload: JsonObject) {
        if (closed.get()) throw IOException("Połączenie Cast zostało zamknięte")
        val message = encodeCastMessage(SENDER_ID, destinationId, namespace, payload.toString())
        writeLock.withLock {
            try {
                val out = socket.outputStream
                val size = message.size
                out.write(
                    byteArrayOf(
                        (size ushr 24).toByte(),
                        (size ushr 16).toByte(),
                        (size ushr 8).toByte(),
                        size.toByte(),
                    ),
                )
                out.write(message)
                out.flush()
            } catch (e: IOException) {
                shutdown(e)
                throw e
            }
        }
    }

    private fun shutdown(cause: Throwable?) {
        if (!closed.compareAndSet(false, true)) return
        val err = cause ?: IOException("Połączenie Cast zamknięte")
        pendingReplies.values.forEach { it.completeExceptionally(err) }
        pendingReplies.clear()
        receiverReady.values.forEach { it.completeExceptionally(err) }
        receiverReady.clear()
        runCatching { socket.close() }.let {}
    }

    override fun close() = shutdown(null)

    companion object {
        const val PORT = 8009
        const val DEFAULT_MEDIA_RECEIVER_APP_ID = "CC1AD845"
        const val SENDER_ID = "sender-0"
        const val RECEIVER_ID = "receiver-0"
        const val NS_CONNECTION = "urn:x-cast:com.google.cast.tp.connection"
        const val NS_HEARTBEAT = "urn:x-cast:com.google.cast.tp.heartbeat"
        const val NS_RECEIVER = "urn:x-cast:com.google.cast.receiver"
        const val NS_MEDIA = "urn:x-cast:com.google.cast.media"

        private const val CONNECT_TIMEOUT_MS = 4_000
        private const val SOCKET_TIMEOUT_MS = 16_000
        private const val HEARTBEAT_MS = 5_000L
        private const val STATUS_TIMEOUT_MS = 3_000L
        private const val LAUNCH_TIMEOUT_MS = 10_000L
        private const val LOAD_TIMEOUT_MS = 12_000L
        private const val MAX_FRAME_BYTES = 256 * 1024

        private val JSON = Json { ignoreUnknownKeys = true }
        private val CONNECT_JSON = buildJsonObject { put("type", "CONNECT") }

        internal fun encodeCastMessage(
            sourceId: String,
            destinationId: String,
            namespace: String,
            payloadUtf8: String,
        ): ByteArray = proto {
            int(1, 0) // CASTV2_1_0
            string(2, sourceId)
            string(3, destinationId)
            string(4, namespace)
            int(5, 0) // STRING
            string(6, payloadUtf8)
        }

        suspend fun connect(
            host: String,
            newSocket: () -> Socket = ::Socket,
            port: Int = PORT,
        ): CastClient {
            val address = runInterruptible(Dispatchers.IO) { LanGuard.resolve(host) }
            val plain = newSocket()
            val client = cancellableIo(plain) {
                plain.tcpNoDelay = true
                plain.connect(InetSocketAddress(address, port), CONNECT_TIMEOUT_MS)
                plain.soTimeout = SOCKET_TIMEOUT_MS
                val ctx = SSLContext.getInstance("TLS").apply {
                    init(null, arrayOf(CastPeerTrustManager()), null)
                }
                val tls = ctx.socketFactory.createSocket(plain, address.hostAddress, port, true) as SSLSocket
                tls.useClientMode = true
                tls.startHandshake()
                CastClient(tls, DataInputStream(tls.inputStream.buffered()))
            }
            client.startLoops()
            try {
                runInterruptible(Dispatchers.IO) {
                    client.sendJson(RECEIVER_ID, NS_CONNECTION, CONNECT_JSON)
                }
            } catch (e: Throwable) {
                client.close()
                throw e
            }
            return client
        }
    }
}
