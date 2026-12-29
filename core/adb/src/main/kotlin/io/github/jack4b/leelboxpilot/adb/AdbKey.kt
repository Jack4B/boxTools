package io.github.jack4b.leelboxpilot.adb

import java.math.BigInteger
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.interfaces.RSAPrivateCrtKey
import java.security.interfaces.RSAPrivateKey
import java.security.interfaces.RSAPublicKey
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.RSAKeyGenParameterSpec
import java.security.spec.RSAPublicKeySpec
import java.util.Base64

/** Klucz RSA 2048, którym telefon przedstawia się przystawce. */
class AdbKey internal constructor(val privateKey: RSAPrivateKey) {

    val publicKey: RSAPublicKey = KeyFactory.getInstance("RSA")
        .generatePublic(RSAPublicKeySpec(privateKey.modulus, publicExponent(privateKey))) as RSAPublicKey

    /** Certyfikat self-signed do TLS. Przystawka porównuje tylko zawarty w nim klucz publiczny. */
    val certificate: X509Certificate by lazy { SelfSignedCertificate.create(this) }

    /** Postać do zaszyfrowania i zapisania. */
    fun encoded(): ByteArray = privateKey.encoded

    /** Podpis tokenu AUTH. Token jest już skrótem SHA-1, więc dokładamy tylko jego DigestInfo. */
    fun sign(token: ByteArray): ByteArray {
        if (token.size != 20) throw AdbProtocolException("Nieprawidłowy token AUTH")
        return Signature.getInstance("NONEwithRSA").run {
            initSign(privateKey)
            update(SHA1_DIGEST_INFO)
            update(token)
            sign()
        }
    }

    /** Klucz publiczny w formacie Androida: struktura z mincrypt w base64 i nazwa. */
    fun androidPublicKey(name: String): String =
        Base64.getEncoder().encodeToString(encodeAndroidPublicKey(publicKey)) + " " + name

    /** Odcisk w formacie znanym z okna zgody na TV (MD5 z dwukropkami). */
    fun fingerprint(): String = MessageDigest.getInstance("MD5")
        .digest(encodeAndroidPublicKey(publicKey))
        .joinToString(":") { "%02X".format(it) }

    companion object {
        private const val WORDS = 64
        private const val BYTES = WORDS * 4

        private val SHA1_DIGEST_INFO = byteArrayOf(
            0x30, 0x21, 0x30, 0x09, 0x06, 0x05, 0x2b, 0x0e, 0x03, 0x02, 0x1a, 0x05, 0x00, 0x04, 0x14,
        )

        fun generate(): AdbKey {
            val pair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
            return decode(pair.private.encoded)
        }

        fun decode(pkcs8: ByteArray): AdbKey {
            val key = KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(pkcs8))
            require(key is RSAPrivateKey && key.modulus.bitLength() == 2048) { "Oczekiwano klucza RSA 2048" }
            return AdbKey(key)
        }

        /**
         * Android 12 i starsze odczytują klucz bez wykładnika publicznego. Wszystkie nasze klucze mają 65537,
         * a próba na jednej liczbie pokazuje, czy na pewno pasuje do klucza prywatnego.
         */
        private fun publicExponent(key: RSAPrivateKey): BigInteger {
            if (key is RSAPrivateCrtKey) return key.publicExponent
            val exponent = RSAKeyGenParameterSpec.F4
            val probe = BigInteger.valueOf(2)
            require(probe.modPow(key.privateExponent, key.modulus).modPow(exponent, key.modulus) == probe) { "Nieznany wykładnik klucza RSA" }
            return exponent
        }

        internal fun encodeAndroidPublicKey(key: RSAPublicKey): ByteArray {
            val word = BigInteger.ONE.shiftLeft(32)
            val n0inv = key.modulus.mod(word).modInverse(word).negate().mod(word)
            val rr = BigInteger.ONE.shiftLeft(BYTES * 8 * 2).mod(key.modulus)
            return ByteBuffer.allocate(4 + 4 + BYTES + BYTES + 4).order(ByteOrder.LITTLE_ENDIAN)
                .putInt(WORDS)
                .putInt(n0inv.toInt())
                .put(littleEndian(key.modulus, BYTES))
                .put(littleEndian(rr, BYTES))
                .putInt(key.publicExponent.toInt())
                .array()
        }
    }
}

internal fun littleEndian(value: BigInteger, size: Int): ByteArray {
    val big = value.toByteArray()
    return ByteArray(size) { i -> if (i < big.size) big[big.size - 1 - i] else 0 }
}

/** Minimalny zapis DER: tyle, ile potrzeba na certyfikat X.509 v3. */
private object SelfSignedCertificate {

    fun create(key: AdbKey): X509Certificate {
        val algorithm = seq(oid(0x2a, 0x86, 0x48, 0x86, 0xf7, 0x0d, 0x01, 0x01, 0x0b), byteArrayOf(5, 0))
        // Usługa pilota na TV trzyma jeden certyfikat na nazwę, więc drugi telefon usunąłby parowanie pierwszego.
        val id = MessageDigest.getInstance("SHA-256").digest(key.publicKey.encoded).take(4).joinToString("") { "%02x".format(it) }
        // TV rozpoznaje telefon po całym certyfikacie. Dawna nazwa aplikacji zostaje, bo zmiana wymusiłaby ponowne parowanie.
        val name = seq(tlv(0x31, seq(oid(0x55, 0x04, 0x03), tlv(0x0c, "Leelbox Pilot $id".encodeToByteArray()))))
        val basicConstraints = seq(
            oid(0x55, 0x1d, 0x13), tlv(0x01, byteArrayOf(-1)), tlv(0x04, seq(tlv(0x01, byteArrayOf(-1)))),
        )
        val tbs = seq(
            tlv(0xa0, tlv(0x02, byteArrayOf(2))),
            tlv(0x02, byteArrayOf(1)),
            algorithm,
            name,
            seq(tlv(0x17, "200101000000Z".encodeToByteArray()), tlv(0x17, "491231235959Z".encodeToByteArray())),
            name,
            key.publicKey.encoded,
            tlv(0xa3, seq(basicConstraints)),
        )
        val signature = Signature.getInstance("SHA256withRSA").run {
            initSign(key.privateKey)
            update(tbs)
            sign()
        }
        val der = seq(tbs, algorithm, tlv(0x03, byteArrayOf(0) + signature))
        return CertificateFactory.getInstance("X.509").generateCertificate(der.inputStream()) as X509Certificate
    }

    private fun seq(vararg parts: ByteArray) = tlv(0x30, parts.fold(ByteArray(0), ByteArray::plus))

    private fun oid(vararg bytes: Int) = tlv(0x06, ByteArray(bytes.size) { bytes[it].toByte() })

    private fun tlv(tag: Int, value: ByteArray): ByteArray {
        val length = when {
            value.size < 0x80 -> byteArrayOf(value.size.toByte())
            value.size < 0x100 -> byteArrayOf(0x81.toByte(), value.size.toByte())
            else -> byteArrayOf(0x82.toByte(), (value.size shr 8).toByte(), value.size.toByte())
        }
        return byteArrayOf(tag.toByte()) + length + value
    }
}
