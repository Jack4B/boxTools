package io.github.jack4b.leelboxpilot.tools

import io.github.jack4b.leelboxpilot.adb.AdbConnection
import io.github.jack4b.leelboxpilot.adb.AdbKey
import io.github.jack4b.leelboxpilot.adb.AdbTls
import io.github.jack4b.leelboxpilot.adb.shell
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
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
    suspend fun connect() = AdbConnection.connect(target!!.substringBefore(':'), target.substringAfter(':').toInt(), key, tls, "test")
    runBlocking {
        connect().use { c ->
            // Zawieszony test bez tego blokowałby wszystko do limitu całego zadania i nie zostawiał śladu.
            val watchdog = launch(Dispatchers.IO) {
                delay(LIMIT_MS)
                println("Test stoi. Wątki:\n" + Thread.getAllStackTraces().filter { (_, frames) -> frames.any { "leelboxpilot" in it.className } }.map { (t, frames) -> "${t.name}\n  ${frames.joinToString("\n  ")}" }.joinToString("\n"))
                runCatching { connect().use { println(it.shell("dumpsys window | grep -E 'mCurrentFocus|mFocusedApp'; dumpsys activity activities | grep -E 'ResumedActivity'; logcat -d -t 3000 | grep -vE ' [VD] ' | tail -n 150").stdout) } }.onFailure { println("Bez diagnostyki: $it") }
                c.close()
                error("Test przekroczył ${LIMIT_MS / 1000} s, szczegóły w wyjściu testu")
            }
            block(c)
            watchdog.cancel()
        }
    }
}

private const val LIMIT_MS = 240_000L

/** Zgoda na debugowanie z innego testu potrafi wrócić i zasłonić ekran, a klawisz Home przy niej nie działa. */
suspend fun closeDebuggingPrompt(c: AdbConnection) {
    if ("UsbDebuggingActivity" in c.shell("dumpsys window | grep mCurrentFocus").stdout) c.shell("input keyevent 4")
}

/** Aplikacja `:tv-probe` na TV, która loguje treść pola i zdarzenia wejścia. */
class Probe(val connection: AdbConnection) {
    private val c = connection
    private var start = ""

    suspend fun open(button: Boolean = false, media: Boolean = false) {
        mark()
        c.shell("input keyevent 224; am start -W --activity-clear-task -n com.example.probe/.Main --ez button $button --ez media $media", 60_000)
        // Na emulatorze bez KVM okno pojawia się długo po `am start`.
        var checks = 0
        while ("com.example.probe" !in c.shell("dumpsys window | grep mCurrentFocus").stdout && checks++ < 120) { closeDebuggingPrompt(c); delay(500) }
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
