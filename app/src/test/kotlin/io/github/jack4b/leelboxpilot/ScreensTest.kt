package io.github.jack4b.leelboxpilot

import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.isToggleable
import io.github.jack4b.leelboxpilot.ui.visibleTabs
import io.github.jack4b.leelboxpilot.ui.orderedTabs
import io.github.jack4b.leelboxpilot.ui.Tab
import android.os.Looper
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.performTextReplacement
import io.github.jack4b.leelboxpilot.tools.Keys
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureScreenRoboImage
import io.github.jack4b.leelboxpilot.data.LinkState
import io.github.jack4b.leelboxpilot.tools.FakeTv
import io.github.jack4b.leelboxpilot.ui.PilotUi
import java.time.Duration
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Każdy ekran na symulowanej przystawce, ze zrzutem do przeglądu i do dokumentacji. */
@OptIn(ExperimentalRoborazziApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "pl-w411dp-h891dp-night-420dpi")
abstract class ScreenTest {
    @get:Rule val compose = createComposeRule()
    protected val app get() = ApplicationProvider.getApplicationContext<TestApp>()
    protected val tv = newTv()
    protected open fun newTv() = FakeTv()

    @After fun close() { app.graph.mediaCast.stop(); app.closeCast(); tv.close(); app.remote.close() }

    protected fun start(tab: String? = null, tool: String? = null) {
        app.connect(tv)
        compose.setContent { PilotRoot(app.graph) { PilotUi(emptyFlow()) } }
        waitText("Pulpit")
        tab?.let { click(it) }
        tool?.let { waitText(it); click(it) }
    }

    protected fun waitText(text: String) = try {
        compose.waitUntil(15_000) { compose.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty() }
    } catch (e: ComposeTimeoutException) {
        captureScreenRoboImage("build/shots/brak-${text.filter(Char::isLetterOrDigit)}.png")
        throw AssertionError("Nie ma tekstu „$text”", e)
    }
    protected fun click(text: String, first: Boolean = false) = compose.onAllNodes(hasText(text)).let { if (first) it.onFirst() else it.onLast() }.performClick()
    protected fun shot(name: String) {
        compose.waitForIdle()
        captureScreenRoboImage("build/shots/$name.png")
    }
}

class ScreensTest : ScreenTest() {
    @Test fun pulpit() {
        start(); waitText("4,1 GB")
        // Zegar Robolectrica stoi, więc przerwy między odczytami trzeba przesuwać samemu.
        compose.waitUntil(15_000) {
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(500))
            tv.commands.count { it == "cat /proc/uptime" } > 3
        }
        assertTrue(app.graph.link.state.value is LinkState.Connected)
        shot("pulpit")
    }
    @Test fun pilot() { app.pairWifi(); start("Pilot"); waitText("Touchpad"); shot("pilot") }
    @Test @Config(qualifiers = "pl-w360dp-h640dp-night-320dpi") fun pilotMalyTelefon() { app.pairWifi(); start("Pilot"); waitText("Touchpad"); shot("pilot-maly") }
    @Test @Config(fontScale = 1.5f) fun pilotDuzaCzcionka() { app.pairWifi(); start("Pilot"); waitText("Touchpad"); shot("pilot-czcionka") }
    @Test @Config(qualifiers = "pl-w900dp-h411dp-land-night-320dpi") fun pilotPoziomo() { app.pairWifi(); start("Pilot"); waitText("Touchpad"); shot("pilot-poziomo") }

    @Test fun parowanieWifi() {
        start("Pilot"); waitText("Pilot przez Wi-Fi"); shot("pilot-oferta")
        click("Paruj"); waitText("Pokaż kod na TV"); shot("wifi-1")
        click("Pokaż kod na TV"); waitText("Przepisz 6 znaków")
        compose.onNode(hasSetTextAction()).performTextInput("000000")
        click("Paruj"); waitText("Kod się nie zgadza"); shot("wifi-2")
        compose.onNode(hasSetTextAction()).performTextReplacement(app.remote.code!!.lowercase())
        click("Paruj")
        compose.waitUntil(15_000) { app.graph.remote.value?.source == RemoteSource.WIFI }
        compose.waitUntil(15_000) { compose.onAllNodes(hasText("Kod z TV")).fetchSemanticsNodes().isEmpty() }
        compose.onNode(hasContentDescription("OK")).performClick()
        compose.waitUntil(15_000) { app.remote.events.any { it.startsWith("key ${Keys.OK} ") } }
        compose.onNode(hasContentDescription("Sposób sterowania", substring = true)).performClick()
        waitText("Połączono: Atrapa"); shot("sposoby")
    }
    @Test fun pilotBezAdb() {
        app.pairWifi()
        compose.setContent { PilotRoot(app.graph) { PilotUi(emptyFlow()) } }
        waitText("Pilot"); click("Pilot"); waitText("Touchpad"); shot("pilot-bez-adb")
    }
    @Test fun menuZasilania() {
        app.pairWifi(); start("Pilot"); waitText("Touchpad")
        val key = compose.onNode(hasContentDescription("Uśpij lub wybudź"))
        key.performTouchInput { down(center); up() }
        compose.waitUntil(15_000) { app.remote.events.any { it.startsWith("key ${Keys.POWER} ") } }
        app.remote.events.clear()
        key.performTouchInput { down(center) }
        compose.mainClock.advanceTimeBy(700)
        key.performTouchInput { up() }
        waitText("Wyłącz TV"); shot("menu-zasilania")
        assertTrue("przytrzymanie nie idzie na TV", app.remote.events.none { it.startsWith("key ${Keys.POWER} ") })
        click("Restart")
        compose.waitUntil(15_000) { "reboot" in tv.commands }
    }
    @Test fun klawiatura() { app.pairWifi(); start("Pilot"); waitText("Klawiatura"); click("Klawiatura"); waitText("Schowek"); shot("klawiatura") }
    @Test fun touchpad() { app.pairWifi(); start("Pilot"); waitText("Touchpad"); click("Touchpad"); waitText("Dwa palce"); shot("touchpad") }
    @Test @Config(qualifiers = "pl-w411dp-h891dp-notnight-420dpi") fun pilotJasny() { app.pairWifi(); start("Pilot"); waitText("Touchpad"); shot("pilot-jasny") }
    @Test fun glosArkusz() {
        compose.setContent {
            io.github.jack4b.leelboxpilot.design.KanapilotTheme(io.github.jack4b.leelboxpilot.design.PilotTheme.DARK) {
                androidx.compose.material3.Surface(color = io.github.jack4b.leelboxpilot.design.PilotColors.surface) {
                    androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.padding(16.dp)) {
                        io.github.jack4b.leelboxpilot.feature.VoiceSheetContent(
                            io.github.jack4b.leelboxpilot.feature.VoiceStatus.Listening(level = 0.68f, seconds = 3),
                            onDone = {},
                            onCancel = {},
                        )
                    }
                }
            }
        }
        waitText("Słucham")
        shot("glos-ciemny")
    }
    @Test @Config(qualifiers = "pl-w411dp-h891dp-notnight-420dpi") fun glosArkuszJasny() {
        compose.setContent {
            io.github.jack4b.leelboxpilot.design.KanapilotTheme(io.github.jack4b.leelboxpilot.design.PilotTheme.LIGHT) {
                androidx.compose.material3.Surface(color = io.github.jack4b.leelboxpilot.design.PilotColors.surface) {
                    androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.padding(16.dp)) {
                        io.github.jack4b.leelboxpilot.feature.VoiceSheetContent(
                            io.github.jack4b.leelboxpilot.feature.VoiceStatus.Listening(level = 0.68f, seconds = 3),
                            onDone = {},
                            onCancel = {},
                        )
                    }
                }
            }
        }
        waitText("Słucham")
        shot("glos-jasny")
    }
    @Test @Config(qualifiers = "pl-w360dp-h640dp-night-320dpi", fontScale = 1.5f) fun glosMalyCzcionka() {
        compose.setContent {
            io.github.jack4b.leelboxpilot.design.KanapilotTheme(io.github.jack4b.leelboxpilot.design.PilotTheme.DARK) {
                androidx.compose.material3.Surface(color = io.github.jack4b.leelboxpilot.design.PilotColors.surface) {
                    androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.padding(16.dp)) {
                        io.github.jack4b.leelboxpilot.feature.VoiceSheetContent(
                            io.github.jack4b.leelboxpilot.feature.VoiceStatus.Listening(level = 0.68f, seconds = 12),
                            onDone = {},
                            onCancel = {},
                        )
                    }
                }
            }
        }
        waitText("0:12")
        shot("glos-maly-czcionka")
    }
    @Test fun glosLaczenie() {
        compose.setContent {
            io.github.jack4b.leelboxpilot.design.KanapilotTheme(io.github.jack4b.leelboxpilot.design.PilotTheme.DARK) {
                androidx.compose.material3.Surface(color = io.github.jack4b.leelboxpilot.design.PilotColors.surface) {
                    androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.padding(16.dp)) {
                        io.github.jack4b.leelboxpilot.feature.VoiceSheetContent(
                            io.github.jack4b.leelboxpilot.feature.VoiceStatus.Connecting(),
                            onDone = {},
                            onCancel = {},
                        )
                    }
                }
            }
        }
        waitText("Łączę mikrofon")
        shot("glos-laczenie")
    }
    @Test fun glosTivimate() {
        compose.setContent {
            io.github.jack4b.leelboxpilot.design.KanapilotTheme(io.github.jack4b.leelboxpilot.design.PilotTheme.DARK) {
                androidx.compose.material3.Surface(color = io.github.jack4b.leelboxpilot.design.PilotColors.surface) {
                    androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.padding(16.dp)) {
                        io.github.jack4b.leelboxpilot.feature.VoiceSheetContent(
                            io.github.jack4b.leelboxpilot.feature.VoiceStatus.Listening(level = 0.74f, seconds = 4, appName = "TiviMate", fromTv = true),
                            onDone = {},
                            onCancel = {},
                        )
                    }
                }
            }
        }
        waitText("TiviMate")
        shot("glos-tivimate")
    }
    @Test @Config(qualifiers = "pl-w360dp-h640dp-night-320dpi", fontScale = 1.5f) fun glosTivimateProsba() {
        compose.setContent {
            io.github.jack4b.leelboxpilot.design.KanapilotTheme(io.github.jack4b.leelboxpilot.design.PilotTheme.DARK) {
                androidx.compose.material3.Surface(color = io.github.jack4b.leelboxpilot.design.PilotColors.surface) {
                    androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.padding(16.dp)) {
                        io.github.jack4b.leelboxpilot.feature.VoiceSheetContent(
                            io.github.jack4b.leelboxpilot.feature.VoiceStatus.Requested(appName = "TiviMate"),
                            onDone = {},
                            onCancel = {},
                            onAllowMic = {},
                        )
                    }
                }
            }
        }
        waitText("TiviMate prosi o mikrofon")
        shot("glos-tivimate-prosba")
    }
    @Test fun pilotTivimate() {
        app.pairWifi()
        start("Pilot")
        waitText("Touchpad")
        app.remote.setActiveApp("ar.tvplayer.tv", fieldValue = "")
        waitText("TiviMate")
        waitText("EPG")
        compose.onNodeWithText("EPG", substring = true).performScrollTo()
        shot("pilot-tivimate")
    }
    @Test fun pilotSpotify() {
        app.pairWifi()
        start("Pilot")
        waitText("Touchpad")
        app.remote.setActiveApp("com.spotify.tv.android")
        waitText("Spotify")
        waitText("Muzyka")
        compose.onNode(hasContentDescription("Następny")).performScrollTo()
        shot("pilot-spotify")
    }
    @Test fun aplikacje() { start("Aplikacje"); waitText("com.example"); shot("aplikacje") }
    @Test fun pliki() {
        tv.adbd.directories += listOf("/sdcard/Download", "/sdcard/Movies", "/sdcard/Music")
        tv.adbd.files["/sdcard/test.apk"] = ByteArray(2_400_000)
        tv.adbd.files["/sdcard/notatki.txt"] = "abc".encodeToByteArray()
        start("Pliki"); waitText("notatki"); shot("pliki")
    }
    @Test fun polaczenie() {
        runBlocking { app.graph.settings.setWelcomed() }
        compose.setContent { PilotRoot(app.graph) { PilotUi(emptyFlow()) } }
        waitText("Połącz"); shot("start-bez-tv")
    }
    @Test fun powitanie() { compose.setContent { PilotRoot(app.graph) { PilotUi(emptyFlow()) } }; waitText("Kanapilot"); shot("powitanie") }
}

class ToolScreensTest : ScreenTest() {
    @Test fun ustawienia() {
        start()
        compose.onNode(hasContentDescription("Ustawienia")).performClick()
        waitText("Układ i dolna belka"); shot("ustawienia")
        compose.onAllNodes(hasText("Leelbox", substring = true)).assertCountEquals(0)
        click("Moduły"); waitText("Poproś o moduł"); shot("ustawienia-moduly")
        waitText("Teraz odtwarzane (TV)"); waitText("Shizuku")
        click("Leelbox L1")
        compose.waitUntil(15_000) { app.graph.appSettings.value?.modules == setOf("leelbox_l1") }
        back()
        waitText("Włączone: Leelbox L1")
    }

    private fun back() = compose.onNode(hasContentDescription("Wstecz")).performClick()

    /** Nic z dawnej, jednej listy ustawień nie mogło zniknąć. */
    @Test fun ustawieniaMajaWszystko() {
        start()
        compose.onNode(hasContentDescription("Ustawienia")).performClick()
        listOf(
            "Wygląd" to listOf("Systemowy", "Kolory z tapety", "Język"),
            "Tryb na start, klawisze, wibracje i mikrofon" to listOf("Wibracje", "Mikrofon na prośbę TV"),
            "Połączenie i praca w tle" to listOf("Zapisane", "Nowy klucz", "Bez oszczędzania baterii", "Pomocnik na TV"),
            "Aktualizacje" to listOf("Aktualizuj w tle", "Sprawdź"),
            "Prywatność i informacje" to listOf("Klucz do TV jest zaszyfrowany", "github.com/Jack4B/boxTools", "bibliotek open source"),
        ).forEach { (section, rows) ->
            waitText("Układ i dolna belka"); compose.onNode(hasText(section) and hasClickAction()).performScrollTo().performClick()
            rows.forEach { row ->
                compose.waitForIdle()
                compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText(row, substring = true))
            }
            shot("ustawienia-" + section.take(3).lowercase())
            back()
        }
    }

    @Test fun ustawieniaUklad() {
        start()
        compose.onNode(hasContentDescription("Ustawienia")).performClick()
        waitText("Układ i dolna belka"); click("Układ i dolna belka"); waitText("Dolna belka"); shot("ustawienia-uklad")
        compose.onNode(hasContentDescription("Przesuń wyżej: Pilot")).performClick()
        compose.waitUntil(15_000) { app.graph.appSettings.value!!.layout.orderedTabs.first() == Tab.REMOTE }
        compose.onNode(hasContentDescription("Pliki") and isToggleable()).performClick()
        compose.waitUntil(15_000) { Tab.FILES !in app.graph.appSettings.value!!.layout.visibleTabs }
        compose.onAllNodes(hasText("Pliki") and hasClickAction()).assertCountEquals(0)
        compose.onNode(hasContentDescription("Narzędzia") and isToggleable()).performClick()
        compose.waitUntil(15_000) { Tab.TOOLS !in app.graph.appSettings.value!!.layout.visibleTabs }
        compose.onNode(hasContentDescription("Pulpit") and isToggleable()).assertIsNotEnabled()
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Ekran startowy")); shot("ustawienia-uklad-zmieniony")
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Przywróć domyślny układ")); click("Przywróć domyślny układ")
        compose.waitUntil(15_000) { app.graph.appSettings.value!!.layout == io.github.jack4b.leelboxpilot.data.LayoutSettings() }
    }

    @Test fun wlasnyUklad() {
        runBlocking {
            app.graph.settings.updateLayout { it.copy(tabOrder = listOf("REMOTE", "APPS"), hiddenTabs = setOf("FILES", "TOOLS"), startTab = "REMOTE", tabLabels = false, moreKeys = true, shortcuts = false) }
            app.graph.settings.setAccent(io.github.jack4b.leelboxpilot.data.AccentColor.VIOLET)
        }
        app.pairWifi(); app.connect(tv)
        compose.setContent { PilotRoot(app.graph) { PilotUi(emptyFlow()) } }
        waitText("Touchpad"); waitText("Mniej klawiszy")
        compose.onAllNodes(hasText("Dodaj skrót", substring = true)).assertCountEquals(0)
        shot("wlasny-uklad")
        // Ukryta zakładka otwiera się nadal z Pulpitu, a Wstecz wraca na ekran startowy.
        compose.onNode(hasContentDescription("Pulpit")).performClick()
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Raport QA", substring = true)); click("Raport QA")
        waitText("Konsola QA")
    }
    @Test fun modul() { tv.leelbox = true; runBlocking { app.graph.settings.setModule("leelbox_l1", true) }; start(); waitText("Rozpoznano: Leelbox L1"); shot("modul") }
    @Test fun terminalTelefonu() { runBlocking { app.graph.settings.setShizuku(true) }; start("Narzędzia", "Terminal"); waitText("Telefon"); shot("terminal-telefon") }
    @Test fun narzedzia() { start("Narzędzia"); waitText("Debloat"); shot("narzedzia") }
    @Test fun debloat() { start("Narzędzia", "Debloat"); waitText("Najpierw kopia"); shot("debloat-1"); click("Utwórz kopię"); waitText("Kopia bazowa gotowa"); shot("debloat-2") }
    @Test fun qa() { start("Narzędzia", "Konsola QA"); waitText("Wgraj ponownie"); waitText("SnapshotHandler"); shot("qa") }
    @Test fun makra() { start("Narzędzia", "Makra"); waitText("Tryb kina"); shot("makra") }
    @Test fun backup() { start("Narzędzia", "Backup"); waitText("Pobierz wszystkie"); shot("backup") }
    @Test fun pamiec() { start("Narzędzia", "Pamięć i procesy"); waitText("Wolne"); shot("pamiec") }
    @Test fun siec() { start("Narzędzia", "Sieć"); waitText("wystarczy"); shot("siec") }
    @Test fun kodeki() { start("Narzędzia", "Obraz i kodeki"); waitText("Teraz"); shot("kodeki") }
    @Test fun system() { start("Narzędzia", "System"); waitText("Opcje programisty"); shot("system") }

    private fun sampleExif() = PhotoExif(
        takenAtEpochMs = 1_752_515_000_000L,
        takenDisplay = "14.07.2026 · 19:42",
        camera = "Pixel 9 Pro",
        focalLength = "24 mm",
        aperture = "f/1.7",
        shutter = "1/500 s",
        iso = "ISO 64",
        width = 3072,
        height = 4096,
        latitude = 54.352,
        longitude = 18.646,
        locationLabel = "Gdańsk, Polska",
    )

    private fun sampleMediaState(isPhoto: Boolean = false) = MediaCastState(
        queue = listOf(
            CastMediaItem("v1", android.net.Uri.parse("content://gallery/1"), "Wakacje_2026_4K.mp4", "video/mp4", 48_200_000L, CastMediaKind.VIDEO),
            CastMediaItem("p1", android.net.Uri.parse("content://gallery/2"), "Góry_zachód.jpg", "image/jpeg", 4_300_000L, CastMediaKind.PHOTO, exif = sampleExif()),
            CastMediaItem("p2", android.net.Uri.parse("content://gallery/3"), "Plaża_wieczór.heic", "image/heic", 3_100_000L, CastMediaKind.PHOTO, exif = sampleExif().copy(takenAtEpochMs = 1_752_520_000_000L, locationLabel = "Sopot, Polska")),
        ),
        currentIndex = if (isPhoto) 1 else 0,
        transport = CastTransport.CAST,
        targetName = "Salon TV",
        isLoading = false,
        playerState = io.github.jack4b.leelboxpilot.remote.CastPlayerState.PLAYING,
        positionSec = 84.0,
        durationSec = if (isPhoto) null else 252.0,
        slideshow = isPhoto,
        settings = io.github.jack4b.leelboxpilot.data.SlideshowSettings(
            intervalSec = 8,
            fitMode = io.github.jack4b.leelboxpilot.data.SlideFitMode.DIPTYCH,
            showExif = true,
            showMap = true,
        ),
        diptychPartnerIndex = if (isPhoto) 2 else null,
    )

    @Test fun galeriaPusta() {
        start("Narzędzia", "Zdjęcia i filmy na TV")
        waitText("Wybierz z galerii")
        shot("galeria-pusta")
    }

    @Test fun galeriaFilmCiemny() {
        app.graph.mediaCast.setStateForTest(sampleMediaState(isPhoto = false))
        start("Narzędzia", "Zdjęcia i filmy na TV")
        waitText("Wakacje_2026_4K.mp4")
        shot("galeria-film-ciemny")
    }

    @Test @Config(qualifiers = "pl-w411dp-h891dp-notnight-420dpi") fun galeriaZdjecieJasny() {
        runBlocking { app.graph.settings.setTheme(io.github.jack4b.leelboxpilot.data.ThemeMode.LIGHT) }
        app.graph.mediaCast.setStateForTest(sampleMediaState(isPhoto = true))
        start("Narzędzia", "Zdjęcia i filmy na TV")
        waitText("Góry_zachód.jpg")
        shot("galeria-zdjecie-jasny")
    }

    @Test @Config(qualifiers = "pl-w360dp-h640dp-night-320dpi", fontScale = 1.5f) fun galeriaMalyCzcionka() {
        app.graph.mediaCast.setStateForTest(sampleMediaState(isPhoto = true))
        start("Narzędzia", "Zdjęcia i filmy na TV")
        waitText("Góry_zachód.jpg")
        shot("galeria-maly-czcionka")
    }

    @Test fun galeriaPasekPilot() {
        app.graph.mediaCast.setStateForTest(sampleMediaState(isPhoto = false))
        start("Pilot")
        waitText("Wakacje_2026_4K.mp4")
        shot("galeria-pasek-pilot")
    }

    @Test fun galeriaOpcjePokazu() {
        val sample = io.github.jack4b.leelboxpilot.data.SlideshowSettings(
            intervalSec = 8,
            fitMode = io.github.jack4b.leelboxpilot.data.SlideFitMode.BLUR_BG,
            showExif = true,
            showMap = true,
            showClock = true,
            sleepTimerMin = 30,
        )
        compose.setContent {
            io.github.jack4b.leelboxpilot.design.KanapilotTheme(io.github.jack4b.leelboxpilot.design.PilotTheme.DARK) {
                androidx.compose.material3.Surface(color = io.github.jack4b.leelboxpilot.design.PilotColors.surface) {
                    androidx.compose.foundation.layout.Column(
                        androidx.compose.ui.Modifier
                            .verticalScroll(androidx.compose.foundation.rememberScrollState())
                            .padding(16.dp),
                        androidx.compose.foundation.layout.Arrangement.spacedBy(10.dp),
                    ) {
                        io.github.jack4b.leelboxpilot.feature.SlideshowOptionsContent(
                            settings = sample,
                            sleepEndsAtMillis = System.currentTimeMillis() + 24 * 60_000L,
                            onUpdate = {},
                        )
                    }
                }
            }
        }
        waitText("Czas na slajd")
        shot("galeria-opcje")
    }

    @Test @Config(qualifiers = "pl-w360dp-h640dp-night-320dpi", fontScale = 1.5f) fun galeriaOpcjeMaly() {
        val sample = io.github.jack4b.leelboxpilot.data.SlideshowSettings(
            intervalSec = 12,
            fitMode = io.github.jack4b.leelboxpilot.data.SlideFitMode.DIPTYCH,
            showExif = true,
            showMap = true,
        )
        compose.setContent {
            io.github.jack4b.leelboxpilot.design.KanapilotTheme(io.github.jack4b.leelboxpilot.design.PilotTheme.DARK) {
                androidx.compose.material3.Surface(color = io.github.jack4b.leelboxpilot.design.PilotColors.surface) {
                    androidx.compose.foundation.layout.Column(
                        androidx.compose.ui.Modifier
                            .verticalScroll(androidx.compose.foundation.rememberScrollState())
                            .padding(16.dp),
                        androidx.compose.foundation.layout.Arrangement.spacedBy(10.dp),
                    ) {
                        io.github.jack4b.leelboxpilot.feature.SlideshowOptionsContent(
                            settings = sample,
                            sleepEndsAtMillis = null,
                            onUpdate = {},
                        )
                    }
                }
            }
        }
        waitText("Czas na slajd")
        shot("galeria-opcje-maly")
    }

    @Test fun galeriaExifMapa() {
        val item = sampleMediaState(isPhoto = true).current!!
        compose.setContent {
            io.github.jack4b.leelboxpilot.design.KanapilotTheme(io.github.jack4b.leelboxpilot.design.PilotTheme.DARK) {
                androidx.compose.material3.Surface(color = io.github.jack4b.leelboxpilot.design.PilotColors.surface) {
                    androidx.compose.foundation.layout.Column(
                        androidx.compose.ui.Modifier
                            .verticalScroll(androidx.compose.foundation.rememberScrollState())
                            .padding(16.dp),
                        androidx.compose.foundation.layout.Arrangement.spacedBy(12.dp),
                    ) {
                        io.github.jack4b.leelboxpilot.feature.PhotoExifContent(
                            item = item,
                            onOpenMaps = {},
                        )
                    }
                }
            }
        }
        waitText("Otwórz w Mapach")
        shot("galeria-exif-mapa")
    }

    @Test @Config(qualifiers = "pl-w360dp-h640dp-notnight-320dpi", fontScale = 1.5f) fun galeriaExifMapaJasnyMaly() {
        val item = sampleMediaState(isPhoto = true).current!!
        compose.setContent {
            io.github.jack4b.leelboxpilot.design.KanapilotTheme(io.github.jack4b.leelboxpilot.design.PilotTheme.LIGHT) {
                androidx.compose.material3.Surface(color = io.github.jack4b.leelboxpilot.design.PilotColors.surface) {
                    androidx.compose.foundation.layout.Column(
                        androidx.compose.ui.Modifier
                            .verticalScroll(androidx.compose.foundation.rememberScrollState())
                            .padding(16.dp),
                        androidx.compose.foundation.layout.Arrangement.spacedBy(12.dp),
                    ) {
                        io.github.jack4b.leelboxpilot.feature.PhotoExifContent(
                            item = item,
                            onOpenMaps = {},
                        )
                    }
                }
            }
        }
        waitText("Otwórz w Mapach")
        shot("galeria-exif-mapa-maly")
    }

    private fun sampleNowPlaying() = io.github.jack4b.leelboxpilot.tools.TvNowPlaying(
        packageName = "ar.tvplayer.tv",
        title = "Canal+ Sport · Real Madryt – Bayern",
        subtitle = "Liga Mistrzów UEFA · 1/4 finału, rewanż",
        state = io.github.jack4b.leelboxpilot.tools.TvPlaybackState.PLAYING,
        active = true,
        positionMs = 4_360_000L,
        durationMs = 6_300_000L,
        capturedAtNanos = System.nanoTime(),
        capturedAtWallMs = 1_752_524_400_000L,
    )

    @Test fun terazPilotWariantA() {
        runBlocking {
            app.graph.settings.setNowPlaying(
                io.github.jack4b.leelboxpilot.data.NowPlayingSettings(
                    enabled = true,
                    style = io.github.jack4b.leelboxpilot.data.NowPlayingStyle.REMOTE,
                ),
            )
        }
        app.graph.nowPlaying.setStateForTest(sampleNowPlaying())
        start("Pilot")
        waitText("Canal+ Sport")
        shot("teraz-pilot-a")
    }

    @Test fun terazPulpitWariantC() {
        runBlocking {
            app.graph.settings.setNowPlaying(
                io.github.jack4b.leelboxpilot.data.NowPlayingSettings(
                    enabled = true,
                    style = io.github.jack4b.leelboxpilot.data.NowPlayingStyle.EVERYWHERE,
                ),
            )
        }
        app.graph.nowPlaying.setStateForTest(sampleNowPlaying())
        start("Pulpit")
        waitText("Canal+ Sport")
        shot("teraz-pulpit-c")
    }

    @Test fun terazPasekWariantC() {
        runBlocking {
            app.graph.settings.setNowPlaying(
                io.github.jack4b.leelboxpilot.data.NowPlayingSettings(
                    enabled = true,
                    style = io.github.jack4b.leelboxpilot.data.NowPlayingStyle.EVERYWHERE,
                ),
            )
        }
        app.graph.nowPlaying.setStateForTest(sampleNowPlaying())
        start("Narzędzia")
        waitText("Canal+ Sport")
        shot("teraz-pasek-c")
    }

    @Test fun terazArkusz() {
        val sample = sampleNowPlaying()
        compose.setContent {
            io.github.jack4b.leelboxpilot.design.KanapilotTheme(io.github.jack4b.leelboxpilot.design.PilotTheme.DARK) {
                androidx.compose.material3.Surface(color = io.github.jack4b.leelboxpilot.design.PilotColors.surface) {
                    androidx.compose.foundation.layout.Column(
                        androidx.compose.ui.Modifier
                            .verticalScroll(androidx.compose.foundation.rememberScrollState())
                            .padding(16.dp),
                        androidx.compose.foundation.layout.Arrangement.spacedBy(12.dp),
                    ) {
                        io.github.jack4b.leelboxpilot.feature.NowPlayingSheetContent(
                            session = sample,
                            appName = "TiviMate",
                            kind = TvPlayerKind.LIVE_TV,
                            icon = io.github.jack4b.leelboxpilot.design.R.drawable.ic_live_tv,
                            onKey = {},
                        )
                    }
                }
            }
        }
        waitText("Canal+ Sport")
        shot("teraz-arkusz")
    }

    @Test @Config(qualifiers = "pl-w360dp-h640dp-notnight-320dpi", fontScale = 1.5f) fun terazArkuszMalyJasny() {
        val sample = sampleNowPlaying()
        compose.setContent {
            io.github.jack4b.leelboxpilot.design.KanapilotTheme(io.github.jack4b.leelboxpilot.design.PilotTheme.LIGHT) {
                androidx.compose.material3.Surface(color = io.github.jack4b.leelboxpilot.design.PilotColors.surface) {
                    androidx.compose.foundation.layout.Column(
                        androidx.compose.ui.Modifier
                            .verticalScroll(androidx.compose.foundation.rememberScrollState())
                            .padding(16.dp),
                        androidx.compose.foundation.layout.Arrangement.spacedBy(12.dp),
                    ) {
                        io.github.jack4b.leelboxpilot.feature.NowPlayingSheetContent(
                            session = sample,
                            appName = "TiviMate",
                            kind = TvPlayerKind.LIVE_TV,
                            icon = io.github.jack4b.leelboxpilot.design.R.drawable.ic_live_tv,
                            onKey = {},
                        )
                    }
                }
            }
        }
        waitText("Canal+ Sport")
        shot("teraz-arkusz-maly")
    }

    @Test fun terazUstawienia() {
        compose.setContent {
            io.github.jack4b.leelboxpilot.design.KanapilotTheme(io.github.jack4b.leelboxpilot.design.PilotTheme.DARK) {
                androidx.compose.material3.Surface(color = io.github.jack4b.leelboxpilot.design.PilotColors.surface) {
                    androidx.compose.foundation.layout.Column(
                        androidx.compose.ui.Modifier
                            .verticalScroll(androidx.compose.foundation.rememberScrollState())
                            .padding(16.dp),
                        androidx.compose.foundation.layout.Arrangement.spacedBy(12.dp),
                    ) {
                        io.github.jack4b.leelboxpilot.feature.NowPlayingSettingsContent(
                            settings = io.github.jack4b.leelboxpilot.data.NowPlayingSettings(
                                enabled = true,
                                style = io.github.jack4b.leelboxpilot.data.NowPlayingStyle.BOTH,
                            ),
                            hasAdb = true,
                            onUpdate = {},
                            onDiagnose = { "" },
                            initialDiagnostic = "package=ar.tvplayer.tv\nactive=true\nstate=PLAYING\ntitle=Canal+ Sport\nduration=6300000 ms",
                        )
                    }
                }
            }
        }
        waitText("Gdzie wyświetlać")
        shot("teraz-ustawienia")
    }
}
