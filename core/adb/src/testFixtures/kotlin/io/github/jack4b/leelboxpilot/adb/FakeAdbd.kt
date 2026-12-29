package io.github.jack4b.leelboxpilot.adb

import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.interfaces.RSAPublicKey
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import javax.crypto.Cipher
import kotlin.concurrent.thread

/** Atrapa przystawki: prawdziwe gniazdo i ramki, ale odpowiedzi z pamięci. */
class FakeAdbd(
    private val auth: Auth = Auth.KNOWN,
    private val trusted: RSAPublicKey = testKey.publicKey,
    port: Int = 0,
    private val shell: (String) -> ShellResult = { ShellResult(0, "echo:$it", "") },
) : Closeable {
    private companion object {
        /** Inne polecenia `exec:` milczą, żeby test mógł zerwać połączenie w trakcie. */
        const val PACKAGE_MANAGER = "exec:cmd package "
    }

    enum class Auth { NONE, KNOWN, APPROVE, REJECT, TLS, TLS_UNKNOWN }

    private val server = ServerSocket(port, 5, InetAddress.getLoopbackAddress())
    val port get() = server.localPort
    val files = ConcurrentHashMap<String, ByteArray>()
    val directories: MutableSet<String> = ConcurrentHashMap.newKeySet()
    val services = CopyOnWriteArrayList<String>()
    @Volatile var syncFailure: String? = null
    @Volatile private var client: Socket? = null

    init {
        thread(isDaemon = true) {
            while (!server.isClosed) {
                val socket = runCatching { server.accept() }.getOrNull() ?: break
                client = socket
                thread(isDaemon = true) { runCatching { serve(socket) }; runCatching { socket.close() } }
            }
        }
    }

    fun dropClient() = client?.close()

    override fun close() {
        server.close()
        client?.close()
    }

    private class Stream(val local: Int, val remote: Int, val service: String) {
        val buffer = ByteArrayOutputStream()
        /** Ile bajtów APK ma jeszcze przyjść, zanim menedżer pakietów odpowie. */
        var left = 0L
        var push: Pair<String, ByteArrayOutputStream>? = null
    }

    private fun serve(plain: Socket) {
        var input = plain.getInputStream()
        var output = plain.getOutputStream()
        fun send(command: Int, a: Int, b: Int, data: ByteArray = ByteArray(0)) = AdbMessage(command, a, b, data).writeTo(output)
        val banner = "device::ro.product.model=Fake;features=shell_v2,cmd,stat_v2,ls_v2".encodeToByteArray()
        fun online() = send(AdbMessage.CNXN, AdbMessage.VERSION, 256 * 1024, banner)
        val token = ByteArray(20) { it.toByte() }
        val streams = HashMap<Int, Stream>()
        val credits = HashMap<Int, ArrayDeque<ByteArray>>()
        fun exec(stream: Stream) {
            credits[stream.local] = ArrayDeque(listOf(shell(stream.service.removePrefix("exec:")).stdout.encodeToByteArray()))
            pump(stream, credits, streams) { c, a, b, d -> send(c, a, b, d) }
        }
        while (true) {
            val m = AdbMessage.read(input)
            when (m.command) {
                AdbMessage.CNXN -> when (auth) {
                    Auth.NONE -> online()
                    Auth.TLS, Auth.TLS_UNKNOWN -> send(AdbMessage.STLS, AdbMessage.STLS_VERSION, 0)
                    else -> send(AdbMessage.AUTH, AdbMessage.AUTH_TOKEN, 0, token)
                }
                AdbMessage.STLS -> {
                    val session = testTls.upgrade(plain, AdbKey.generate(), asServer = true)
                    val peer = session.socket.session.peerCertificates[0].publicKey as RSAPublicKey
                    if (auth == Auth.TLS_UNKNOWN || peer.modulus != trusted.modulus) return
                    input = session.socket.inputStream
                    output = session.socket.outputStream
                    online()
                }
                AdbMessage.AUTH -> when (m.arg0) {
                    AdbMessage.AUTH_SIGNATURE ->
                        if (auth == Auth.KNOWN && verifies(m.payload, token)) online() else send(AdbMessage.AUTH, AdbMessage.AUTH_TOKEN, 0, token)
                    else -> if (auth == Auth.APPROVE) online() else return
                }
                AdbMessage.OPEN -> {
                    val service = m.payload.decodeToString().trimEnd('\u0000')
                    services += service
                    val stream = Stream(m.arg0 + 1000, m.arg0, service)
                    if (service.startsWith("bad:")) {
                        send(AdbMessage.CLSE, 0, m.arg0)
                        continue
                    }
                    streams[stream.local] = stream
                    send(AdbMessage.OKAY, stream.local, stream.remote)
                    if (service.startsWith("shell,v2,raw:")) {
                        val r = shell(service.removePrefix("shell,v2,raw:"))
                        val body = packet(1, r.stdout.encodeToByteArray()) + packet(2, r.stderr.encodeToByteArray()) +
                            packet(3, byteArrayOf(r.exitCode.toByte()))
                        // Celowo tnie na małe ramki, żeby sprawdzić składanie po stronie klienta.
                        credits[stream.local] = ArrayDeque(body.toList().chunked(maxOf(7, body.size / 20)).map { it.toByteArray() })
                        pump(stream, credits, streams) { c, a, b, d -> send(c, a, b, d) }
                    } else if (service.startsWith(PACKAGE_MANAGER)) {
                        stream.left = if ("install-write" in service) Regex("-S (\\d+)").find(service)!!.groupValues[1].toLong() else 0
                        if (stream.left == 0L) exec(stream)
                    }
                }
                AdbMessage.OKAY -> streams[m.arg1]?.let { s -> pump(s, credits, streams) { c, a, b, d -> send(c, a, b, d) } }
                AdbMessage.WRTE -> {
                    val stream = streams[m.arg1] ?: continue
                    send(AdbMessage.OKAY, stream.local, stream.remote)
                    if (stream.service.startsWith(PACKAGE_MANAGER)) {
                        stream.left -= m.payload.size
                        if (stream.left == 0L) exec(stream)
                    }
                    if (stream.service == "sync:") {
                        stream.buffer.write(m.payload)
                        sync(stream)?.let { reply ->
                            credits[stream.local] = ArrayDeque(reply.toList().chunked(100_000).map { it.toByteArray() })
                            pump(stream, credits, streams) { c, a, b, d -> send(c, a, b, d) }
                        }
                    }
                }
                AdbMessage.CLSE -> streams.remove(m.arg1)
            }
        }
    }

    private fun pump(
        s: Stream, credits: HashMap<Int, ArrayDeque<ByteArray>>, streams: HashMap<Int, Stream>,
        send: (Int, Int, Int, ByteArray) -> Unit,
    ) {
        val queue = credits[s.local] ?: return
        val next = queue.removeFirstOrNull()
        if (next != null) {
            send(AdbMessage.WRTE, s.local, s.remote, next)
        } else if (s.service != "sync:") {
            credits.remove(s.local)
            streams.remove(s.local)
            send(AdbMessage.CLSE, s.local, s.remote, ByteArray(0))
        }
    }

    private fun packet(id: Int, data: ByteArray) =
        ByteBuffer.allocate(5 + data.size).order(ByteOrder.LITTLE_ENDIAN).put(id.toByte()).putInt(data.size).put(data).array()

    private fun le(id: String, vararg values: Int) = ByteBuffer.allocate(4 + 4 * values.size).order(ByteOrder.LITTLE_ENDIAN)
        .put(id.encodeToByteArray()).apply { values.forEach(::putInt) }.array()

    private fun sync(stream: Stream): ByteArray? {
        val reply = ByteArrayOutputStream()
        while (stream.buffer.size() >= 8) {
            val all = stream.buffer.toByteArray()
            val id = all.copyOf(4).decodeToString()
            val size = ByteBuffer.wrap(all).order(ByteOrder.LITTLE_ENDIAN).getInt(4)
            val body = if (id == "DONE") 0 else size
            if (all.size < 8 + body) break
            val data = all.copyOfRange(8, 8 + body)
            stream.buffer.reset()
            stream.buffer.write(all, 8 + body, all.size - 8 - body)
            when (id) {
                "SEND" -> stream.push = data.decodeToString().substringBeforeLast(',') to ByteArrayOutputStream()
                "DATA" -> {
                    val failure = syncFailure
                    if (failure != null) {
                        reply.write(le("FAIL", failure.length) + failure.encodeToByteArray())
                        syncFailure = null
                    } else stream.push!!.second.write(data)
                }
                "DONE" -> {
                    stream.push!!.let { files[it.first] = it.second.toByteArray() }
                    reply.write(le("OKAY", 0))
                }
                "RECV" -> {
                    val file = files[data.decodeToString()]
                    if (file == null) {
                        reply.write(le("FAIL", 9) + "not found".encodeToByteArray())
                    } else {
                        file.toList().chunked(65536).forEach { reply.write(le("DATA", it.size) + it.toByteArray()) }
                        reply.write(le("DONE", 0))
                    }
                }
                "STA2" -> reply.write("STA2".encodeToByteArray() + stat(files[data.decodeToString()]?.size ?: -1, isDirectory = data.decodeToString().trimEnd('/') in directories))
                "LIS2" -> {
                    val folder = data.decodeToString().trimEnd('/')
                    (files.mapValues { it.value.size } + directories.associateWith { -1 }).filterKeys { it.substringBeforeLast('/') == folder }.forEach { (path, size) ->
                        val name = path.substringAfterLast('/').encodeToByteArray()
                        reply.write("DNT2".encodeToByteArray() + stat(size, isDirectory = size < 0) + le("", name.size).copyOf(4) + name)
                    }
                    reply.write("DONE".encodeToByteArray() + ByteArray(72))
                }
            }
        }
        return reply.toByteArray().takeIf { it.isNotEmpty() }
    }

    private fun stat(size: Int, isDirectory: Boolean = false): ByteArray = ByteBuffer.allocate(68).order(ByteOrder.LITTLE_ENDIAN)
        .putInt(0, if (size < 0 && !isDirectory) 2 else 0).putInt(20, if (isDirectory) 0x41ED else if (size < 0) 0 else 0x81A4)
        .putLong(36, maxOf(size, 0).toLong()).putLong(52, 1_700_000_000L).array()

    private fun verifies(signature: ByteArray, token: ByteArray): Boolean = runCatching {
        Cipher.getInstance("RSA/ECB/PKCS1Padding").run {
            init(Cipher.DECRYPT_MODE, trusted)
            doFinal(signature)
        }.takeLast(20) == token.toList()
    }.getOrDefault(false)
}
