package io.github.jack4b.leelboxpilot.tools

import io.github.jack4b.leelboxpilot.adb.AdbConnection
import io.github.jack4b.leelboxpilot.adb.AdbKey
import io.github.jack4b.leelboxpilot.adb.AdbTls
import io.github.jack4b.leelboxpilot.adb.ApkSource
import io.github.jack4b.leelboxpilot.adb.shell
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BackdoorTest {
    /** Suma pliku z prawdziwego Leelboxa L1. */
    private val knownSum = "7316469fd5b9fa633d9474a14b72716b9ceb4bbf656725ab79409da608eda2be"

    private fun on(tv: FakeTv, block: suspend (AdbConnection) -> Unit) = tv.use {
        runBlocking { AdbConnection.connect("127.0.0.1", tv.adbd.port, AdbKey.generate(), AdbTls({ error("bez TLS") }) { _, _, _ -> error("bez TLS") }, "test").use { block(it) } }
    }

    @Test fun `znany plik jest rozpoznany zatrzymany i mozna go przywrocic`() {
        val tv = FakeTv().apply { backdoor = "com.oemservice" to knownSum }
        on(tv) { c ->
            val found = Backdoor.quick(c).single()
            assertEquals(Backdoor.State.ACTIVE, found.state)
            assertEquals("com.oemservice 1.2.1", found.sample)
            assertTrue(found.isRunning)
            assertEquals(Backdoor.State.DISABLED, Backdoor.secure(c, found.packageName))
            Backdoor.quick(c).single().let { assertEquals(Backdoor.State.DISABLED, it.state); assertFalse(it.isRunning) }
            assertEquals(Backdoor.State.ACTIVE, Backdoor.restore(c, found.packageName))
            // Odinstalowanie nie wystarcza, więc taki pakiet też trzeba umieć wyłączyć.
            c.shell(AppCommands.uninstallKeepingData(found.packageName))
            assertEquals(Backdoor.State.REMOVED, Backdoor.quick(c).single().state)
            assertEquals(Backdoor.State.DISABLED, Backdoor.secure(c, found.packageName))
        }
    }

    @Test fun `ten sam plik pod niewinna nazwa znajduje pelne sprawdzenie`() {
        on(FakeTv().apply { backdoor = "com.niewinna.nazwa" to knownSum }) { c ->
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

    @Test fun `polaczenia z serwerem backdoora`() {
        val header = "  sl  local_address rem_address   st tx_queue rx_queue tr tm->when retrnsmt   uid\n"
        val v4 = "   0: 3201A8C0:9C40 D2A386DB:0F2D 01 00000000:00000000 00:00000000 00000000  1000\n   1: 3201A8C0:9C41 08080808:0F2D 01 00000000\n   2: 00000000:15B3 00000000:0000 0A 00000000\n   3: 3201A8C0:9C42 D3A386DB:0F2E 06 00000000\n"
        val v6 = "   0: 0000000000000000FFFF00003201A8C0:9C43 0000000000000000FFFF0000D3A386DB:0F2F 02 00000000\n"
        assertEquals(listOf("219.134.163.210:3885", "219.134.163.211:3887"), Backdoor.parseConnections(header + v4 + header + v6))
        assertEquals(emptyList<String>(), Backdoor.parseConnections(header))
        assertNull(Backdoor.parseConnections("cat: /proc/net/tcp: Permission denied"))
    }

    @Test fun `stan Play Protect`() {
        assertTrue(Backdoor.isVerifierOff("1\n-1") && Backdoor.isVerifierOff("0\nnull"))
        assertFalse(Backdoor.isVerifierOff("null\nnull") || Backdoor.isVerifierOff("1\n1"))
    }

    @Test fun `lista sum jest poprawna`() {
        assertTrue(Backdoor.KNOWN.size > 100 && Backdoor.KNOWN.keys.all { Regex("[0-9a-f]{64}").matches(it) })
    }
}

class AppReviewTest {
    @Test fun `przeglad pokazuje tylko doinstalowane z uprawnieniami`() {
        val apps = AppReview.parse(listOf(
            "package:a.b  installer=null\npackage:c.d  installer=com.android.vending\npackage:e.f  installer=null",
            "a.b/.Klik:com.system/.X", "c.d/c.d.Sluch", "null", "Enabled Device Admins (User 0, provisioningState: 0):\n    a.b/.Admin:\n      uid=10100\n", "a.b\ncom.system", "No operations.",
        ))
        assertEquals(listOf(ReviewedApp("a.b", setOf(Power.ACCESSIBILITY, Power.ADMIN, Power.INSTALL), false), ReviewedApp("c.d", setOf(Power.NOTIFICATIONS), true)), apps)
    }
}

class BoxGuardTest {
    @Test fun `straznik na boxie dostaje liste i znika bez sladu`() {
        val tv = FakeTv()
        tv.use {
            runBlocking {
                AdbConnection.connect("127.0.0.1", tv.adbd.port, AdbKey.generate(), AdbTls({ error("bez TLS") }) { _, _, _ -> error("bez TLS") }, "test").use { c ->
                    assertEquals(BoxGuard.State(false, null), BoxGuard.state(c))
                    val apk = ByteArray(600_000)
                    BoxGuard.enable(c, ApkSource("tv-guard.apk", apk.size.toLong(), apk::inputStream), listOf("com.oemservice", "x.cpe"))
                    assertEquals("com.oemservice,x.cpe", tv.settings["global/kanapilot_guard"])
                    assertEquals("czeka na zgodę", BoxGuard.State(true, null), BoxGuard.state(c))
                    tv.settings["global/kanapilot_guard_seen"] = "1766000000"
                    assertEquals(BoxGuard.State(true, 1766000000), BoxGuard.state(c))
                    BoxGuard.disable(c)
                    assertEquals(BoxGuard.State(false, null), BoxGuard.state(c))
                    assertTrue(tv.settings.keys.none { "kanapilot" in it })
                }
            }
        }
    }
}
