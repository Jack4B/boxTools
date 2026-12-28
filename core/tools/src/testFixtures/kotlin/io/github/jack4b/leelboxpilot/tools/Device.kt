package io.github.jack4b.leelboxpilot.tools

import io.github.jack4b.leelboxpilot.adb.AdbConnection
import io.github.jack4b.leelboxpilot.adb.AdbKey
import io.github.jack4b.leelboxpilot.adb.AdbTls
import io.github.jack4b.leelboxpilot.adb.shell
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.conscrypt.Conscrypt
import org.junit.Assume.assumeTrue
import java.io.File
import java.util.Base64
import javax.net.ssl.SSLContext

/** Emulator Androida TV wskazany przez `ADB_TEST_DEVICE`; bez zmiennej test jest pomijany. */
fun withDevice(block: suspend (AdbConnection) -> Unit) {
    val target = System.getenv("ADB_TEST_DEVICE")
    assumeTrue("brak ADB_TEST_DEVICE", target != null)
    val pem = File(System.getProperty("user.home"), ".android/adbkey").readLines().filterNot { it.startsWith("-") }.joinToString("")
    val key = AdbKey.decode(Base64.getDecoder().decode(pem))
    val tls = AdbTls({ SSLContext.getInstance("TLSv1.3", Conscrypt.newProvider()) }) { s, l, n -> Conscrypt.exportKeyingMaterial(s, l, null, n) }
    runBlocking {
        AdbConnection.connect(target!!.substringBefore(':'), target.substringAfter(':').toInt(), key, tls, "test").use { block(it) }
    }
}

/** Aplikacja `:tv-probe` na TV, która loguje treść pola i zdarzenia wejścia. */
class Probe(private val c: AdbConnection) {
    private var start = ""

    suspend fun open(button: Boolean = false) {
        mark()
        c.shell("input keyevent 224; am start -W --activity-clear-task -n com.example.probe/.Main --ez button $button", 60_000)
        // Na emulatorze bez KVM okno pojawia się długo po `am start`.
        var checks = 0
        while ("com.example.probe" !in c.shell("dumpsys window | grep mCurrentFocus").stdout && checks++ < 120) delay(500)
    }

    /** Początek nowego fragmentu dziennika. `logcat -c` na części systemów niczego nie czyści. */
    suspend fun mark() {
        start = "MARK ${System.nanoTime()}"
        c.shell("log -p i -t Probe '$start'")
    }

    suspend fun lines(condition: (List<String>) -> Boolean): List<String> {
        var lines = emptyList<String>()
        repeat(40) {
            lines = c.shell("logcat -d -v raw -s Probe:I").stdout.lines().run { drop(lastIndexOf(start) + 1) }
            if (condition(lines)) return lines
            delay(250)
        }
        return lines
    }
}
