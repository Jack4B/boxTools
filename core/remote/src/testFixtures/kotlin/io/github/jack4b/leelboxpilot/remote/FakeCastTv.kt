package io.github.jack4b.leelboxpilot.remote

import io.github.jack4b.leelboxpilot.adb.AdbKey
import io.github.jack4b.leelboxpilot.adb.PhoneKeyManager
import java.io.Closeable
import java.io.DataInputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.CopyOnWriteArrayList
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import kotlin.concurrent.thread

/** Atrapa odbiornika Google Cast v2 (TLS, 4-bajtowa długość + CastMessage protobuf + JSON). */
class FakeCastTv(private val key: AdbKey = AdbKey.generate()) : Closeable {
    val events = CopyOnWriteArrayList<String>()
    @Volatile var loadedUrl: String? = null
        private set
    @Volatile var loadedType: String? = null
        private set
    @Volatile var failLoad = false
    /** Pliki, których odbiornik nie umie pokazać: fragmenty adresu. */
    @Volatile var broken: Set<String> = emptySet()
    @Volatile var launches = 0
        private set
    @Volatile private var exit: () -> Unit = {}
    @Volatile private var launch: () -> Unit = {}
    @Volatile private var finish: (String) -> Unit = {}

    /** Ktoś wychodzi z odbiornika pilotem TV. */
    fun exitFromTv() = exit()

    /** Inny telefon uruchamia ten sam odbiornik. */
    fun launchFromOther() = launch()

    /** Film się skończył albo odtwarzacz się poddał. */
    fun endVideo(reason: String) = finish(reason)
    @Volatile var durationSec = 120.0

    /** Odbiornik działa dalej, gdy telefon połączy się ponownie. */
    @Volatile private var launched = false

    private val server = ServerSocket(0, 5, InetAddress.getLoopbackAddress())
    val port: Int get() = server.localPort

    init {
        val ctx = SSLContext.getInstance("TLS").apply { init(arrayOf(PhoneKeyManager(key)), null, null) }
        thread(name = "fake-cast-accept", isDaemon = true) {
            while (!server.isClosed) {
                val tcp = runCatching { server.accept() }.getOrNull() ?: break
                thread(name = "fake-cast-client", isDaemon = true) {
                    runCatching {
                        val tls = ctx.socketFactory.createSocket(tcp, "cast-client", tcp.port, true) as SSLSocket
                        tls.useClientMode = false
                        tls.startHandshake()
                        serve(tls)
                    }.let {}
                    runCatching { tcp.close() }.let {}
                }
            }
        }
    }

    private fun serve(socket: SSLSocket) {
        val input = DataInputStream(socket.inputStream.buffered())
        var connected = false
        var mediaSessionId = 0
        var playerState = "IDLE"
        var currentTime = 0.0

        fun send(sourceId: String, destinationId: String, namespace: String, json: String) {
            val frame = CastClient.encodeCastMessage(sourceId, destinationId, namespace, json)
            synchronized(socket) {
                val out = socket.outputStream
                val size = frame.size
                out.write(byteArrayOf((size ushr 24).toByte(), (size ushr 16).toByte(), (size ushr 8).toByte(), size.toByte()))
                out.write(frame)
                out.flush()
            }
        }

        fun receiverStatus(reqId: Int) {
            val apps = if (launched) """[{"appId":"CC1AD845","sessionId":"sess-1","transportId":"web-1"}]""" else "[]"
            send("receiver-0", "sender-0", CastClient.NS_RECEIVER, """{"type":"RECEIVER_STATUS","requestId":$reqId,"status":{"applications":$apps}}""")
        }

        fun mediaStatus(reqId: Int) {
            val mediaJson = if (mediaSessionId > 0) ""","media":{"duration":$durationSec}""" else ""
            val statusList = if (mediaSessionId > 0) """[{"mediaSessionId":$mediaSessionId,"playerState":"$playerState","currentTime":$currentTime$mediaJson}]""" else "[]"
            send("web-1", "sender-0", CastClient.NS_MEDIA, """{"type":"MEDIA_STATUS","requestId":$reqId,"status":$statusList}""")
        }

        exit = {
            launched = false
            connected = false
            mediaSessionId = 0
            receiverStatus(0)
        }
        launch = {
            launched = true
            receiverStatus(0)
        }
        finish = { reason ->
            send("web-1", "sender-0", CastClient.NS_MEDIA, """{"type":"MEDIA_STATUS","requestId":0,"status":[{"mediaSessionId":$mediaSessionId,"playerState":"IDLE","idleReason":"$reason","currentTime":0}]}""")
        }
        while (!server.isClosed) {
            val len = input.readInt()
            val bytes = ByteArray(len)
            input.readFully(bytes)
            val msg = ProtoMessage.parse(bytes)
            val ns = msg.string(4)
            val payload = msg.string(6)
            val type = Regex(""""type"\s*:\s*"([^"]+)"""").find(payload)?.groupValues?.get(1).orEmpty()
            val reqId = Regex(""""requestId"\s*:\s*(\d+)""").find(payload)?.groupValues?.get(1)?.toIntOrNull() ?: 0
            events += "$ns:$type"

            // Prawdziwy odbiornik nie odpowiada nikomu, kto się z nim nie połączył.
            if (msg.string(3) == "web-1") {
                if (ns == CastClient.NS_CONNECTION && type == "CONNECT") connected = true
                if (!connected) continue
            }

            when (ns) {
                CastClient.NS_HEARTBEAT -> if (type == "PING") {
                    send("receiver-0", "sender-0", CastClient.NS_HEARTBEAT, """{"type":"PONG"}""")
                }
                CastClient.NS_RECEIVER -> when (type) {
                    "GET_STATUS" -> receiverStatus(reqId)
                    "LAUNCH" -> {
                        launched = true
                        launches++
                        receiverStatus(reqId)
                    }
                    "STOP" -> {
                        launched = false
                        connected = false
                        mediaSessionId = 0
                        playerState = "IDLE"
                        receiverStatus(reqId)
                    }
                }
                CastClient.NS_MEDIA -> when (type) {
                    "LOAD" -> {
                        if (failLoad || broken.any { it in payload }) {
                            send("web-1", "sender-0", CastClient.NS_MEDIA, """{"type":"LOAD_FAILED","requestId":$reqId,"reason":"UNSUPPORTED"}""")
                        } else {
                            loadedUrl = Regex(""""contentId"\s*:\s*"([^"]+)"""").find(payload)?.groupValues?.get(1)
                            loadedType = Regex(""""contentType"\s*:\s*"([^"]+)"""").find(payload)?.groupValues?.get(1)
                            mediaSessionId++
                            playerState = "PLAYING"
                            currentTime = 0.0
                            mediaStatus(reqId)
                        }
                    }
                    "PAUSE" -> {
                        playerState = "PAUSED"
                        mediaStatus(reqId)
                    }
                    "PLAY" -> {
                        playerState = "PLAYING"
                        mediaStatus(reqId)
                    }
                    "SEEK" -> {
                        currentTime = Regex(""""currentTime"\s*:\s*([0-9.]+)""").find(payload)?.groupValues?.get(1)?.toDoubleOrNull() ?: currentTime
                        mediaStatus(reqId)
                    }
                    "GET_STATUS" -> mediaStatus(reqId)
                }
            }
        }
    }

    override fun close() {
        runCatching { server.close() }.let {}
    }
}
