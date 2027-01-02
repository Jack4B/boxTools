package io.github.jack4b.leelboxpilot.remote

import javax.security.auth.x500.X500Principal
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.delay
import io.github.jack4b.leelboxpilot.tools.Keys
import io.github.jack4b.leelboxpilot.adb.AdbKey
import io.github.jack4b.leelboxpilot.adb.LanGuard
import io.github.jack4b.leelboxpilot.adb.PhoneKeyManager
import io.github.jack4b.leelboxpilot.adb.cancellableIo
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.runInterruptible
import java.io.Closeable
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.security.MessageDigest
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.security.interfaces.RSAPublicKey
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.locks.ReentrantLock
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLException
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509TrustManager
import kotlin.concurrent.thread
import kotlin.concurrent.withLock

open class RemoteException(message: String, cause: Throwable? = null) : IOException(message, cause)
class RemoteProtocolException(message: String, cause: Throwable? = null) : RemoteException(message, cause)
class RemoteClosedException(message: String, cause: Throwable? = null) : RemoteException(message, cause)

/** TV nie zna tego telefonu albo pod tym adresem jest inne TV niż przy parowaniu. */
class RemoteNotPairedException(cause: Throwable? = null) : RemoteException("Telefon nie jest sparowany z tym TV", cause)
class WrongCodeException : RemoteException("Błędny kod")

/** Skrót klucza TV zapamiętany przy parowaniu. Dzięki niemu nikt w sieci nie podszyje się pod TV. */
internal fun pinOf(certificate: X509Certificate): String =
    MessageDigest.getInstance("SHA-256").digest(certificate.publicKey.encoded).joinToString("") { "%02x".format(it) }

private class PinnedPeer(private val pin: String?) : X509TrustManager {
    override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = throw CertificateException()
    override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
        val certificate = chain?.firstOrNull() ?: throw CertificateException("Brak certyfikatu TV")
        // Przy parowaniu tożsamość obu stron potwierdza kod z ekranu, który zależy od obu certyfikatów.
        if (pin != null && pinOf(certificate) != pin) throw CertificateException("Inny certyfikat niż przy parowaniu")
    }

    override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
}

private const val CONNECT_TIMEOUT_MS = 5_000

private fun openTls(plain: Socket, address: InetSocketAddress, key: AdbKey, pin: String?): SSLSocket {
    plain.tcpNoDelay = true
    plain.connect(address, CONNECT_TIMEOUT_MS)
    plain.soTimeout = 10_000
    val context = SSLContext.getInstance("TLS").apply { init(arrayOf(PhoneKeyManager(key)), arrayOf(PinnedPeer(pin)), null) }
    val tls = context.socketFactory.createSocket(plain, address.address.hostAddress, address.port, true) as SSLSocket
    tls.useClientMode = true
    tls.startHandshake()
    return tls
}

/**
 * Parowanie z usługą pilota na Android TV i Google TV. TV pokazuje sześć znaków, a telefon odsyła skrót
 * policzony z obu certyfikatów i tego kodu.
 */
class WifiPairing private constructor(private val socket: SSLSocket, private val key: AdbKey, val tvName: String) : Closeable {

    /** Wysyła kod z ekranu TV. Zwraca skrót klucza TV do zapamiętania. Literówkę wykrywa od razu, bez zużywania próby. */
    suspend fun finish(code: String): String {
        val clean = code.trim().uppercase()
        if (!CODE.matches(clean)) throw WrongCodeException()
        val certificate = socket.session.peerCertificates.first() as X509Certificate
        val secret = secret(key.publicKey, certificate.publicKey as RSAPublicKey, clean)
        if (secret[0] != clean.take(2).toInt(16).toByte()) throw WrongCodeException()
        cancellableIo(socket) {
            // Kod przepisuje człowiek, więc TV mogło w tym czasie zamknąć połączenie.
            socket.send(envelope { message(SECRET) { bytes(1, secret) } })
            socket.receive(SECRET_ACK)
        }
        close()
        return pinOf(certificate)
    }

    override fun close() {
        runCatching { socket.close() }
    }

    companion object {
        const val PORT = 6467
        private val CODE = Regex("[0-9A-F]{6}")
        private const val REQUEST = 10
        private const val REQUEST_ACK = 11
        private const val OPTIONS = 20
        private const val CONFIGURATION = 30
        private const val CONFIGURATION_ACK = 31
        private const val SECRET = 40
        private const val SECRET_ACK = 41
        private const val STATUS_OK = 200
        private const val DN_QUALIFIER = "2.5.4.46"
        private const val STATUS_BAD_SECRET = 402

        /** Po powrocie z tej funkcji TV pokazuje kod. [phoneName] widać na TV. */
        suspend fun start(host: String, key: AdbKey, phoneName: String, newSocket: () -> Socket = ::Socket, port: Int = PORT): WifiPairing {
            val address = runInterruptible(Dispatchers.IO) { LanGuard.resolve(host) }
            val plain = newSocket()
            return cancellableIo(plain) {
                val socket = openTls(plain, InetSocketAddress(address, port), key, null)
                fun ProtoWriter.hexCode(field: Int) = message(field) { int(1, 3); int(2, 6) }
                socket.send(envelope { message(REQUEST) { string(1, "atvremote"); string(2, phoneName) } })
                val name = socket.receive(REQUEST_ACK).string(1).ifBlank { nameOf((socket.session.peerCertificates.first() as X509Certificate).subjectX500Principal) }
                socket.send(envelope { message(OPTIONS) { hexCode(1); int(3, 1) } })
                socket.receive(OPTIONS)
                socket.send(envelope { message(CONFIGURATION) { hexCode(1); int(2, 1) } })
                socket.receive(CONFIGURATION_ACK)
                WifiPairing(socket, key, name)
            }
        }

        /** Usługa Google podaje nazwę TV tylko w certyfikacie: „produkt/urządzenie/Nazwa TV” i „atvremote/…/Nazwa TV/MAC”. */
        internal fun nameOf(principal: X500Principal): String {
            val subject = principal.getName(X500Principal.RFC2253, mapOf(DN_QUALIFIER to "DNQ"))
            fun part(key: String) = Regex("(?:^|[,+])$key=((?:\\\\.|[^,+\\\\])*)").find(subject)?.groupValues?.get(1)?.replace(Regex("\\\\(.)"), "$1")?.split('/')
            return part("DNQ")?.last() ?: part("CN")?.dropLast(1)?.drop(1)?.lastOrNull().orEmpty()
        }

        private fun envelope(body: ProtoWriter.() -> Unit) = proto { int(1, 2); int(2, STATUS_OK); body() }

        private fun SSLSocket.send(message: ByteArray) = outputStream.run { write(frame(message)); flush() }

        private fun SSLSocket.receive(field: Int): ProtoMessage {
            val message = inputStream.readMessage()
            when (val status = message.int(2)) {
                STATUS_OK -> Unit
                STATUS_BAD_SECRET -> throw WrongCodeException()
                else -> throw RemoteProtocolException("TV odrzuciło parowanie ($status)")
            }
            return message.message(field) ?: throw RemoteProtocolException("Nieoczekiwana odpowiedź TV")
        }

        internal fun secret(phone: RSAPublicKey, tv: RSAPublicKey, code: String): ByteArray = MessageDigest.getInstance("SHA-256").run {
            listOf(phone, tv).forEach { k -> listOf(k.modulus, k.publicExponent).forEach { update(it.toByteArray().dropWhile { b -> b == 0.toByte() }.toByteArray()) } }
            // Dwa pierwsze znaki to suma kontrolna, więc skrót obejmuje tylko pozostałe.
            digest(code.drop(2).chunked(2).map { it.toInt(16).toByte() }.toByteArray())
        }
    }
}

enum class KeyDirection(internal val value: Int) { DOWN(1), UP(2), CLICK(3) }

data class TvVolume(val level: Int, val max: Int, val muted: Boolean)

/** Pole tekstowe zaznaczone na TV. Liczniki trzeba odesłać z tekstem, inaczej TV uzna go za spóźniony. */
data class TvField(val counter: Int, val value: String, val label: String)

/** Prośba o mikrofon wysłana przez samą aplikację na TV (np. Szukaj w TiviMate, YouTube lub Spotify). */
data class VoiceRequest(val sessionId: Int, val packages: List<String> = emptyList(), val receivedAtNanos: Long = System.nanoTime()) {
    /** Stara prośba nie może włączyć mikrofonu, np. po powrocie do aplikacji po godzinie. */
    fun isFresh(nowNanos: Long = System.nanoTime()) = nowNanos - receivedAtNanos < FRESH_NANOS

    private companion object {
        const val FRESH_NANOS = 8_000_000_000L
    }
}

/**
 * Aktywna sesja głosowa w protokole Android TV Remote v2.
 * Buforuje próbki PCM 16-bit LE mono i wysyła je jako surowe bajty w polu 31 (`remote_voice_payload`),
 * w równych paczkach po 100 ms bez dopełniania zerami.
 */
class VoiceSession internal constructor(
    val sessionId: Int,
    val sampleRate: Int,
    val chunkSize: Int,
    private val remote: WifiRemote,
    val packages: List<String> = emptyList(),
    val initiatedByTv: Boolean = false,
) : Closeable {
    private val ended = AtomicBoolean(false)
    private val bufferLock = Any()
    private val pending = java.io.ByteArrayOutputStream(chunkSize)

    val isEnded: Boolean get() = ended.get()

    internal fun markEndedByTv() {
        ended.set(true)
        synchronized(bufferLock) { pending.reset() }
    }

    suspend fun send(samples: ByteArray): Boolean {
        if (ended.get()) return false
        if (samples.isEmpty()) return true
        val ready = synchronized(bufferLock) {
            if (ended.get()) return false
            pending.write(samples)
            drainChunks(flushAll = false)
        }
        for (chunk in ready) {
            if (ended.get()) return false
            remote.sendVoicePayload(chunk)
        }
        return !ended.get()
    }

    suspend fun finish(flushTail: Boolean = true) {
        if (!ended.compareAndSet(false, true)) return
        val tail = synchronized(bufferLock) {
            if (flushTail) drainChunks(flushAll = true) else {
                pending.reset()
                emptyList()
            }
        }
        remote.clearActiveVoice(this)
        runInterruptible(Dispatchers.IO) {
            try {
                for (chunk in tail) remote.sendVoicePayloadBlocking(chunk)
                remote.endVoice(sessionId)
            } catch (_: IOException) {
            }
        }
    }

    override fun close() {
        if (!ended.compareAndSet(false, true)) return
        synchronized(bufferLock) { pending.reset() }
        remote.clearActiveVoice(this)
        remote.endVoiceLater(sessionId)
    }

    private fun drainChunks(flushAll: Boolean): List<ByteArray> {
        val total = pending.size()
        if (total == 0) return emptyList()
        if (!flushAll && total < chunkSize) return emptyList()
        val data = pending.toByteArray()
        pending.reset()
        val out = ArrayList<ByteArray>((data.size + chunkSize - 1) / chunkSize)
        var offset = 0
        while (data.size - offset >= chunkSize) {
            out += data.copyOfRange(offset, offset + chunkSize)
            offset += chunkSize
        }
        val remaining = data.size - offset
        if (remaining > 0) {
            if (flushAll) {
                // Tylko pełne 16-bitowe próbki; nieparzysty ostatni bajt zostałby i tak odrzucony przez TV.
                val even = remaining and 1.inv()
                if (even > 0) out += data.copyOfRange(offset, offset + even)
            } else {
                pending.write(data, offset, remaining)
            }
        }
        return out
    }
}

/** Oblicza rozmiar paczki 100 ms w bajtach dla PCM 16-bit mono (zawsze parzysty, <= VOICE_MAX_CHUNK). */
internal fun voiceChunkSize(sampleRate: Int): Int =
    ((sampleRate * 2 * WifiRemote.VOICE_CHUNK_MS) / 1_000).coerceIn(2, WifiRemote.VOICE_MAX_CHUNK) and 1.inv()

/**
 * Pilot przez Wi-Fi: ten sam sposób, z którego korzysta aplikacja Google TV. Nie potrzebuje ADB ani opcji programisty,
 * tylko usługi Android TV Remote Service na TV.
 */
class WifiRemote private constructor(private val socket: Socket, private val input: InputStream) : Closeable {
    private val writeLock = ReentrantLock()
    private val closeSignal = CompletableDeferred<Throwable?>()
    private val started = CompletableDeferred<Unit>()
    private val pendingVoice = AtomicReference<CompletableDeferred<VoiceRequest>?>(null)
    private val activeVoice = AtomicReference<VoiceSession?>(null)
    private val _isOn = MutableStateFlow(true)
    private val _volume = MutableStateFlow<TvVolume?>(null)
    private val _app = MutableStateFlow("")
    private val _field = MutableStateFlow<TvField?>(null)
    private val _voiceRequest = MutableStateFlow<VoiceRequest?>(null)
    /** Do kiedy TV może jeszcze odpowiedzieć na nasze szukanie, z którego zrezygnowano. */
    @Volatile private var abandonedUntil = Long.MIN_VALUE
    @Volatile private var imeCounter = 0
    @Volatile private var echoes = true
    @Volatile private var lastKey = Long.MIN_VALUE / 2
    @Volatile private var negotiatedFeatures = 0

    val closed: Deferred<Throwable?> get() = closeSignal
    val isClosed: Boolean get() = closeSignal.isCompleted
    val isOn: StateFlow<Boolean> = _isOn.asStateFlow()
    val volume: StateFlow<TvVolume?> = _volume.asStateFlow()
    val app: StateFlow<String> = _app.asStateFlow()
    val field: StateFlow<TvField?> = _field.asStateFlow()
    val voiceRequest: StateFlow<VoiceRequest?> = _voiceRequest.asStateFlow()
    val supportsVoice: Boolean get() = (negotiatedFeatures and FEATURE_VOICE) != 0
    val supportsAppLinks: Boolean get() = (negotiatedFeatures and FEATURE_APP_LINK) != 0

    private fun readLoop() {
        try {
            while (true) handle(input.readMessage())
        } catch (e: IOException) {
            shutdown(e)
        }
    }

    private fun handle(m: ProtoMessage) {
        m.message(CONFIGURE)?.let { c ->
            negotiatedFeatures = c.int(1) and FEATURES
            send { message(CONFIGURE) { int(1, negotiatedFeatures); message(2) { int(3, 1); string(4, "1"); string(5, "kanapilot"); string(6, "1.0.0") } } }
        }
        if (SET_ACTIVE in m) send { message(SET_ACTIVE) { int(1, negotiatedFeatures.takeIf { it != 0 } ?: FEATURES) } }
        m.message(PING)?.let { p -> send { message(PONG) { int(1, p.int(1)) } } }
        m.message(START)?.let { _isOn.value = it.int(1) != 0; started.complete(Unit) }
        m.message(VOLUME)?.let { _volume.value = TvVolume(it.int(7), it.int(6), it.int(8) != 0) }
        m.message(IME_STATE)?.let { s ->
            s.message(1)?.let { imeCounter = it.int(1); _app.value = it.string(12) }
            _field.value = s.message(2)?.let(::field)
        }
        m.message(IME_SHOW)?.message(2)?.let { _field.value = field(it) }
        m.message(VOICE_BEGIN)?.let { v ->
            val request = VoiceRequest(v.int(1), v.strings(2).filter(String::isNotBlank))
            val waiting = pendingVoice.getAndSet(null)
            if (waiting != null) {
                waiting.complete(request)
            } else if (takeAbandoned()) {
                // Spóźniona odpowiedź na anulowane szukanie. Nikt już nie chce mówić, więc TV ma przestać słuchać.
                endVoice(request.sessionId)
            } else if (request.sessionId > 0 && activeVoice.get() == null) {
                // Aplikacja na TV (np. TiviMate, YouTube, Spotify) sama poprosiła o mikrofon.
                _voiceRequest.value = request
            }
        }
        // TV kończy sesję głosową (np. po wykryciu końca wypowiedzi), wysyłając RemoteVoiceEnd w polu 31.
        m.bytes(VOICE_PAYLOAD)?.let { raw ->
            val sessionId = runCatching { ProtoMessage.parse(raw).int(1) }.getOrNull()
            if (sessionId != null) endActiveVoice(sessionId)
        }
        m.message(VOICE_END)?.let { v -> endActiveVoice(v.int(1)) }
        m.message(ERROR)?.let { err ->
            val rejected = err.message(2)?.message(VOICE_BEGIN)?.int(1)
            if (rejected != null) endActiveVoice(rejected)
        }
    }

    private fun takeAbandoned(): Boolean {
        val waiting = System.nanoTime() < abandonedUntil
        abandonedUntil = Long.MIN_VALUE
        return waiting
    }

    private fun endActiveVoice(sessionId: Int) {
        val pending = _voiceRequest.value
        if (pending != null && (sessionId == pending.sessionId || sessionId == 0)) {
            _voiceRequest.compareAndSet(pending, null)
        }
        val current = activeVoice.get()
        if (current != null && (sessionId == current.sessionId || sessionId == 0)) {
            if (activeVoice.compareAndSet(current, null)) current.markEndedByTv()
        }
    }

    private fun field(m: ProtoMessage) = TvField(m.int(1), m.string(2), m.string(6))

    private fun send(body: ProtoWriter.() -> Unit) {
        try {
            writeLock.withLock { socket.getOutputStream().run { write(frame(proto(body))); flush() } }
        } catch (e: IOException) {
            shutdown(e)
            throw RemoteClosedException("Połączenie z TV zostało przerwane", e)
        }
    }

    suspend fun key(code: Int, direction: KeyDirection) {
        send(code, direction)
        lastKey = System.nanoTime() / 1_000_000
    }

    private suspend fun send(code: Int, direction: KeyDirection) = runInterruptible(Dispatchers.IO) {
        send { message(KEY) { int(1, code); int(2, direction.value) } }
    }

    /**
     * Kasuje [deletions] znaków przed kursorem i wstawia [insertion]. Klawisze i tekst idą na TV różnymi drogami i mogą się
     * wyprzedzić, więc po każdym kroku czekamy, aż TV pokaże jego skutek. Bez pola zostaje krótka przerwa.
     */
    suspend fun edit(deletions: Int, insertion: String) {
        delay(lastKey + SETTLE_MS - System.nanoTime() / 1_000_000)
        if (deletions > 0) {
            val before = _field.value
            repeat(deletions) { send(Keys.DELETE, KeyDirection.CLICK) }
            val left = before?.run { (value.characters - deletions).coerceAtLeast(0) }
            settle(before) { it.value.characters <= left!! }
        }
        if (insertion.isNotEmpty()) {
            val before = _field.value
            text(insertion)
            // Sama zmiana licznika nie wystarczy: mogła to być spóźniona odpowiedź na poprzedni krok.
            val expected = before?.run { value.characters + insertion.characters }
            settle(before) { it.value.characters >= expected!! }
        }
    }

    private suspend fun settle(before: TvField?, done: (TvField) -> Boolean) {
        if (before == null) return delay(SETTLE_MS)
        // Pole, które nie pokazuje treści, np. z limitem znaków, spowalnia pisanie tylko raz.
        echoes = withTimeoutOrNull(if (echoes) ECHO_MS else SETTLE_MS) { _field.first { it == null || done(it) } } != null || _field.value == null
    }

    private val String.characters get() = codePointCount(0, length)

    /** Dopisuje tekst w miejscu kursora. Działa tylko wtedy, gdy na TV zaznaczone jest pole. */
    private suspend fun text(value: String) = runInterruptible(Dispatchers.IO) {
        send {
            message(IME_EDIT) {
                int(1, imeCounter)
                int(2, _field.value?.counter ?: 0)
                message(3) { int(1, 1); message(2) { int(1, value.length); int(2, value.length); string(3, value) } }
            }
        }
    }

    /**
     * Otwiera na TV link aplikacji (np. YouTube, Spotify, Netflix) przez `RemoteAppLinkLaunchRequest` (pole 90),
     * bez konieczności łączenia ADB.
     */
    suspend fun openLink(url: String) = runInterruptible(Dispatchers.IO) {
        send { message(APP_LINK) { string(1, url) } }
    }

    /**
     * Rozpoczyna sesję głosową: jeśli aplikacja na TV (np. TiviMate, YouTube, Spotify) już poprosiła o mikrofon,
     * natychmiast przyjmuje tę sesję; w przeciwnym razie wysyła `KEYCODE_SEARCH` i czeka na `RemoteVoiceBegin`.
     * Zwraca `null`, jeśli TV nie obsługuje głosu lub nie odpowie w czasie [timeoutMs].
     */
    suspend fun startVoice(
        sampleRate: Int = VOICE_SAMPLE_RATE,
        timeoutMs: Long = VOICE_START_TIMEOUT_MS,
    ): VoiceSession? {
        require(sampleRate in VOICE_SAMPLE_RATES) { "Nieobsługiwana częstotliwość próbkowania: $sampleRate Hz" }
        if (!supportsVoice || activeVoice.get() != null) return null
        _voiceRequest.value?.let { pending ->
            if (pending.isFresh()) acceptVoice(pending, sampleRate)?.let { return it } else dismissVoiceRequest(pending.sessionId)
        }
        val waiting = CompletableDeferred<VoiceRequest>()
        if (!pendingVoice.compareAndSet(null, waiting)) return null
        abandonedUntil = Long.MIN_VALUE
        var session: VoiceSession? = null
        try {
            key(Keys.SEARCH, KeyDirection.CLICK)
            val request = withTimeoutOrNull(timeoutMs) { waiting.await() } ?: return null
            session = openVoiceSession(request, sampleRate, initiatedByTv = false)
            return session
        } finally {
            if (session == null) abandon(waiting)
        }
    }

    /** Nikt już nie czeka na mikrofon, a TV mogło albo dopiero może odpowiedzieć na szukanie. */
    @OptIn(ExperimentalCoroutinesApi::class)
    private fun abandon(waiting: CompletableDeferred<VoiceRequest>) {
        abandonedUntil = System.nanoTime() + ABANDONED_NANOS
        if (pendingVoice.compareAndSet(waiting, null)) return
        // Odpowiedź już przyszła.
        abandonedUntil = Long.MIN_VALUE
        waiting.invokeOnCompletion { error -> if (error == null) endVoiceLater(waiting.getCompleted().sessionId) }
    }

    internal fun endVoiceLater(sessionId: Int) {
        thread(name = "wifi-voice-end", isDaemon = true) {
            try {
                endVoice(sessionId)
            } catch (_: IOException) {
            }
        }
    }

    /**
     * Przyjmuje prośbę o mikrofon wysłaną samoczynnie przez aplikację na TV (np. Szukaj w TiviMate, YouTube, Spotify).
     * Zwraca `null`, jeśli prośba wygasła albo trwa już inna sesja głosowa.
     */
    suspend fun acceptVoice(
        request: VoiceRequest,
        sampleRate: Int = VOICE_SAMPLE_RATE,
    ): VoiceSession? {
        require(sampleRate in VOICE_SAMPLE_RATES) { "Nieobsługiwana częstotliwość próbkowania: $sampleRate Hz" }
        if (!supportsVoice || request.sessionId <= 0 || activeVoice.get() != null) return null
        if (!_voiceRequest.compareAndSet(request, null)) return null
        return openVoiceSession(request, sampleRate, initiatedByTv = true)
    }

    /**
     * Ukrywa nieprzyjętą prośbę o mikrofon lokalnie na telefonie, NIE zamykając sesji na TV
     * (dzięki czemu fizyczny pilot z mikrofonem może nadal bez przeszkód nagrywać).
     */
    fun dismissVoiceRequest(sessionId: Int) {
        val pending = _voiceRequest.value ?: return
        if (pending.sessionId == sessionId) _voiceRequest.compareAndSet(pending, null)
    }

    private suspend fun openVoiceSession(
        request: VoiceRequest,
        sampleRate: Int,
        initiatedByTv: Boolean,
    ): VoiceSession? {
        val session = VoiceSession(request.sessionId, sampleRate, voiceChunkSize(sampleRate), this, request.packages, initiatedByTv)
        if (!activeVoice.compareAndSet(null, session)) return null
        return try {
            runInterruptible(Dispatchers.IO) {
                send {
                    message(VOICE_BEGIN) {
                        int(1, request.sessionId)
                        int(10, sampleRate)
                        int(11, VOICE_CHANNEL_MONO)
                        int(12, VOICE_ENCODING_PCM_16BIT)
                    }
                }
            }
            session
        } catch (e: Throwable) {
            if (activeVoice.compareAndSet(session, null)) session.markEndedByTv()
            throw e
        }
    }

    internal fun clearActiveVoice(session: VoiceSession) {
        activeVoice.compareAndSet(session, null)
    }

    internal suspend fun sendVoicePayload(chunk: ByteArray) = runInterruptible(Dispatchers.IO) {
        sendVoicePayloadBlocking(chunk)
    }

    /** Pole 31 od klienta to surowe bajty PCM (bez zagnieżdżonej wiadomości z session_id). */
    internal fun sendVoicePayloadBlocking(chunk: ByteArray) {
        send { bytes(VOICE_PAYLOAD, chunk) }
    }

    internal fun endVoice(sessionId: Int) {
        send { message(VOICE_END) { int(1, sessionId) } }
    }

    private fun shutdown(cause: Throwable?) {
        if (!closeSignal.complete(cause)) return
        val closed = cause ?: RemoteClosedException("Połączenie zamknięte")
        started.completeExceptionally(closed)
        pendingVoice.getAndSet(null)?.completeExceptionally(closed)
        _voiceRequest.value = null
        activeVoice.getAndSet(null)?.markEndedByTv()
        runCatching { socket.close() }
    }

    override fun close() = shutdown(null)

    companion object {
        const val PORT = 6466
        const val VOICE_SAMPLE_RATE = 16_000
        const val VOICE_FALLBACK_SAMPLE_RATE = 8_000
        val VOICE_SAMPLE_RATES = setOf(8_000, 12_000, 16_000, 24_000, 48_000)
        const val VOICE_CHUNK_MS = 100
        const val VOICE_MAX_CHUNK = 20 * 1024
        private const val VOICE_CHANNEL_MONO = 16
        private const val VOICE_ENCODING_PCM_16BIT = 2
        private const val VOICE_START_TIMEOUT_MS = 4_000L
        private const val ABANDONED_NANOS = 10_000_000_000L

        /** Klawisze, które usługa Google TV naprawdę wciska. Pozostałe pomija bez słowa. */
        val KEYS: Set<Int> = setOf(
            Keys.HOME, Keys.BACK, Keys.UP, Keys.DOWN, Keys.LEFT, Keys.RIGHT, Keys.OK, Keys.MENU, Keys.ENTER, Keys.DELETE, Keys.POWER,
            Keys.VOLUME_UP, Keys.VOLUME_DOWN, Keys.MUTE, Keys.PLAY_PAUSE, Keys.STOP, Keys.NEXT, Keys.PREVIOUS, Keys.REWIND, Keys.FAST_FORWARD,
            Keys.CHANNEL_UP, Keys.CHANNEL_DOWN, Keys.GUIDE, Keys.SEARCH,
        )

        /** TV odzywa się co 5 s. Trzy opuszczone pytania oznaczają zerwane połączenie. */
        private const val SILENCE_MS = 16_000
        private const val START_MS = 15_000L

        /** Tyle po klawiszu TV potrzebuje, żeby np. przejść do innego pola. */
        private const val SETTLE_MS = 200L
        private const val ECHO_MS = 2_000L

        // Odpowiedzi na pytania, klawisze, tekst, głos, zasilanie, głośność i linki do aplikacji.
        private const val FEATURE_VOICE = 8
        private const val FEATURE_APP_LINK = 512
        private const val FEATURES = 1 or 2 or 4 or FEATURE_VOICE or 32 or 64 or FEATURE_APP_LINK
        private const val CONFIGURE = 1
        private const val SET_ACTIVE = 2
        private const val ERROR = 3
        private const val PING = 8
        private const val PONG = 9
        private const val KEY = 10
        private const val IME_STATE = 20
        private const val IME_EDIT = 21
        private const val IME_SHOW = 22
        private const val VOICE_BEGIN = 30
        private const val VOICE_PAYLOAD = 31
        private const val VOICE_END = 32
        private const val START = 40
        private const val VOLUME = 50
        private const val APP_LINK = 90

        /**
         * @param pin wynik [WifiPairing.finish] dla tego TV
         * @throws RemoteNotPairedException gdy trzeba sparować ponownie
         */
        suspend fun connect(host: String, key: AdbKey, pin: String, newSocket: () -> Socket = ::Socket, port: Int = PORT): WifiRemote {
            val address = runInterruptible(Dispatchers.IO) { LanGuard.resolve(host) }
            val plain = newSocket()
            val remote = cancellableIo(plain) {
                try {
                    val tls = openTls(plain, InetSocketAddress(address, port), key, pin)
                    tls.soTimeout = SILENCE_MS
                    WifiRemote(tls, tls.inputStream.buffered())
                } catch (e: SSLException) {
                    throw refusal(e)
                }
            }
            thread(name = "wifi-remote", isDaemon = true) { remote.readLoop() }
            try {
                // Pytania „czy jesteś” podtrzymują połączenie także wtedy, gdy usługa pilota na TV się zacięła.
                withTimeoutOrNull(START_MS) { remote.started.await() } ?: throw RemoteClosedException("Usługa pilota na TV nie odpowiada")
            } catch (e: Throwable) {
                remote.close()
                // W TLS 1.3 odrzucenie certyfikatu telefonu widać dopiero przy pierwszym odczycie.
                throw when (e) {
                    is SSLException -> refusal(e)
                    is EOFException -> RemoteClosedException("TV zamknęło połączenie", e)
                    else -> e
                }
            }
            return remote
        }

        /**
         * Obcy telefon dostaje od TV alarm TLS. Samo zerwane połączenie znaczy co innego: usługa pilota właśnie się restartuje,
         * co robi po każdym sparowaniu.
         */
        private fun refusal(e: SSLException): RemoteException {
            val causes = generateSequence<Throwable>(e) { it.cause }.take(8).toList()
            val refused = causes.any { it is CertificateException || it.message.orEmpty().contains("alert", ignoreCase = true) }
            return if (refused) RemoteNotPairedException(e) else RemoteClosedException("TV zamknęło połączenie", e)
        }
    }
}
