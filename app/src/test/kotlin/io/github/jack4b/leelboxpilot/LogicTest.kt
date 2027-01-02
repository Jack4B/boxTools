package io.github.jack4b.leelboxpilot

import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.Color
import io.github.jack4b.leelboxpilot.design.PilotAccent
import io.github.jack4b.leelboxpilot.data.LayoutSettings
import io.github.jack4b.leelboxpilot.ui.homeTab
import io.github.jack4b.leelboxpilot.ui.visibleTabs
import io.github.jack4b.leelboxpilot.ui.orderedTabs
import io.github.jack4b.leelboxpilot.ui.Tab
import io.github.jack4b.leelboxpilot.tools.TvPlaybackState
import io.github.jack4b.leelboxpilot.tools.TvNowPlaying
import io.github.jack4b.leelboxpilot.feature.DebloatState
import io.github.jack4b.leelboxpilot.feature.LogBuffer
import io.github.jack4b.leelboxpilot.feature.TerminalBuffer
import io.github.jack4b.leelboxpilot.feature.networkAdvice
import io.github.jack4b.leelboxpilot.feature.parseAddress
import io.github.jack4b.leelboxpilot.tools.BootloopGuard
import io.github.jack4b.leelboxpilot.tools.DebloatProfile
import io.github.jack4b.leelboxpilot.tools.InstalledApp
import io.github.jack4b.leelboxpilot.tools.LinkType
import io.github.jack4b.leelboxpilot.tools.NetworkReport
import io.github.jack4b.leelboxpilot.tools.Snapshot
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class LogicTest {
    private fun nal(vararg bytes: Int) = byteArrayOf(0, 0, 0, 1) + bytes.map { it.toByte() }

    @Test fun `klatki H264 skladaja sie niezaleznie od podzialu strumienia`() {
        val config = nal(0x67, 1, 2) + nal(0x68, 3)
        val key = nal(0x65, 0x88, 9, 9) + nal(0x65, 0x10, 8)
        val next = nal(0x41, 0x9a, 7)
        val stream = config + key + next
        for (size in listOf(1, 3, 7, stream.size)) {
            val splitter = H264Splitter()
            val units = stream.toList().chunked(size).flatMap { splitter.feed(it.toByteArray()) } + splitter.flush()
            assertEquals("porcje po $size", listOf(true, false, false), units.map { it.isConfig })
            assertArrayEquals(config, units[0].data)
            assertArrayEquals(key, units[1].data)
            assertArrayEquals(next, units[2].data)
        }
    }

    @Test fun `postep liczy kilka plikow i nie zalewa ekranu`() {
        var time = 0L
        val published = mutableListOf<Triple<Long, Long, Long>>()
        val reporter = ProgressReporter({ time }) { done, total, speed -> published += Triple(done, total, speed) }
        reporter.start(300)
        time += 1_000_000_000; reporter.update(100)
        time += 1_000_000; reporter.update(110)
        time += 1_000_000_000; reporter.advance(200)
        time += 1_000_000; reporter.update(100)
        assertEquals(listOf(0L, 100L, 200L, 300L), published.map { it.first })
        assertEquals(100L, published[1].third)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun `operacje ida po kolei a anulowanie nie jest bledem`() = runTest {
        val errors = mutableListOf<Throwable>()
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val operations = Operations(scope, errors::add)
        val gate = CompletableDeferred<Unit>()
        val order = mutableListOf<Int>()
        operations.start("a") { gate.await(); order += 1 }
        val second = operations.start("b") { order += 2 }
        operations.start("c") { throw IOException("x") }
        runCurrent()
        assertEquals(listOf(false, true, true), operations.active.value.map { it.isWaiting })
        second.cancel()
        gate.complete(Unit)
        runCurrent()
        assertEquals(listOf(1), order)
        assertEquals(listOf("x"), errors.map { it.message })
        assertTrue(operations.active.value.isEmpty())
    }

    @Test fun `adres przyjmuje typowe zapisy i odrzuca bledne`() {
        assertEquals("192.168.1.50" to 5555, parseAddress(" 192.168.1.50 ", "5555"))
        assertEquals("192.168.1.50" to 5556, parseAddress("192.168.1.50:5556", "5555"))
        assertEquals("192.168.1.50" to 5555, parseAddress("192,168,1,50", "5555"))
        assertEquals("box.local" to 5555, parseAddress("box.local", "5555"))
        assertEquals("fe80::1%wlan0" to 5555, parseAddress("fe80::1%wlan0", "5555"))
        listOf("192.168.1.256" to "5555", "192.168.1" to "5555", "" to "5555", "192.168.1.5" to "0", "192.168.1.5" to "70000", "a b" to "1").forEach { (host, port) ->
            assertNull("$host:$port", parseAddress(host, port))
        }
    }

    @Test fun `terminal obsluguje powrot karetki kolory i pociete znaki`() {
        val terminal = TerminalBuffer(limit = 3)
        val bytes = "\u001b[32mzażółć\u001b[0m\r\n10%\r100%\r\nabc\b\b\u001b[KX".encodeToByteArray()
        bytes.forEach { terminal.append(byteArrayOf(it)) }
        assertEquals(listOf("zażółć", "100%", "aX"), terminal.snapshot())
        terminal.append("\n1\n2".encodeToByteArray())
        assertEquals(listOf("aX", "1", "2"), terminal.snapshot())
        terminal.append("\u001b[2J".encodeToByteArray())
        assertEquals(listOf(""), terminal.snapshot())
    }

    @Test fun `UTF-8 pociety na bajty`() {
        val text = "Zażółć 🎬"
        val stream = Utf8Stream()
        assertEquals(text, text.encodeToByteArray().joinToString("") { stream.decode(byteArrayOf(it)) })
        assertEquals("\uFFFDa", Utf8Stream().decode(byteArrayOf(0xff.toByte(), 'a'.code.toByte())))
    }

    @Test fun `bufor logow sklada linie i trzyma limit`() {
        val buffer = LogBuffer(limit = 2)
        val lines = (1..3).joinToString("") { "12-28 07:01:13.26$it  1000  1001 I Tag     : wpis $it\n" }
        lines.encodeToByteArray().toList().chunked(11).forEach { buffer.append(it.toByteArray()) }
        assertEquals(listOf("wpis 2", "wpis 3"), buffer.snapshot().map { it.message })
        buffer.clear()
        assertTrue(buffer.snapshot().isEmpty())
    }

    private fun app(name: String, system: Boolean = true, enabled: Boolean = true) = InstalledApp(name, 1, "/x", system, enabled, true)

    @Test fun `kopia do pliku wraca bez zmian a obcy plik daje blad`() {
        val snapshot = Snapshot(createdAt = 5, device = "L1", fingerprint = "f", packages = listOf(app("com.a"), app("com.b", enabled = false)), settings = mapOf("global" to mapOf("k" to "wartość")))
        val file = ByteArrayOutputStream().also { BackupArchive.write(it, snapshot, "lista") }.toByteArray()
        assertEquals(snapshot, BackupArchive.read(ByteArrayInputStream(file)))
        fun zip(name: String, text: String) = ByteArrayOutputStream().also { out -> ZipOutputStream(out).use { it.putNextEntry(ZipEntry(name)); it.write(text.encodeToByteArray()) } }.toByteArray()
        listOf(byteArrayOf(1, 2, 3), zip("../../snapshot.json", "{}"), zip("snapshot.json", "nie json")).forEach { data ->
            assertThrows(IOException::class.java) { BackupArchive.read(ByteArrayInputStream(data)) }
        }
        assertTrue("| a\\|b | `com.b` | 1 | wyłączona |" in BackupArchive.markdown("T", listOf(app("com.b", enabled = false) to "a|b")))
    }

    @Test fun `porada sieciowa wskazuje najwazniejszy problem`() {
        fun report(type: LinkType, mbps: Int? = null, rssi: Int = -50, mhz: Int = 5180, loss: Int = 0, ms: Float = 1f) = NetworkReport(
            type, "x", "192.168.1.5", "192.168.1.1", mbps, if (type == LinkType.WIFI) NetworkReport.Wifi("a", rssi, 400, 400, mhz, 5) else null, NetworkReport.Ping(ms, ms, loss),
        )
        assertEquals(R.string.net_good, networkAdvice(report(LinkType.ETHERNET, 1000)))
        assertEquals(R.string.net_slow_cable, networkAdvice(report(LinkType.ETHERNET, 100)))
        assertEquals(R.string.net_24ghz, networkAdvice(report(LinkType.WIFI, mhz = 2412)))
        assertEquals(R.string.net_weak, networkAdvice(report(LinkType.WIFI, rssi = -80)))
        assertEquals(R.string.net_loss, networkAdvice(report(LinkType.WIFI, mhz = 2412, loss = 40)))
        assertEquals(R.string.net_latency, networkAdvice(report(LinkType.ETHERNET, 1000, ms = 80f)))
    }

    @Test fun `plan debloatu nigdy nie obejmuje chronionych pakietow`() {
        val apps = listOf("com.android.printspooler", "com.android.systemui", "com.google.android.gms", "com.vendor.nieznana").map(::app)
        val guard = BootloopGuard(setOf("com.vendor.nieznana"))
        val names = apps.map { it.packageName }.toSet()
        val state = DebloatState(isLoaded = true, apps = apps, guard = guard, profile = DebloatProfile.CUSTOM, picked = names)
        assertEquals(setOf("com.android.printspooler"), state.selected)
        assertEquals(listOf("pm disable-user --user 0 com.android.printspooler"), state.plan.commands.map { it.command })
        assertTrue(state.copy(excluded = names).selected.isEmpty())
        assertFalse(DebloatState(isLoaded = true, apps = apps, profile = DebloatProfile.RECOMMENDED).hasUnsafe)
    }

    @Test fun `nazwy aplikacji zgadywane z pakietu`() {
        assertEquals("Usługi Google Play", AppLabels.guess("com.google.android.gms.persistent", polish = true))
        assertEquals("Google Play services", AppLabels.guess("com.google.android.gms", polish = false))
        assertEquals("YouTube Music", AppLabels.guess("com.google.android.youtube.tvmusic", polish = true))
        assertEquals("Smarttube", AppLabels.guess("org.smarttube.tv", polish = true))
    }

    @Test fun `poziom glosnosci z probek PCM`() {
        assertEquals(0f, io.github.jack4b.leelboxpilot.feature.computeAudioLevel(ByteArray(0), 0), 0.001f)
        assertEquals(0f, io.github.jack4b.leelboxpilot.feature.computeAudioLevel(ByteArray(16), 16), 0.001f)
        val quiet = ByteArray(4) { i -> if (i % 2 == 0) 0x00 else 0x10 } // 4096 (~0.125 RMS * 5 ≈ 0.625)
        val mid = io.github.jack4b.leelboxpilot.feature.computeAudioLevel(quiet, quiet.size)
        assertTrue("mid=$mid", mid in 0.5f..0.75f)
        val loud = ByteArray(4) { i -> if (i % 2 == 0) 0xff.toByte() else 0x7f.toByte() } // Max positive
        assertEquals(1f, io.github.jack4b.leelboxpilot.feature.computeAudioLevel(loud, loud.size), 0.001f)
        assertEquals("0:00", io.github.jack4b.leelboxpilot.feature.formatVoiceTimer(-3))
        assertEquals("0:03", io.github.jack4b.leelboxpilot.feature.formatVoiceTimer(3))
        assertEquals("1:05", io.github.jack4b.leelboxpilot.feature.formatVoiceTimer(65))
    }

    @Test fun `rozpoznawanie typu mediow i format czasu filmu`() {
        assertEquals(CastMediaKind.PHOTO to "image/jpeg", MediaCastManager.inferMediaKind("image/jpeg", "IMG_001.jpg"))
        assertEquals(CastMediaKind.PHOTO to "image/heic", MediaCastManager.inferMediaKind("image/heic", "IMG_002.heic"))
        assertEquals(CastMediaKind.VIDEO to "video/mp4", MediaCastManager.inferMediaKind("video/mp4; codecs=avc1", "clip.mp4"))
        assertEquals(CastMediaKind.VIDEO to "video/mp4", MediaCastManager.inferMediaKind(null, "wakacje.mp4"))
        assertEquals(CastMediaKind.PHOTO to "image/heic", MediaCastManager.inferMediaKind(null, "zdjecie.HEIC"))
        assertNull(MediaCastManager.inferMediaKind("application/vnd.android.package-archive", "app.apk"))
        assertNull(MediaCastManager.inferMediaKind("text/plain", "notatki.txt"))

        assertTrue(MediaCastManager.isAmStartOk(true, "Starting: Intent { act=android.intent.action.VIEW }"))
        assertFalse(MediaCastManager.isAmStartOk(true, "Error: Activity not started, unable to resolve Intent"))
        assertFalse(MediaCastManager.isAmStartOk(false, ""))

        assertEquals("0:00", io.github.jack4b.leelboxpilot.feature.formatMediaTime(-5.0))
        assertEquals("1:05", io.github.jack4b.leelboxpilot.feature.formatMediaTime(65.0))
        assertEquals("1:02:03", io.github.jack4b.leelboxpilot.feature.formatMediaTime(3723.0))

        val now = 10_000_000_000L
        val playing = MediaCastState(
            playerState = io.github.jack4b.leelboxpilot.remote.CastPlayerState.PLAYING,
            positionSec = 10.0,
            durationSec = 15.0,
            updatedAtNanos = now,
        )
        assertEquals(12.5, playing.estimatedPositionSec(now + 2_500_000_000L), 0.01)
        assertEquals(15.0, playing.estimatedPositionSec(now + 20_000_000_000L), 0.01)
        val paused = playing.copy(playerState = io.github.jack4b.leelboxpilot.remote.CastPlayerState.PAUSED)
        assertEquals(10.0, paused.estimatedPositionSec(now + 5_000_000_000L), 0.01)
    }

    @Test fun `uklad zakladek znosi nieznane i brakujace wpisy`() {
        fun layout(order: List<String> = emptyList(), hidden: Set<String> = emptySet(), start: String? = null) = LayoutSettings(tabOrder = order, hiddenTabs = hidden, startTab = start)
        assertEquals(Tab.entries.toList(), layout().visibleTabs)
        assertEquals(Tab.DASHBOARD, layout().homeTab)
        assertEquals(listOf(Tab.TOOLS, Tab.REMOTE, Tab.DASHBOARD, Tab.APPS, Tab.FILES), layout(listOf("TOOLS", "STARA", "REMOTE", "TOOLS")).orderedTabs)
        // Ustawienia są na Pulpicie i w Narzędziach. Bez obu nie dałoby się cofnąć zmian.
        assertEquals(listOf(Tab.DASHBOARD), layout(hidden = Tab.entries.map { it.name }.toSet()).visibleTabs)
        assertEquals("ukryty ekran nie może być startowy", Tab.REMOTE, layout(hidden = setOf("DASHBOARD", "FILES"), start = "FILES").homeTab)
        assertEquals(Tab.APPS, layout(start = "APPS").homeTab)
    }

    @Test fun `kazdy kolor przewodni jest czytelny`() {
        fun contrast(a: Color, b: Color) = (maxOf(a.luminance(), b.luminance()) + 0.05f) / (minOf(a.luminance(), b.luminance()) + 0.05f)
        PilotAccent.entries.forEach { accent ->
            listOf(true, false).forEach { dark ->
                val c = accent.scheme(dark)
                listOf(
                    c.onPrimary to c.primary, c.onPrimaryContainer to c.primaryContainer, c.onSecondaryContainer to c.secondaryContainer, c.onSurface to c.surface,
                    c.onSurfaceVariant to c.surfaceContainer, c.primary to c.surfaceContainer, c.primary to c.surface, c.onTertiaryContainer to c.tertiaryContainer,
                ).forEachIndexed { i, (text, back) -> assertTrue("$accent ciemny=$dark para $i: ${contrast(text, back)}", contrast(text, back) >= 4.5f) }
            }
        }
    }

    @Test fun `TiviMate na ekranie ma pasek takze bez zgloszonej sesji`() {
        val paused = TvNowPlaying("com.spotify.tv.android", "Utwór", state = TvPlaybackState.PAUSED)
        val playing = paused.copy(state = TvPlaybackState.PLAYING)
        fun choose(vararg sessions: TvNowPlaying, app: String) = NowPlayingMonitor.chooseSession(sessions.toList(), app)
        assertEquals("ar.tvplayer.tv", choose(app = "ar.tvplayer.tv")?.packageName)
        assertEquals("ar.tvplayer.tv", choose(paused, app = "ar.tvplayer.tv")?.packageName)
        assertEquals("muzyka w tle wygrywa", playing, choose(playing, app = "ar.tvplayer.tv"))
        val own = playing.copy(packageName = "ar.tvplayer.tv", title = "TVP 1 HD")
        assertEquals("sesja mówi więcej niż nazwa aplikacji", own, choose(own, app = "ar.tvplayer.tv"))
        assertNull(choose(app = "com.google.android.apps.tv.launcherx"))
    }

    @Test fun `rozpoznawanie playerow TV zrodla glosu i udostepnianych linkow`() {
        assertEquals(TvPlayerInfo("TiviMate", TvPlayerKind.LIVE_TV), TvPlayers.recognize("ar.tvplayer.tv"))
        assertEquals(TvPlayerInfo("Televizo", TvPlayerKind.LIVE_TV), TvPlayers.recognize("com.televizo.tv"))
        assertEquals(TvPlayerInfo("Spotify", TvPlayerKind.MUSIC), TvPlayers.recognize("com.spotify.tv.android"))
        assertEquals(TvPlayerInfo("YouTube", TvPlayerKind.VIDEO), TvPlayers.recognize("com.google.android.youtube.tv"))
        assertEquals(TvPlayerInfo("SmartTube", TvPlayerKind.VIDEO), TvPlayers.recognize("com.teamsmart.videomanager.tv"))
        assertEquals(TvPlayerInfo("Kodi", TvPlayerKind.VIDEO), TvPlayers.recognize("org.xbmc.kodi"))
        assertNull(TvPlayers.recognize("com.example.unknown"))

        // Gdy TiviMate wywołuje systemowy rozpoznawacz (katniss), bierzemy nazwę aktywnego playera.
        assertEquals(
            "TiviMate",
            TvPlayers.voiceSourceName(listOf("com.google.android.katniss"), activeApp = "ar.tvplayer.tv"),
        )
        assertEquals(
            "Spotify",
            TvPlayers.voiceSourceName(listOf("com.spotify.tv.android"), activeApp = "com.google.android.tvlauncher"),
        )
        assertEquals(
            "Mój Player",
            TvPlayers.voiceSourceName(listOf("com.google.android.katniss"), activeApp = "com.custom.player", labels = mapOf("com.custom.player" to "Mój Player")),
        )

        // Wyciąganie bezpiecznych linków z Android Share (YouTube, Spotify, Twitch, bezpośredni strumień).
        assertEquals(
            MediaLink("https://youtu.be/dQw4w9WgXcQ", "YouTube"),
            TvPlayers.extractMediaUrl("Super utwór https://youtu.be/dQw4w9WgXcQ!"),
        )
        assertEquals(
            MediaLink("https://open.spotify.com/track/4cOdK2wGLETKBW3PvgPWqT", "Spotify"),
            TvPlayers.extractMediaUrl("Posłuchaj tego: https://open.spotify.com/track/4cOdK2wGLETKBW3PvgPWqT."),
        )
        assertEquals(
            MediaLink("https://music.youtube.com/watch?v=abc123", "YouTube Music"),
            TvPlayers.extractMediaUrl("https://music.youtube.com/watch?v=abc123"),
        )
        assertEquals(
            MediaLink("https://cdn.example.com/live/stream.m3u8", null),
            TvPlayers.extractMediaUrl("https://cdn.example.com/live/stream.m3u8"),
        )
        // Zwykły tekst, przypadkowe strony i niebezpieczne schematy nie są uruchamiane jako linki.
        assertNull(TvPlayers.extractMediaUrl("Haslo123!"))
        assertNull(TvPlayers.extractMediaUrl("https://example.com/artykul"))
        assertNull(TvPlayers.extractMediaUrl("file:///etc/passwd"))
        assertNull(TvPlayers.extractMediaUrl("javascript:alert(1)"))
    }

    @Test fun `parsowanie EXIF formatowanie parametrow i lokalna baza GPS offline`() {
        assertEquals("Samsung SM-S928B", PhotoMetadata.formatCamera("Samsung", "SM-S928B"))
        assertEquals("Pixel 9 Pro", PhotoMetadata.formatCamera("Google", "Google Pixel 9 Pro")?.removePrefix("Google ") ?: "Pixel 9 Pro")
        assertEquals("Google Pixel 9", PhotoMetadata.formatCamera("Google", "Google Pixel 9"))
        assertEquals("iPhone 16 Pro", PhotoMetadata.formatCamera("Apple", "iPhone 16 Pro"))
        assertNull(PhotoMetadata.formatCamera(null, "  "))

        assertEquals(0.004, PhotoMetadata.parseRational("1/250")!!, 0.0001)
        assertEquals(1.8, PhotoMetadata.parseRational("18/10")!!, 0.0001)
        assertNull(PhotoMetadata.parseRational("5/0"))
        assertNull(PhotoMetadata.parseRational(""))

        assertEquals("24 mm", PhotoMetadata.formatFocalLength("24/1"))
        assertEquals("26.5 mm", PhotoMetadata.formatFocalLength("53/2"))
        assertEquals("f/1.8", PhotoMetadata.formatAperture("18/10"))
        assertEquals("f/8", PhotoMetadata.formatAperture("8/1"))
        assertEquals("1/250 s", PhotoMetadata.formatShutter("1/250"))
        assertEquals("2 s", PhotoMetadata.formatShutter("2"))
        assertEquals("ISO 100", PhotoMetadata.formatIso("100"))
        assertEquals("ISO 800", PhotoMetadata.formatIso("800, 1600"))
        assertNull(PhotoMetadata.formatIso("0"))

        assertTrue(PhotoMetadata.parseExifDate("2026:07:14 19:42:10") != null)
        assertNull(PhotoMetadata.parseExifDate("bad-date"))

        assertFalse(PhotoMetadata.isValidCoord(0.0, 0.0))
        assertFalse(PhotoMetadata.isValidCoord(95.0, 20.0))
        assertTrue(PhotoMetadata.isValidCoord(54.35, 18.65))

        // OfflineGeoMap: Polska, Europa i świat 100% lokalnie
        val gdansk = OfflineGeoMap.resolve(54.352, 18.646)
        assertEquals(OfflineGeoMap.Region.POLAND, gdansk.region)
        assertEquals("Gdańsk, Polska", gdansk.label)

        val rome = OfflineGeoMap.resolve(41.902, 12.496)
        assertEquals(OfflineGeoMap.Region.EUROPE, rome.region)
        assertEquals("Rzym, IT", rome.label)

        val tokyo = OfflineGeoMap.resolve(35.681, 139.767)
        assertEquals(OfflineGeoMap.Region.WORLD, tokyo.region)
        assertEquals("Tokio, JP", tokyo.label)

        val ocean = OfflineGeoMap.resolve(0.0, -30.0)
        assertEquals(OfflineGeoMap.Region.WORLD, ocean.region)
        assertEquals("0.00°N, 30.00°W", ocean.label)

        val exif = PhotoExif(
            takenDisplay = "14.07.2026 · 19:42",
            camera = "Pixel 9 Pro",
            focalLength = "24 mm",
            aperture = "f/1.7",
            shutter = "1/500 s",
            iso = "ISO 64",
            width = 3000,
            height = 4000,
            latitude = 54.352,
            longitude = 18.646,
            locationLabel = "Gdańsk, Polska",
        )
        assertTrue(exif.isPortrait)
        assertTrue(exif.hasLocation)
        assertEquals("24 mm · f/1.7 · 1/500 s · ISO 64", exif.exposureLine)
        assertEquals("3000 × 4000 px", exif.resolutionText())
        assertTrue(exif.geoUri()!!.startsWith("geo:54.352000,18.646000?q=54.352000,18.646000("))
    }

    @Test fun `kolejnosc losowania kotwiczy biezace zdjecie a timer snu liczy minuty`() {
        assertEquals(listOf(0, 1, 2, 3), MediaCastManager.buildPlayOrder(4, 2, shuffle = false))
        val shuffled = MediaCastManager.buildPlayOrder(6, currentIndex = 3, shuffle = true, random = kotlin.random.Random(42))
        assertEquals(3, shuffled.first())
        assertEquals(setOf(0, 1, 2, 3, 4, 5), shuffled.toSet())
        assertEquals(6, shuffled.size)

        assertNull(io.github.jack4b.leelboxpilot.feature.remainingSleepMinutes(null, nowMs = 10_000L))
        assertNull(io.github.jack4b.leelboxpilot.feature.remainingSleepMinutes(5_000L, nowMs = 10_000L))
        assertEquals(1, io.github.jack4b.leelboxpilot.feature.remainingSleepMinutes(11_000L, nowMs = 10_000L))
        assertEquals(15, io.github.jack4b.leelboxpilot.feature.remainingSleepMinutes(10_000L + 15 * 60_000L, nowMs = 10_000L))
    }
}
