package io.github.jack4b.leelboxpilot

import com.sun.net.httpserver.HttpServer
import io.github.jack4b.leelboxpilot.packages.TestApk
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import androidx.test.core.app.ApplicationProvider
import java.io.File
import java.io.IOException
import java.net.InetSocketAddress
import java.security.MessageDigest

@RunWith(RobolectricTestRunner::class)
class UpdatesTest {
    @get:Rule val tmp = TemporaryFolder()
    private val app get() = ApplicationProvider.getApplicationContext<TestApp>()
    private val pages = HashMap<String, ByteArray>()
    private val agents = mutableSetOf<String?>()
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        createContext("/") { call ->
            agents += call.requestHeaders.getFirst("User-Agent")
            val body = pages[call.requestURI.path]
            if (body == null) call.sendResponseHeaders(404, -1) else { call.sendResponseHeaders(200, body.size.toLong()); call.responseBody.use { it.write(body) } }
            call.close()
        }
        start()
    }
    private val base = "http://127.0.0.1:${server.address.port}"
    private val updates by lazy { Updates(app.graph, "$base/latest", "$base/files/") }

    @After fun stop() = server.stop(0)

    private fun json(version: String, url: String, size: Int, sha256: String, name: String = "kanapilot") =
        """{"tag_name":"v$version","draft":false,"assets":[{"name":"SHA256SUMS","size":90,"browser_download_url":"x"},{"name":"$name-$version.apk","size":$size,"digest":"sha256:$sha256","browser_download_url":"$url"}]}"""

    private fun publish(version: String, apk: ByteArray, sha256: String = MessageDigest.getInstance("SHA-256").digest(apk).toHexString()) {
        pages["/latest"] = json(version, "$base/files/a.apk", apk.size, sha256).encodeToByteArray()
        pages["/files/a.apk"] = apk
    }

    @Test fun `kolejnosc wersji`() {
        assertTrue(Updates.isNewer("1.10.0", "1.9.9"))
        assertTrue(Updates.isNewer("1.2.0", "1.2.0-dev.3"))
        assertFalse(Updates.isNewer("1.2.0", "1.2.0"))
        assertFalse(Updates.isNewer("1.1.9", "1.2.0-dev.3"))
        assertFalse(Updates.isNewer("cokolwiek", "1.0.0"))
    }

    @Test fun `opis wydania z innym adresem albo bez sumy jest odrzucany`() {
        val hash = "a".repeat(64)
        assertEquals(AppRelease("2.0.0", "$base/files/a.apk", 5, hash), Updates.parse(json("2.0.0", "$base/files/a.apk", 5, hash), "$base/files/"))
        assertEquals("wydanie sprzed zmiany nazwy", "1.1.0", Updates.parse(json("1.1.0", "$base/files/a.apk", 5, hash, "leelbox-pilot"), "$base/files/").version)
        for (bad in listOf(json("2.0.0", "https://example.com/a.apk", 5, hash), json("2.0.0", "$base/files/a.apk", 0, hash), json("2.0", "$base/files/a.apk", 5, hash), json("2.0.0", "$base/files/a.apk", 5, hash).replace("sha256:", "md5:"), "{}", "<html>")) {
            assertThrows(bad, IOException::class.java) { Updates.parse(bad, "$base/files/") }
        }
    }

    @Test fun `aktualizacje lacza sie tylko z GitHubem`() {
        listOf("github.com", "api.github.com", "release-assets.githubusercontent.com").forEach { assertTrue(it, isGitHub(it)) }
        listOf("github.com.example.org", "evilgithub.com", "githubusercontent.com.example.org", "evilgithubusercontent.com", "example.org").forEach { assertFalse(it, isGitHub(it)) }
    }

    @Test fun `ta sama wersja niczego nie pobiera`() = runBlocking {
        publish("0.9.0", ByteArray(10))
        assertFalse(updates.run())
        assertEquals(UpdateState.Current, updates.state.value)
        assertEquals("nie zdradzamy modelu telefonu", setOf<String?>("kanapilot"), agents)
    }

    @Test fun `uszkodzona albo obca paczka nie jest instalowana`() {
        val foreign = TestApk.apk(tmp.root, "obca.apk", abis = emptyList()).readBytes()
        publish("99.0.0", foreign, "b".repeat(64))
        assertThrows(IOException::class.java) { runBlocking { updates.run() } }
        publish("99.0.0", foreign)
        assertThrows(IOException::class.java) { runBlocking { updates.run() } }
        assertTrue(updates.state.value is UpdateState.Failed)
        assertTrue(app.packageManager.packageInstaller.mySessions.isEmpty())
        assertFalse(File(app.cacheDir, "update.apk").exists())
    }

    @Test fun `awaria serwera to czytelny blad`() {
        val error = assertThrows(IOException::class.java) { runBlocking { updates.run() } }
        assertTrue(error.message!!, "404" in error.message!!)
    }
}
