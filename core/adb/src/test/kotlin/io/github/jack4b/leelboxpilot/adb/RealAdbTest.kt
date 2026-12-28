package io.github.jack4b.leelboxpilot.adb

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket
import java.nio.file.Files
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

/** Zgodność z oficjalnym klientem Google. Wymaga zmiennej `ADB_BINARY`. */
class RealAdbTest {
    private val adb: String? = System.getenv("ADB_BINARY")

    /** Gra przystawkę wobec [client] i zwraca dane, które klient przesłał po parowaniu. */
    private fun serve(code: String, client: (port: Int) -> Unit): CompletableFuture<ByteArray> {
        val server = ServerSocket(0, 1, InetAddress.getLoopbackAddress())
        val result = CompletableFuture.supplyAsync {
            server.accept().use { socket ->
                val session = testTls.upgrade(socket, AdbKey.generate(), asServer = true)
                AdbPairing.exchange(session, Spake2.Role.SERVER, code, byteArrayOf(1) + "adb-LEELBOX-test".encodeToByteArray())
            }
        }
        server.use { client(it.localPort) }
        return result
    }

    @Test fun `nasz klient paruje sie z nasza przystawka`() {
        var guid = ""
        val info = serve("123456") { port ->
            runBlocking { guid = AdbPairing.pair("127.0.0.1", port, "123456", testKey, testTls, "telefon") }
        }.get(10, TimeUnit.SECONDS)
        assertEquals("adb-LEELBOX-test", guid)
        assertTrue(info.decodeToString().contains(testKey.androidPublicKey("telefon")))
    }

    @Test fun `bledny kod jest odrzucany`() {
        serve("123456") { port ->
            assertThrows(AdbPairingException::class.java) {
                runBlocking { AdbPairing.pair("127.0.0.1", port, "654321", testKey, testTls, "telefon") }
            }
        }
    }

    @Test fun `oficjalne adb pair akceptuje nasz protokol`() {
        assumeTrue("brak ADB_BINARY", adb != null)
        val home = Files.createTempDirectory("adb-home").toFile()
        val port = ServerSocket(0).use { it.localPort }
        fun run(vararg args: String): String = ProcessBuilder(adb!!, "-P", port.toString(), *args)
            .apply { environment()["HOME"] = home.path; environment()["ANDROID_USER_HOME"] = home.path }
            .redirectErrorStream(true).start().run { inputStream.readBytes().decodeToString().also { waitFor(20, TimeUnit.SECONDS) } }
        try {
            var output = ""
            val info = serve("424242") { p -> output = run("pair", "127.0.0.1:$p", "424242") }.get(20, TimeUnit.SECONDS)
            assertTrue(output, "Successfully paired" in output)
            assertEquals(0, info[0].toInt())
        } finally {
            run("kill-server")
            home.deleteRecursively()
        }
    }
}
