package io.github.jack4b.leelboxpilot.tools

import io.github.jack4b.leelboxpilot.adb.AdbConnection
import io.github.jack4b.leelboxpilot.adb.AdbKey
import io.github.jack4b.leelboxpilot.adb.AdbTls
import kotlinx.coroutines.runBlocking
import org.conscrypt.Conscrypt
import org.junit.Assume.assumeTrue
import java.io.File
import java.util.Base64
import javax.net.ssl.SSLContext

/** Emulator Google TV 12 wskazany przez `ADB_TEST_DEVICE`; bez zmiennej test jest pomijany. */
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
