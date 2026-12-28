package io.github.jack4b.leelboxpilot.remote

import io.github.jack4b.leelboxpilot.adb.AdbKey
import io.github.jack4b.leelboxpilot.adb.PhoneKeyManager
import java.io.Closeable
import java.net.InetAddress
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.security.interfaces.RSAPublicKey
import java.util.concurrent.CopyOnWriteArrayList
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLServerSocket
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509TrustManager
import kotlin.concurrent.thread

/** Atrapa usługi pilota na TV: prawdziwe TLS i ramki, kod parowania z pamięci. */
class FakeTvRemote(private val key: AdbKey = AdbKey.generate()) : Closeable {
    private val trusted = CopyOnWriteArrayList<RSAPublicKey>()

    /** Kolejne zdarzenia: „key 19 1”, „text ala”. */
    val events = CopyOnWriteArrayList<String>()
    @Volatile var code: String? = null
        private set
    @Volatile var pongs = 0
        private set
    @Volatile private var client: SSLSocket? = null
    private val pairing = server({ true }, ::pair)
    // Prawdziwe TV odrzuca obcy telefon już w uścisku TLS.
    private val control = server({ phone -> trusted.any { it.modulus == phone.modulus } }, ::serve)
    val pairingPort get() = pairing.localPort
    val port get() = control.localPort

    fun trust(phone: RSAPublicKey) = trusted.add(phone)
    fun forgetPhones() = trusted.clear()
    fun dropClient() = client?.close()

    private fun server(accepts: (RSAPublicKey) -> Boolean, handle: (SSLSocket) -> Unit): SSLServerSocket {
        val anyone = object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<out X509Certificate>?, type: String?) {
                if (!accepts(chain!![0].publicKey as RSAPublicKey)) throw CertificateException("Obcy telefon")
            }

            override fun checkServerTrusted(chain: Array<out X509Certificate>?, type: String?) = Unit
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        }
        val context = SSLContext.getInstance("TLS").apply { init(arrayOf(PhoneKeyManager(key)), arrayOf(anyone), null) }
        val server = context.serverSocketFactory.createServerSocket(0, 5, InetAddress.getLoopbackAddress()) as SSLServerSocket
        server.needClientAuth = true
        thread(isDaemon = true) {
            while (!server.isClosed) {
                val socket = runCatching { server.accept() as SSLSocket }.getOrNull() ?: break
                thread(isDaemon = true) { runCatching { handle(socket) }; runCatching { socket.close() } }
            }
        }
        return server
    }

    private fun SSLSocket.phone() = session.peerCertificates[0].publicKey as RSAPublicKey
    private fun SSLSocket.send(body: ProtoWriter.() -> Unit) = synchronized(this) { outputStream.write(frame(proto(body))); outputStream.flush() }

    private fun pair(socket: SSLSocket) {
        socket.startHandshake()
        fun reply(status: Int = 200, body: ProtoWriter.() -> Unit) = socket.send { int(1, 2); int(2, status); body() }
        while (true) {
            val m = socket.inputStream.readMessage()
            when {
                10 in m -> { events += "pair ${m.message(10)!!.string(2)}"; reply { message(11) { string(1, "Atrapa") } } }
                20 in m -> reply { message(20) { message(2) { int(1, 3); int(2, 6) }; int(3, 2) } }
                30 in m -> {
                    val nonce = "7F0C"
                    val sum = WifiPairing.secret(socket.phone(), key.publicKey, "00$nonce")[0]
                    code = "%02X".format(sum) + nonce
                    reply { message(31) {} }
                }
                40 in m -> {
                    val expected = WifiPairing.secret(socket.phone(), key.publicKey, code!!)
                    if (!m.message(40)!!.bytes(1).contentEquals(expected)) return reply(402) {}
                    trust(socket.phone())
                    reply { message(41) { bytes(1, expected) } }
                }
            }
        }
    }

    private fun serve(socket: SSLSocket) {
        socket.startHandshake()
        client = socket
        socket.send { message(1) { int(1, 0x26f); message(2) { string(1, "Atrapa") } } }
        while (true) {
            val m = socket.inputStream.readMessage()
            if (1 in m) socket.send { message(2) {} }
            if (2 in m) {
                socket.send { message(40) { int(1, 1) } }
                socket.send { message(50) { int(6, 100); int(7, 15) } }
                socket.send { message(20) { message(1) { int(1, 4); string(12, "com.example.probe") }; message(2) { int(1, 9); string(2, ""); string(6, "Szukaj") } } }
                socket.send { message(8) { int(1, 77) } }
            }
            if (m.message(9)?.int(1) == 77) pongs++
            m.message(10)?.let { events += "key ${it.int(1)} ${it.int(2)}" }
            m.message(21)?.let { events += "text ${it.message(3)!!.message(2)!!.string(3)} ${it.int(1)}/${it.int(2)}" }
        }
    }

    override fun close() {
        pairing.close()
        control.close()
        client?.close()
    }
}
