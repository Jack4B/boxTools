package io.github.jack4b.leelboxpilot.adb

import java.math.BigInteger
import java.security.MessageDigest
import java.security.SecureRandom

/**
 * SPAKE2 na krzywej Ed25519, zgodny z BoringSSL (`SPAKE2_CTX`), którego używa parowanie ADB.
 *
 * BigInteger nie działa w stałym czasie. Tutaj to dopuszczalne: hasło zawiera jednorazowy klucz
 * sesji TLS, a wymiana odbywa się raz, na żądanie użytkownika.
 */
internal class Spake2(private val role: Role, password: ByteArray, random: SecureRandom = SecureRandom()) {
    enum class Role { CLIENT, SERVER }

    private val passwordHash = sha512(password)
    private val passwordScalar: BigInteger
    private val privateKey: BigInteger

    /** Wiadomość do wysłania drugiej stronie. */
    val message: ByteArray

    init {
        // Wielokrotność rzędu grupy zeruje trzy najniższe bity, tak jak robi to BoringSSL.
        var scalar = fromLittleEndian(passwordHash).mod(Ed25519.L)
        for (bit in 0..2) if (scalar.testBit(bit)) scalar += Ed25519.L.shiftLeft(bit)
        passwordScalar = scalar

        val seed = ByteArray(64).also(random::nextBytes)
        privateKey = fromLittleEndian(seed).mod(Ed25519.L).shiftLeft(3)
        message = (Ed25519.BASE * privateKey + mask(role) * passwordScalar).encode()
    }

    /** Zwraca 64 bajty wspólnego klucza albo rzuca wyjątek, gdy punkt nie leży na krzywej. */
    fun process(theirs: ByteArray): ByteArray {
        val other = if (role == Role.CLIENT) Role.SERVER else Role.CLIENT
        val point = Ed25519.decode(theirs) ?: throw AdbPairingException("Nieprawidłowa odpowiedź przy parowaniu")
        val shared = ((point + (mask(other) * passwordScalar).negate()) * privateKey).encode()
        val transcript = MessageDigest.getInstance("SHA-512")
        fun add(data: ByteArray) {
            transcript.update(littleEndian(BigInteger.valueOf(data.size.toLong()), 8))
            transcript.update(data)
        }
        add(CLIENT_NAME)
        add(SERVER_NAME)
        add(if (role == Role.CLIENT) message else theirs)
        add(if (role == Role.CLIENT) theirs else message)
        add(shared)
        add(passwordHash)
        return transcript.digest()
    }

    companion object {
        // Nazwy z końcowym bajtem zerowym, jak w pairing_auth.cpp.
        private val CLIENT_NAME = "adb pair client\u0000".encodeToByteArray()
        private val SERVER_NAME = "adb pair server\u0000".encodeToByteArray()

        internal val M: Ed25519.Point by lazy { generatePoint("edwards25519 point generation seed (M)") }
        internal val N: Ed25519.Point by lazy { generatePoint("edwards25519 point generation seed (N)") }

        private fun mask(role: Role) = if (role == Role.CLIENT) M else N

        /** Punkty bez znanego logarytmu: kolejne skróty SHA-256 ziarna, aż trafi się punkt krzywej. */
        private fun generatePoint(seed: String): Ed25519.Point {
            val sha = MessageDigest.getInstance("SHA-256")
            var candidate = sha.digest(seed.encodeToByteArray())
            while (true) {
                Ed25519.decode(candidate)?.let { return it }
                candidate = sha.digest(candidate)
            }
        }

        private fun sha512(data: ByteArray) = MessageDigest.getInstance("SHA-512").digest(data)
        private fun fromLittleEndian(data: ByteArray) = BigInteger(1, data.reversedArray())
    }
}

/** Arytmetyka punktów Ed25519 we współrzędnych rozszerzonych. */
internal object Ed25519 {
    private val P = BigInteger.ONE.shiftLeft(255) - BigInteger.valueOf(19)
    val L: BigInteger = BigInteger.ONE.shiftLeft(252) + BigInteger("27742317777372353535851937790883648493")
    private val D = (BigInteger.valueOf(-121665) * BigInteger.valueOf(121666).modInverse(P)).mod(P)
    private val D2 = D.shiftLeft(1).mod(P)
    private val SQRT_M1 = BigInteger.valueOf(2).modPow((P - BigInteger.ONE).shiftRight(2), P)

    private val IDENTITY = Point(BigInteger.ZERO, BigInteger.ONE, BigInteger.ONE, BigInteger.ZERO)
    val BASE: Point = run {
        val y = (BigInteger.valueOf(4) * BigInteger.valueOf(5).modInverse(P)).mod(P)
        decode(littleEndian(y, 32))!!
    }

    class Point(val x: BigInteger, val y: BigInteger, val z: BigInteger, val t: BigInteger) {
        operator fun plus(o: Point): Point {
            val a = ((y - x) * (o.y - o.x)).mod(P)
            val b = ((y + x) * (o.y + o.x)).mod(P)
            val c = (t * D2 * o.t).mod(P)
            val d = (z.shiftLeft(1) * o.z).mod(P)
            val e = b - a
            val f = d - c
            val g = d + c
            val h = b + a
            return Point((e * f).mod(P), (g * h).mod(P), (f * g).mod(P), (e * h).mod(P))
        }

        operator fun times(scalar: BigInteger): Point {
            var result = IDENTITY
            for (i in scalar.bitLength() - 1 downTo 0) {
                result += result
                if (scalar.testBit(i)) result += this
            }
            return result
        }

        fun negate() = Point(P - x, y, z, P - t)

        fun encode(): ByteArray {
            val inverse = z.modInverse(P)
            val affineX = (x * inverse).mod(P)
            val out = littleEndian((y * inverse).mod(P), 32)
            if (affineX.testBit(0)) out[31] = (out[31].toInt() or 0x80).toByte()
            return out
        }
    }

    fun decode(encoded: ByteArray): Point? {
        if (encoded.size != 32) return null
        val sign = encoded[31].toInt() and 0x80 != 0
        val bytes = encoded.reversedArray().also { it[0] = (it[0].toInt() and 0x7f).toByte() }
        val y = BigInteger(1, bytes).mod(P)
        val y2 = (y * y).mod(P)
        val xx = ((y2 - BigInteger.ONE) * (D * y2 + BigInteger.ONE).modInverse(P)).mod(P)
        var x = xx.modPow((P + BigInteger.valueOf(3)).shiftRight(3), P)
        if ((x * x - xx).mod(P).signum() != 0) x = (x * SQRT_M1).mod(P)
        if ((x * x - xx).mod(P).signum() != 0) return null
        if (x.testBit(0) != sign) x = (P - x).mod(P)
        return Point(x, y, BigInteger.ONE, (x * y).mod(P))
    }
}
