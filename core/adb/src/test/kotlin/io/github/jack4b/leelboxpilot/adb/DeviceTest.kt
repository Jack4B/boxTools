package io.github.jack4b.leelboxpilot.adb

import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Base64
import kotlin.random.Random
import kotlin.time.Duration.Companion.seconds

/** Prawdziwe urządzenie lub emulator: `ADB_TEST_DEVICE=host:port`, klucz z `~/.android/adbkey`. */
class DeviceTest {
    private val target: String? = System.getenv("ADB_TEST_DEVICE")

    private fun withDevice(block: suspend (AdbConnection) -> Unit) {
        assumeTrue("brak ADB_TEST_DEVICE", target != null)
        val pem = File(System.getProperty("user.home"), ".android/adbkey").readLines().filterNot { it.startsWith("-") }.joinToString("")
        val key = AdbKey.decode(Base64.getDecoder().decode(pem))
        runBlocking {
            AdbConnection.connect(target!!.substringBefore(':'), target.substringAfter(':').toInt(), key, testTls, "test").use { block(it) }
        }
    }

    @Test fun `parametry i kody wyjscia`() = withDevice { c ->
        assertEquals(System.getenv("ADB_TEST_SDK") ?: "31", c.shell("getprop ro.build.version.sdk").stdout.trim())
        val r = c.shell("echo out; echo err >&2; exit 7")
        assertEquals(ShellResult(7, "out\n", "err\n"), r)
    }

    /** Nowy klucz jak w nowym telefonie: po „Zawsze zezwalaj” system nie pyta przy kolejnym połączeniu. */
    @Test fun `system pamieta zatwierdzony klucz`() = withDevice { c ->
        val key = AdbKey.generate()
        var questions = 0
        suspend fun connect(seconds: Int) = withTimeoutOrNull(seconds.seconds) {
            try {
                AdbConnection.connect(target!!.substringBefore(':'), target.substringAfter(':').toInt(), key, testTls, "nowy-telefon", { questions++ })
            } catch (_: AdbAuthException) {
                null
            }
        }
        suspend fun focus() = c.shell("dumpsys window | grep mCurrentFocus").stdout.trim()
        c.shell("wm dismiss-keyguard")
        val log = StringBuilder()
        // Układ okna zależy od wersji i urządzenia, więc próbujemy kolejnych dróg do „Zawsze zezwalaj” i „Zezwól”.
        for (approve in listOf("23 20 21 23", "23 20 22 23", "23 20 23", "20 23 20 23", "20 23 20 22 23", "61 62 61 61 62", "61 62 61 62")) {
            questions = 0
            val first = coroutineScope {
                val pending = async { connect(25) }
                val end = System.nanoTime() + 12_000_000_000
                while (pending.isActive && "UsbDebugging" !in focus() && System.nanoTime() < end) delay(500)
                if (pending.isActive) {
                    delay(1_500)
                    for (code in approve.split(' ')) {
                        c.shell("input keyevent $code")
                        delay(1_000)
                    }
                }
                pending.await()
            }
            log.appendLine("$approve: połączono=${first != null}, pytań=$questions, okno: ${focus()}")
            if (first != null) {
                assertTrue("pierwsze połączenie nowym kluczem bez pytania", questions > 0)
                first.use { assertEquals("ok", it.shell("echo ok").stdout.trim()) }
                delay(2_000)
                questions = 0
                val second = connect(15)
                second?.close()
                if (second != null && questions == 0) return@withDevice
                log.appendLine("  ponownie: połączono=${second != null}, pytań=$questions")
            }
            c.shell("input keyevent 4")
        }
        val system = c.shell("logcat -d | grep 'Error writing key' | tail -n 3").stdout
        // Emulator Androida TV 12 ma plik kluczy należący do roota, więc sam system nie może go uzupełnić.
        assumeTrue("system nie może zapisać klucza: $system", "EACCES" !in system)
        fail(log.toString() + system)
    }

    @Test fun `terminal interaktywny i Ctrl C`() = withDevice { c ->
        c.openShell(pty = true).use { s ->
            s.resize(40, 100)
            s.write("sleep 100\n".encodeToByteArray())
            Thread.sleep(1500)
            s.write(byteArrayOf(3))
            s.write("echo wynik-\$((40+2)); exit 5\n".encodeToByteArray())
            val text = StringBuilder()
            var code = -1
            while (code < 0) when (val e = s.next()) {
                is ShellSession.Event.Output -> text.append(e.data.decodeToString())
                is ShellSession.Event.Exit -> code = e.code
                null -> break
            }
            assertTrue(text.toString(), "wynik-42" in text)
            assertEquals(5, code)
        }
    }

    @Test fun `pliki z polskimi znakami`() = withDevice { c ->
        val path = "/sdcard/Download/zażółć gęślą.bin"
        val data = Random(3).nextBytes(3_000_123)
        val out = ByteArrayOutputStream()
        // TV potwierdza zapis, zanim ustawi datę. Dopiero następna odpowiedź w tej samej sesji ma ją na pewno.
        c.sync { s ->
            s.push(data.inputStream(), path, 1_700_000_000)
            val stat = s.stat(path)
            assertEquals(data.size.toLong(), stat.size)
            assertEquals(1_700_000_000, stat.modifiedSeconds)
        }
        c.sync { s ->
            assertTrue(s.list("/sdcard/Download").any { it.name == "zażółć gęślą.bin" && !it.isDirectory })
            s.pull(path, out)
        }
        assertArrayEquals(data, out.toByteArray())
        assertTrue(c.shell("rm '$path'").isSuccess)
        assertThrows(AdbSyncException::class.java) { runBlocking { c.sync { it.push(data.inputStream(), "/system/x", 1) } } }
    }

    @Test fun `uszkodzony APK daje kod bledu`() = withDevice { c ->
        val e = assertThrows(InstallException::class.java) {
            runBlocking { c.install(listOf(ApkSource("base.apk", 5000) { ByteArray(5000).inputStream() })) }
        }
        assertTrue(e.code, e.code.startsWith("INSTALL_"))
        assertTrue("base.apk" !in c.shell("ls /data/local/tmp").stdout)
    }
}
