package io.github.jack4b.leelboxpilot.remote

import io.github.jack4b.leelboxpilot.adb.AdbKey
import io.github.jack4b.leelboxpilot.adb.PhoneKeyManager
import java.io.Closeable
import java.net.InetAddress
import java.net.ServerSocket
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.security.interfaces.RSAPublicKey
import java.util.concurrent.CopyOnWriteArrayList
import javax.net.ssl.SSLContext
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
    /** Treść zaznaczonego pola. */
    @Volatile var screen = ""
        private set
    @Volatile var pongs = 0
        private set
    /** Usługa odpowiada na poziomie sieci, ale nie uruchamia sterowania. */
    @Volatile var stuck = false
    /** Czy TV ogłasza obsługę głosu (bit 0x08). */
    @Volatile var voiceEnabled = true
    /** Czy TV odpowiada na KEYCODE_SEARCH wiadomością RemoteVoiceBegin. */
    @Volatile var voiceReply = true
    /** Opóźnienie odpowiedzi na KEYCODE_SEARCH. */
    @Volatile var voiceDelayMs = 0L
    val voiceBytes = java.io.ByteArrayOutputStream()
    @Volatile private var client: SSLSocket? = null
    private val pairing = server({ true }, ::pair)
    // Prawdziwe TV odrzuca obcy telefon już w uścisku TLS.
    private val control = server({ phone -> trusted.any { it.modulus == phone.modulus } }, ::serve)
    val pairingPort get() = pairing.localPort
    val port get() = control.localPort

    fun trust(phone: RSAPublicKey) = trusted.add(phone)
    fun forgetPhones() = trusted.clear()
    fun dropClient() = client?.close()
    fun endVoiceFromTv(sessionId: Int) { client?.send { bytes(31, proto { int(1, sessionId) }) } }
    fun requestVoiceFromTv(sessionId: Int, vararg packages: String) {
        client?.send { message(30) { int(1, sessionId); packages.forEach { string(2, it) } } }
    }
    fun setActiveApp(packageName: String, fieldValue: String? = null) {
        client?.send {
            message(20) {
                message(1) { int(1, 5); string(12, packageName) }
                if (fieldValue != null) message(2) { int(1, 10); string(2, fieldValue); string(6, "Szukaj") }
            }
        }
    }

    private fun server(accepts: (RSAPublicKey) -> Boolean, handle: (SSLSocket) -> Unit): ServerSocket {
        val anyone = object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<out X509Certificate>?, type: String?) {
                if (!accepts(chain!![0].publicKey as RSAPublicKey)) throw CertificateException("Obcy telefon")
            }

            override fun checkServerTrusted(chain: Array<out X509Certificate>?, type: String?) = Unit
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        }
        val context = SSLContext.getInstance("TLS").apply { init(arrayOf(PhoneKeyManager(key)), arrayOf(anyone), null) }
        val server = ServerSocket(0, 5, InetAddress.getLoopbackAddress())
        thread(isDaemon = true) {
            while (!server.isClosed) {
                val tcp = runCatching { server.accept() }.getOrNull() ?: break
                thread(isDaemon = true) {
                    runCatching {
                        val socket = context.socketFactory.createSocket(tcp, "telefon", tcp.port, false) as SSLSocket
                        socket.useClientMode = false
                        socket.needClientAuth = true
                        socket.enabledProtocols = arrayOf("TLSv1.2") // Tak jak prawdziwa usługa.
                        handle(socket)
                    }
                    // Zamknięcie gniazda z nieodczytanymi danymi zgubiłoby odmowę, zanim telefon ją przeczyta.
                    runCatching { tcp.shutdownOutput(); tcp.soTimeout = 1_000; while (tcp.getInputStream().read() >= 0) Unit }
                    runCatching { tcp.close() }
                }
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
        var counter = 9
        var voiceSession = 1
        val changes = java.util.concurrent.Executors.newSingleThreadScheduledExecutor { Thread(it).apply { isDaemon = true } }
        // Kasowanie idzie na TV wolniejszą drogą niż tekst, tak jak naprawdę.
        fun change(afterMs: Long, edit: (String) -> String) = changes.schedule({
            screen = edit(screen)
            counter++
            socket.send { message(22) { message(2) { int(1, counter); string(2, screen); string(6, "Szukaj") } } }
        }, afterMs, java.util.concurrent.TimeUnit.MILLISECONDS)
        socket.send { message(1) { int(1, if (voiceEnabled) 0x26f else 0x267); message(2) { string(1, "Atrapa") } } }
        while (true) {
            val m = socket.inputStream.readMessage()
            if (1 in m) socket.send { message(2) {} }
            if (2 in m && !stuck) {
                socket.send { message(40) { int(1, 1) } }
                socket.send { message(50) { int(6, 100); int(7, 15) } }
                socket.send { message(20) { message(1) { int(1, 4); string(12, "com.example.probe") }; message(2) { int(1, counter); string(2, screen); string(6, "Szukaj") } } }
                socket.send { message(8) { int(1, 77) } }
            }
            if (m.message(9)?.int(1) == 77) pongs++
            m.message(10)?.let { k ->
                events += "key ${k.int(1)} ${k.int(2)}"
                if (k.int(1) == 67 && k.int(2) != 2) change(40) { it.substring(0, it.offsetByCodePoints(it.length, -1)) }
                if (k.int(1) == 84 && voiceEnabled && voiceReply) {
                    val id = voiceSession++
                    changes.schedule({ socket.send { message(30) { int(1, id); string(2, "com.google.android.katniss") } } }, voiceDelayMs, java.util.concurrent.TimeUnit.MILLISECONDS)
                }
            }
            m.message(21)?.let { events += "text ${it.message(3)!!.message(2)!!.string(3)} ${it.int(1)}/${it.int(2)}" }
            m.message(21)?.let { e -> val added = e.message(3)!!.message(2)!!.string(3); change(0) { it + added } }
            m.message(30)?.let { v -> events += "voice_begin ${v.int(1)} ${v.int(10)}/${v.int(11)}/${v.int(12)}" }
            // Pole 31 od klienta to surowe próbki PCM (bez zagnieżdżonej wiadomości).
            m.bytes(31)?.let { samples ->
                synchronized(voiceBytes) { voiceBytes.write(samples) }
                events += "voice_payload ${samples.size}"
            }
            m.message(32)?.let { v -> events += "voice_end ${v.int(1)}" }
            m.message(90)?.let { l -> events += "app_link ${l.string(1)}" }
        }
    }

    override fun close() {
        pairing.close()
        control.close()
        client?.close()
    }
}
