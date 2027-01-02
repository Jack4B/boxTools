package io.github.jack4b.leelboxpilot.remote

import io.github.jack4b.leelboxpilot.adb.PublicAddressException
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URL

class MediaCastProtocolTest {

    private class BytesSource(
        override val id: String,
        override val fileName: String,
        override val mimeType: String,
        private val bytes: ByteArray,
    ) : MediaSource {
        override fun open(offset: Long): OpenedMedia {
            val start = offset.coerceIn(0L, bytes.size.toLong()).toInt()
            return OpenedMedia(ByteArrayInputStream(bytes, start, bytes.size - start), bytes.size.toLong())
        }
    }

    @Test fun `serwer mediow obsluguje GET, HEAD, CORS, Range 206, 416, 404 i viewer`() {
        val data = ByteArray(100) { it.toByte() }
        LocalMediaServer(InetAddress.getLoopbackAddress()).use { server ->
            val src = BytesSource("vid1", "wakacje 2026.mp4", "video/mp4", data)
            server.register(src)
            val url = URL(server.mediaUrl("127.0.0.1", src))

            // 1. Pełny GET + nagłówki CORS/Accept-Ranges
            (url.openConnection() as HttpURLConnection).run {
                assertEquals(200, responseCode)
                assertEquals("video/mp4", contentType)
                assertEquals("100", getHeaderField("Content-Length"))
                assertEquals("*", getHeaderField("Access-Control-Allow-Origin"))
                assertEquals("bytes", getHeaderField("Accept-Ranges"))
                assertArrayEquals(data, inputStream.readBytes())
                disconnect()
            }

            // 2. HEAD bez treści
            (url.openConnection() as HttpURLConnection).run {
                requestMethod = "HEAD"
                assertEquals(200, responseCode)
                assertEquals("100", getHeaderField("Content-Length"))
                assertEquals(0, inputStream.readBytes().size)
                disconnect()
            }

            // 3. Partial Content (przewijanie filmu: bytes=10-29)
            (url.openConnection() as HttpURLConnection).run {
                setRequestProperty("Range", "bytes=10-29")
                assertEquals(206, responseCode)
                assertEquals("bytes 10-29/100", getHeaderField("Content-Range"))
                assertEquals("20", getHeaderField("Content-Length"))
                assertArrayEquals(data.copyOfRange(10, 30), inputStream.readBytes())
                disconnect()
            }

            // 4. Suffix range (bytes=-10)
            (url.openConnection() as HttpURLConnection).run {
                setRequestProperty("Range", "bytes=-10")
                assertEquals(206, responseCode)
                assertEquals("bytes 90-99/100", getHeaderField("Content-Range"))
                assertArrayEquals(data.copyOfRange(90, 100), inputStream.readBytes())
                disconnect()
            }

            // 5. Zakres poza końcem -> 416
            (url.openConnection() as HttpURLConnection).run {
                setRequestProperty("Range", "bytes=200-250")
                assertEquals(416, responseCode)
                assertEquals("bytes */100", getHeaderField("Content-Range"))
                disconnect()
            }

            // 6. Zły token -> 404
            val wrongToken = URL("http://127.0.0.1:${server.port}/m/00000000000000000000000000000000/vid1/wakacje.mp4")
            (wrongToken.openConnection() as HttpURLConnection).run {
                assertEquals(404, responseCode)
                disconnect()
            }

            // 7. Podgląd HTML5 /v/<token>/<id>
            val viewer = URL(server.viewerUrl("127.0.0.1", src))
            (viewer.openConnection() as HttpURLConnection).run {
                assertEquals(200, responseCode)
                val html = inputStream.readBytes().decodeToString()
                assertTrue(html.contains("<video "))
                assertTrue(html.contains("/m/${server.token}/vid1/"))
                disconnect()
            }
        }
    }

    private fun get(url: URL, range: String): Pair<Int, ByteArray> = (url.openConnection() as HttpURLConnection).run {
        setRequestProperty("Range", range)
        responseCode to if (responseCode < 400) inputStream.readBytes() else ByteArray(0)
    }

    @Test fun `plik bez rozmiaru idzie od poczatku a blad dostawcy nie konczy serwera`() {
        val data = ByteArray(100) { it.toByte() }
        LocalMediaServer(InetAddress.getLoopbackAddress()).use { server ->
            val unknown = object : MediaSource {
                override val id = "chmura"
                override val fileName = "film.mp4"
                override val mimeType = "video/mp4"
                override fun open(offset: Long) = OpenedMedia(ByteArrayInputStream(data, offset.toInt(), data.size - offset.toInt()), -1)
            }
            server.register(unknown)
            val (code, body) = get(URL(server.mediaUrl("127.0.0.1", unknown)), "bytes=40-")
            assertEquals(200, code)
            assertArrayEquals(data, body)

            val crash = java.util.concurrent.atomic.AtomicReference<Throwable>()
            val previous = Thread.getDefaultUncaughtExceptionHandler()
            Thread.setDefaultUncaughtExceptionHandler { _, e -> crash.set(e) }
            try {
                val revoked = object : MediaSource by unknown {
                    override val id = "cofniety"
                    override fun open(offset: Long) = if (offset > 0) throw SecurityException("brak dostępu") else OpenedMedia(ByteArrayInputStream(data), 100)
                }
                server.register(revoked)
                runCatching { get(URL(server.mediaUrl("127.0.0.1", revoked)), "bytes=-10") }.let {}
                Thread.sleep(200)
                assertNull(crash.get())
            } finally {
                Thread.setDefaultUncaughtExceptionHandler(previous)
            }
        }
    }

    @Test fun `CastClient laczy sie z odbiornikiem ktory uruchomil kto inny`() = runBlocking {
        FakeCastTv().use { tv ->
            CastClient.connect("127.0.0.1", port = tv.port).use { cast ->
                until { tv.events.any { it.endsWith(":CONNECT") } }
                tv.launchFromOther()
                delay(100)
                val status = cast.load("http://127.0.0.1:9/a.jpg", "image/jpeg", "a.jpg", isImage = true)
                assertEquals(CastPlayerState.PLAYING, status.playerState)
                assertEquals("bez ponownego uruchamiania", 0, tv.launches)
            }
        }
    }

    @Test fun `zamkniecie odbiornika na TV nie uruchamia go ponownie`() = runBlocking {
        FakeCastTv().use { tv ->
            CastClient.connect("127.0.0.1", port = tv.port).use { cast ->
                cast.load("http://127.0.0.1:9/a.jpg", "image/jpeg", "a.jpg", isImage = true)
                assertTrue(!cast.receiverClosed.isCompleted)
                tv.exitFromTv()
                until { cast.receiverClosed.isCompleted }
                var refused = false
                try {
                    cast.load("http://127.0.0.1:9/b.jpg", "image/jpeg", "b.jpg", isImage = true, launch = false)
                } catch (_: ReceiverClosedException) {
                    refused = true
                }
                assertTrue(refused)
                assertEquals(1, tv.launches)
            }
            CastClient.connect("127.0.0.1", port = tv.port).use { cast ->
                cast.load("http://127.0.0.1:9/a.jpg", "image/jpeg", "a.jpg", isImage = true)
                cast.stopReceiver()
                delay(200)
                assertTrue("własne zamknięcie to nie zamknięcie na TV", !cast.receiverClosed.isCompleted)
            }
        }
    }

    @Test fun `parsowanie naglowkow Range`() {
        assertEquals(LocalMediaServer.Companion.ByteRangeSpec(0L, 99L), LocalMediaServer.parseSingleRange("bytes=0-99"))
        assertEquals(LocalMediaServer.Companion.ByteRangeSpec(50L, null), LocalMediaServer.parseSingleRange("bytes=50-"))
        assertEquals(LocalMediaServer.Companion.ByteRangeSpec(null, 20L), LocalMediaServer.parseSingleRange("bytes=-20"))
        assertNull(LocalMediaServer.parseSingleRange("bytes=50-10"))
        assertNull(LocalMediaServer.parseSingleRange("bytes=0-1,2-3"))
        assertNull(LocalMediaServer.parseSingleRange("items=0-5"))
    }

    @Test fun `CastClient uruchamia CC1AD845, laduje media, pauzuje, przewija i konczy`() = runBlocking {
        FakeCastTv().use { tv ->
            LocalMediaServer(InetAddress.getLoopbackAddress()).use { server ->
                val clip = BytesSource("p1", "film.mp4", "video/mp4", ByteArray(64) { 1 })
                server.register(clip)
                val url = server.mediaUrl("127.0.0.1", clip)

                CastClient.connect("127.0.0.1", port = tv.port).use { cast ->
                    val status = cast.load(url, "video/mp4", "film.mp4", isImage = false)
                    assertEquals(CastPlayerState.PLAYING, status.playerState)
                    assertEquals(120.0, status.durationSec ?: 0.0, 0.01)
                    assertEquals(url, tv.loadedUrl)
                    assertEquals("video/mp4", tv.loadedType)

                    cast.pause()
                    until { cast.status.value.playerState == CastPlayerState.PAUSED }
                    cast.seek(42.5)
                    until { cast.status.value.currentTimeSec >= 42.0 }
                    cast.play()
                    until { cast.status.value.playerState == CastPlayerState.PLAYING }
                    cast.stopReceiver()
                    until { cast.status.value.playerState == CastPlayerState.IDLE }
                }
            }
        }
    }

    @Test fun `CastClient zglasza blad LOAD_FAILED i blokuje publiczne IP`() = runBlocking {
        var blocked = false
        try {
            CastClient.connect("8.8.8.8")
        } catch (_: PublicAddressException) {
            blocked = true
        }
        assertTrue("Publiczny adres musi być zablokowany przez LanGuard", blocked)

        FakeCastTv().use { tv ->
            tv.failLoad = true
            CastClient.connect("127.0.0.1", port = tv.port).use { cast ->
                var failed: IOException? = null
                try {
                    cast.load("http://127.0.0.1:9999/x.mp4", "video/mp4", "x.mp4", isImage = false)
                } catch (e: IOException) {
                    failed = e
                }
                assertNotNull(failed)
            }
        }
    }

    private suspend fun until(check: () -> Boolean) {
        repeat(100) {
            if (check()) return
            delay(20)
        }
        assertTrue("Przekroczono czas oczekiwania", check())
    }
}
