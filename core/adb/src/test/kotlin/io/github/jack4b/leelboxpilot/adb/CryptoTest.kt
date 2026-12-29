package io.github.jack4b.leelboxpilot.adb

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigInteger
import java.net.InetAddress
import java.nio.ByteBuffer
import java.security.KeyFactory
import java.security.interfaces.RSAPrivateCrtKey
import java.security.interfaces.RSAPrivateKey
import java.security.spec.RSAPrivateKeySpec
import java.util.Base64

class CryptoTest {
    @Test fun `punkty M i N sa takie jak w BoringSSL`() {
        // Pierwsze bajty tablicy kSpakeNSmallPrecomp to współrzędna x punktu N.
        val x = littleEndian(Spake2.N.x, 32).take(12).joinToString("") { "%02x".format(it) }
        assertEquals("201bc5b343177110441e73b3", x)
    }

    @Test fun `SPAKE2 uzgadnia klucz tylko przy tym samym hasle`() {
        val a = Spake2(Spake2.Role.CLIENT, byteArrayOf(1, 2))
        val b = Spake2(Spake2.Role.SERVER, byteArrayOf(1, 2))
        val c = Spake2(Spake2.Role.SERVER, byteArrayOf(1, 3))
        assertArrayEquals(a.process(b.message), b.process(a.message))
        assertFalse(a.process(c.message).contentEquals(c.process(a.message)))
        assertThrows(AdbPairingException::class.java) { a.process(ByteArray(32) { 2 }) }
    }

    @Test fun `klucz publiczny ma uklad mincrypt`() {
        val raw = Base64.getDecoder().decode(testKey.androidPublicKey("x").substringBefore(' '))
        assertEquals(524, raw.size)
        assertEquals(64, Integer.reverseBytes(ByteBuffer.wrap(raw).int))
        assertEquals(65537, Integer.reverseBytes(ByteBuffer.wrap(raw).getInt(520)))
    }

    @Test fun `certyfikat jest poprawnie podpisany a klucz odtwarzalny`() {
        testKey.certificate.verify(testKey.publicKey)
        testKey.certificate.checkValidity()
        assertEquals(testKey.publicKey, AdbKey.decode(testKey.encoded()).publicKey)
    }

    /** Android 12 i starsze zwracają klucz bez wykładnika publicznego. */
    @Test fun `klucz w ubozszej postaci dziala tak samo`() {
        fun plain(key: AdbKey, privateExponent: BigInteger = key.privateKey.privateExponent) =
            KeyFactory.getInstance("RSA").generatePrivate(RSAPrivateKeySpec(key.privateKey.modulus, privateExponent)) as RSAPrivateKey
        assertFalse(plain(testKey) is RSAPrivateCrtKey)
        val key = AdbKey(plain(testKey))
        assertEquals(testKey.publicKey, key.publicKey)
        assertArrayEquals(testKey.sign(ByteArray(20) { 7 }), key.sign(ByteArray(20) { 7 }))
        key.certificate.verify(testKey.publicKey)
        assertThrows(IllegalArgumentException::class.java) { AdbKey(plain(testKey, testKey.privateKey.privateExponent - BigInteger.ONE)) }
    }

    @Test fun `LanGuard przepuszcza tylko siec lokalna`() {
        val local = listOf("192.168.1.40", "10.0.0.1", "172.16.0.1", "172.31.255.255", "169.254.1.1", "127.0.0.1", "fe80::1", "fd12::1", "::ffff:192.168.0.1")
        val public = listOf("8.8.8.8", "172.32.0.1", "172.15.0.1", "192.169.0.1", "100.64.0.1", "0.0.0.0", "224.0.0.251", "2001:4860:4860::8888", "::ffff:8.8.8.8", "fec0::1")
        local.forEach { assertTrue(it, LanGuard.isLocal(InetAddress.getByName(it))) }
        public.forEach { assertFalse(it, LanGuard.isLocal(InetAddress.getByName(it))) }
        assertThrows(PublicAddressException::class.java) { LanGuard.resolve("1.1.1.1") }
    }
}
