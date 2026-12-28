package io.github.jack4b.leelboxpilot.adb

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import kotlin.random.Random

class AdbConnectionTest {
    private suspend fun connect(device: FakeAdbd, onApproval: () -> Unit = {}) =
        AdbConnection.connect("127.0.0.1", device.port, testKey, testTls, "test", onApproval)

    private fun withDevice(device: FakeAdbd = FakeAdbd(), block: suspend (FakeAdbd, AdbConnection) -> Unit) = device.use {
        runBlocking { withTimeout(20_000) { connect(it).use { c -> block(it, c) } } }
    }

    @Test fun `znany klucz laczy bez pytania`() {
        var asked = false
        FakeAdbd(FakeAdbd.Auth.KNOWN).use { device ->
            runBlocking {
                connect(device) { asked = true }.use {
                    assertEquals("Fake", it.properties["ro.product.model"])
                    assertTrue("shell_v2" in it.features)
                    assertFalse(it.isTls)
                }
            }
        }
        assertFalse(asked)
    }

    @Test fun `nowy klucz pyta o zgode`() {
        var asked = false
        FakeAdbd(FakeAdbd.Auth.APPROVE).use { runBlocking { connect(it) { asked = true }.close() } }
        assertTrue(asked)
    }

    @Test fun `odmowa zgody daje czytelny blad`() {
        val e = assertThrows(AdbAuthException::class.java) { FakeAdbd(FakeAdbd.Auth.REJECT).use { runBlocking { connect(it) } } }
        assertEquals(AdbAuthException.Reason.NOT_APPROVED, e.reason)
    }

    @Test fun `TLS dziala i rozpoznaje brak parowania`() {
        withDevice(FakeAdbd(FakeAdbd.Auth.TLS)) { _, c ->
            assertTrue(c.isTls)
            assertEquals("echo:id", c.shell("id").stdout)
        }
        val e = assertThrows(AdbAuthException::class.java) { FakeAdbd(FakeAdbd.Auth.TLS_UNKNOWN).use { runBlocking { connect(it) } } }
        assertEquals(AdbAuthException.Reason.NOT_PAIRED, e.reason)
    }

    @Test fun `shell rozdziela wyjscie blad i kod`() = withDevice(
        FakeAdbd(shell = { ShellResult(3, "zażółć ".repeat(500), "gęślą") }),
    ) { _, c ->
        val r = c.shell("x")
        assertEquals(3, r.exitCode)
        assertEquals("zażółć ".repeat(500), r.stdout)
        assertEquals("gęślą", r.stderr)
    }

    @Test fun `rownolegle polecenia sie nie mieszaja`() = withDevice { _, c ->
        val results = (1..40).map { i -> async(c, i) }
        results.forEachIndexed { i, r -> assertEquals("echo:cmd${i + 1}", r) }
    }

    private suspend fun async(c: AdbConnection, i: Int): String = kotlinx.coroutines.coroutineScope {
        listOf(async(Dispatchers.IO) { c.shell("cmd$i").stdout }, async(Dispatchers.IO) { c.shell("cmd$i").stdout })
            .awaitAll().also { assertEquals(it[0], it[1]) }.first()
    }

    @Test fun `odrzucona usluga i dalsza praca`() = withDevice { _, c ->
        assertThrows(AdbServiceException::class.java) { c.open("bad:x") }
        assertEquals("echo:ok", c.shell("ok").stdout)
    }

    @Test fun `plik przechodzi w obie strony bez zmian`() = withDevice { device, c ->
        val data = Random(1).nextBytes(700_001)
        val steps = mutableListOf<Long>()
        c.sync { it.push(data.inputStream(), "/sdcard/a b.bin", 1, progress = steps::add) }
        assertArrayEquals(data, device.files["/sdcard/a b.bin"])
        assertEquals(data.size.toLong(), steps.last())
        val out = ByteArrayOutputStream()
        c.sync { s ->
            assertEquals(data.size.toLong(), s.stat("/sdcard/a b.bin").size)
            assertFalse(s.stat("/brak").exists)
            assertEquals(listOf("a b.bin"), s.list("/sdcard").map { it.name })
            s.pull("/sdcard/a b.bin", out)
        }
        assertArrayEquals(data, out.toByteArray())
    }

    @Test fun `blad sync niesie komunikat przystawki`() = withDevice { device, c ->
        device.syncFailure = "No space left on device"
        val e = assertThrows(AdbSyncException::class.java) {
            runBlocking { c.sync { it.push(ByteArray(300_000).inputStream(), "/x", 1) } }
        }
        assertEquals("No space left on device", e.message)
        assertThrows(AdbSyncException::class.java) { runBlocking { c.sync { it.pull("/brak", ByteArrayOutputStream()) } } }
    }

    @Test fun `zerwanie konczy polecenia i zglasza przyczyne`() = withDevice { device, c ->
        val stream = c.open("exec:cat")
        device.dropClient()
        assertEquals(null, stream.read())
        assertTrue(c.closed.await() is java.io.IOException)
        assertThrows(AdbClosedException::class.java) { c.open("shell,v2,raw:id") }
    }

    @Test fun `timeout nie psuje polaczenia`() = withDevice(
        FakeAdbd(shell = { if (it == "slow") Thread.sleep(700); ShellResult(0, it, "") }),
    ) { _, c ->
        assertThrows(AdbTimeoutException::class.java) { runBlocking { c.shell("slow", 100) } }
        assertEquals("fast", c.shell("fast").stdout)
    }
}
