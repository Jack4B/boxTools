package io.github.jack4b.leelboxpilot.remote

import io.github.jack4b.leelboxpilot.adb.AdbKey
import io.github.jack4b.leelboxpilot.adb.PublicAddressException
import io.github.jack4b.leelboxpilot.tools.Keys
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

private const val HOST = "127.0.0.1"

class RemoteTest {
    private val key = AdbKey.generate()

    private suspend fun FakeTvRemote.pairPhone(): String =
        WifiPairing.start(HOST, key, "Telefon", port = pairingPort).use { p -> p.finish(code!!) }

    private suspend fun until(condition: () -> Boolean) = withTimeout(5_000) { while (!condition()) delay(10) }

    @Test fun `parowanie i sterowanie`() = runBlocking {
        FakeTvRemote().use { tv ->
            val pin = tv.pairPhone()
            assertEquals("pair Telefon", tv.events.single())
            WifiRemote.connect(HOST, key, pin, port = tv.port).use { r ->
                r.key(Keys.UP, KeyDirection.DOWN)
                r.key(Keys.UP, KeyDirection.UP)
                r.field.first { it != null }
                r.text("Zażółć 🎬")
                until { tv.events.size == 4 && tv.pongs == 1 }
                assertEquals(listOf("key 19 1", "key 19 2", "text Zażółć 🎬 4/9"), tv.events.drop(1))
                assertEquals(TvVolume(15, 100, false), r.volume.value)
                assertEquals("com.example.probe", r.app.value)
                assertTrue(r.isOn.value)
                tv.dropClient()
                assertNotNull(withTimeout(5_000) { r.closed.await() })
            }
        }
    }

    @Test fun `literowka w kodzie nie konczy parowania`() = runBlocking {
        FakeTvRemote().use { tv ->
            WifiPairing.start(HOST, key, "Telefon", port = tv.pairingPort).use { p ->
                listOf("", "12345", "XYZ123", tv.code!!.dropLast(1) + "0").forEach { bad ->
                    assertThrows(bad, WrongCodeException::class.java) { runBlocking { p.finish(bad) } }
                }
                p.finish(" " + tv.code!!.lowercase())
            }
        }
        Unit
    }

    @Test fun `obcy telefon i podmieniony TV`() = runBlocking {
        FakeTvRemote().use { tv ->
            val pin = tv.pairPhone()
            assertThrows(RemoteNotPairedException::class.java) { runBlocking { WifiRemote.connect(HOST, key, "00".repeat(32), port = tv.port) } }
            tv.forgetPhones()
            assertThrows(RemoteException::class.java) { runBlocking { WifiRemote.connect(HOST, key, pin, port = tv.port) } }
        }
        Unit
    }

    @Test fun `nigdy poza siec lokalna`() {
        assertThrows(PublicAddressException::class.java) { runBlocking { WifiRemote.connect("8.8.8.8", key, "") } }
        assertThrows(PublicAddressException::class.java) { runBlocking { WifiPairing.start("8.8.8.8", key, "") } }
    }

    @Test fun `format wiadomosci`() {
        val m = ProtoMessage.parse(proto { int(1, 300); string(2, "ą"); message(3) { int(1, 1) }; int(4, -1) })
        assertEquals(300, m.int(1))
        assertEquals("ą", m.string(2))
        assertEquals(1, m.message(3)!!.int(1))
        assertEquals(-1, m.int(4))
        assertNull(m.message(9))
        listOf(byteArrayOf(0x12, 0x7f, 1), byteArrayOf(0x08), byteArrayOf(0x0b), ByteArray(12) { -1 }).forEach { broken ->
            assertThrows(RemoteProtocolException::class.java) { ProtoMessage.parse(broken) }
        }
    }

    @Test fun `raporty bluetooth`() {
        fun hex(r: HidRemote.Report?) = r!!.data.joinToString("") { "%02x".format(it) }
        assertEquals("0000520000000000", hex(HidRemote.press(Keys.UP)))
        assertEquals("0000000000000000", hex(HidRemote.release(Keys.UP)))
        assertEquals("2402", hex(HidRemote.press(Keys.BACK)))
        assertNull(HidRemote.press(Keys.HDMI_1))
        assertEquals(listOf("0200040000000000", "0000000000000000", "02001e0000000000", "0000000000000000"), HidRemote.type("A!").map(::hex))
        assertEquals(95, (' '..'~').onEach { HidRemote.type(it.toString()) }.count())
        assertEquals(listOf("017f8100", "0149ff00"), HidRemote.mouse(200, -128, 0, true).map(::hex))
    }
}
