package io.github.jack4b.leelboxpilot.adb

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import java.io.DataInputStream
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.GeneralSecurityException
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** Parowanie „Debugowanie bezprzewodowe → Paruj za pomocą kodu”. */
object AdbPairing {
    private const val TIMEOUT_MS = 15_000
    private const val VERSION: Byte = 1
    private const val TYPE_SPAKE2: Byte = 0
    private const val TYPE_PEER_INFO: Byte = 1
    private const val PEER_INFO_SIZE = 8192
    private const val PEER_RSA_KEY: Byte = 0

    /** @return identyfikator przystawki (GUID) używany w nazwie usługi mDNS */
    suspend fun pair(
        host: String,
        port: Int,
        code: String,
        key: AdbKey,
        tls: AdbTls,
        keyName: String,
        newSocket: () -> Socket = ::Socket,
    ): String {
        require(code.length == 6 && code.all { it in '0'..'9' }) { "Kod parowania ma 6 cyfr" }
        val address = LanGuard.resolve(host)
        return runInterruptible(Dispatchers.IO) {
            newSocket().use { socket ->
                socket.connect(InetSocketAddress(address, port), 5_000)
                socket.soTimeout = TIMEOUT_MS
                val info = byteArrayOf(PEER_RSA_KEY) + key.androidPublicKey(keyName).encodeToByteArray() + 0
                val peer = exchange(tls.upgrade(socket, key), Spake2.Role.CLIENT, code, info)
                peer.copyOfRange(1, peer.size).takeWhile { it != 0.toByte() }.toByteArray().decodeToString()
            }
        }
    }

    /** Wspólna dla obu stron, dzięki czemu test może zagrać rolę przystawki. */
    internal fun exchange(session: AdbTls.Session, role: Spake2.Role, code: String, info: ByteArray): ByteArray {
        val input = DataInputStream(session.socket.inputStream)
        val output = session.socket.outputStream
        fun send(type: Byte, payload: ByteArray) {
            output.write(ByteBuffer.allocate(6 + payload.size).put(VERSION).put(type).putInt(payload.size).put(payload).array())
            output.flush()
        }
        fun receive(type: Byte): ByteArray {
            val header = ByteArray(6).also(input::readFully)
            val size = ByteBuffer.wrap(header, 2, 4).int
            if (header[0] != VERSION || header[1] != type || size !in 1..PEER_INFO_SIZE * 2) {
                throw AdbPairingException("Nieprawidłowy pakiet parowania")
            }
            return ByteArray(size).also(input::readFully)
        }
        try {
            val spake = Spake2(role, code.encodeToByteArray() + session.exportKey())
            send(TYPE_SPAKE2, spake.message)
            val cipherKey = hkdf(spake.process(receive(TYPE_SPAKE2)))
            send(TYPE_PEER_INFO, crypt(Cipher.ENCRYPT_MODE, cipherKey, info.copyOf(PEER_INFO_SIZE)))
            val peer = crypt(Cipher.DECRYPT_MODE, cipherKey, receive(TYPE_PEER_INFO))
            if (peer.size != PEER_INFO_SIZE) throw AdbPairingException("Nieprawidłowy pakiet parowania")
            return peer
        } catch (e: AdbPairingException) {
            throw e
        } catch (e: GeneralSecurityException) {
            throw AdbPairingException("Błędny kod parowania", e)
        } catch (e: IOException) {
            // Przy złym kodzie przystawka po prostu zamyka połączenie.
            throw AdbPairingException("Przystawka odrzuciła parowanie", e)
        }
    }

    private fun hkdf(material: ByteArray): SecretKeySpec {
        fun hmac(key: ByteArray, data: ByteArray) = Mac.getInstance("HmacSHA256").run {
            init(SecretKeySpec(key, algorithm))
            doFinal(data)
        }
        val prk = hmac(ByteArray(32), material)
        return SecretKeySpec(hmac(prk, "adb pairing_auth aes-128-gcm key".encodeToByteArray() + 1), 0, 16, "AES")
    }

    /** Każdy klucz szyfruje dokładnie jedną wiadomość w każdą stronę, więc licznik nonce to zawsze 0. */
    private fun crypt(mode: Int, key: SecretKeySpec, data: ByteArray): ByteArray =
        Cipher.getInstance("AES/GCM/NoPadding").run {
            init(mode, key, GCMParameterSpec(128, ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN).array()))
            doFinal(data)
        }
}
