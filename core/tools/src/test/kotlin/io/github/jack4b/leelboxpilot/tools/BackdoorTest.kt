package io.github.jack4b.leelboxpilot.tools

import io.github.jack4b.leelboxpilot.adb.AdbConnection
import io.github.jack4b.leelboxpilot.adb.AdbKey
import io.github.jack4b.leelboxpilot.adb.AdbTls
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BackdoorTest {
    /** Suma pliku z prawdziwego Leelboxa L1. */
    private val leelbox = "7316469fd5b9fa633d9474a14b72716b9ceb4bbf656725ab79409da608eda2be"

    private fun on(tv: FakeTv, block: suspend (AdbConnection) -> Unit) = tv.use {
        runBlocking { AdbConnection.connect("127.0.0.1", tv.adbd.port, AdbKey.generate(), AdbTls({ error("bez TLS") }) { _, _, _ -> error("bez TLS") }, "test").use { block(it) } }
    }

    @Test fun `znany plik jest rozpoznany zatrzymany i mozna go przywrocic`() {
        val tv = FakeTv().apply { backdoor = "com.oemservice" to leelbox }
        on(tv) { c ->
            val found = Backdoor.quick(c).single()
            assertEquals(Backdoor.State.ACTIVE, found.state)
            assertEquals("com.oemservice 1.2.1", found.sample)
            assertTrue(found.isRunning)
            assertEquals(Backdoor.State.REMOVED, Backdoor.secure(c, found.packageName))
            Backdoor.quick(c).single().let { assertEquals(Backdoor.State.REMOVED, it.state); assertFalse(it.isRunning) }
            assertEquals(Backdoor.State.ACTIVE, Backdoor.restore(c, found.packageName))
        }
    }

    @Test fun `ten sam plik pod niewinna nazwa znajduje pelne sprawdzenie`() {
        on(FakeTv().apply { backdoor = "com.niewinna.nazwa" to leelbox }) { c ->
            assertTrue(Backdoor.quick(c).isEmpty())
            val scan = Backdoor.scan(c)
            assertEquals("com.niewinna.nazwa", scan.findings.single().packageName)
            assertTrue(scan.checked > 50 && scan.unreadable.isEmpty())
        }
    }

    @Test fun `sama nazwa to tylko podejrzenie`() {
        on(FakeTv().apply { backdoor = "com.oemservice" to "a".repeat(64) }) { c -> assertNull(Backdoor.quick(c).single().sample) }
    }

    @Test fun `czysty box`() = on(FakeTv()) { c -> assertTrue(Backdoor.scan(c).findings.isEmpty()) }

    @Test fun `przywracanie kopii nie wlacza backdoora`() {
        val app = InstalledApp("com.oemservice", 1, "/system/a.apk", isSystem = true, isEnabled = true)
        val other = app.copy(packageName = "com.android.egg")
        val snapshot = Snapshot(createdAt = 0, device = "", fingerprint = "", packages = listOf(app, other))
        assertEquals(listOf("com.android.egg"), snapshot.restorePlan(listOf(app, other).map { it.copy(isEnabled = false) }).map { it.packageName })
        assertFalse("com.oemservice" in RescueScript.shell(snapshot) || "com.oemservice" in RescueScript.batch(snapshot))
    }

    @Test fun `stan Play Protect`() {
        assertTrue(Backdoor.isVerifierOff("1\n-1") && Backdoor.isVerifierOff("0\nnull"))
        assertFalse(Backdoor.isVerifierOff("null\nnull") || Backdoor.isVerifierOff("1\n1"))
    }

    @Test fun `lista sum jest poprawna`() {
        assertTrue(Backdoor.KNOWN.size > 100 && Backdoor.KNOWN.keys.all { Regex("[0-9a-f]{64}").matches(it) })
    }
}
