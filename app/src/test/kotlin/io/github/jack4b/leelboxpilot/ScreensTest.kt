package io.github.jack4b.leelboxpilot

import android.os.Looper
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.performClick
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
    protected val tv = FakeTv()

    @After fun close() = tv.close()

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
    @Test fun pilot() { start("Pilot"); waitText("Touchpad"); shot("pilot") }
    @Test fun klawiatura() { start("Pilot"); waitText("Klawiatura"); click("Klawiatura"); waitText("Schowek"); shot("klawiatura") }
    @Test fun touchpad() { start("Pilot"); waitText("Touchpad"); click("Touchpad"); waitText("Dwa palce"); shot("touchpad") }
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
    @Test fun powitanie() { compose.setContent { PilotRoot(app.graph) { PilotUi(emptyFlow()) } }; waitText("Leelbox"); shot("powitanie") }
}

class ToolScreensTest : ScreenTest() {
    @Test fun ustawienia() {
        start()
        compose.onNode(hasContentDescription("Ustawienia")).performClick()
        waitText("Wygląd"); shot("ustawienia")
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Moduł Leelbox L1")); shot("ustawienia-dodatki")
        click("Moduł Leelbox L1")
        compose.waitUntil(15_000) { app.graph.appSettings.value?.leelboxModule == true }
    }
    @Test fun modulLeelbox() { runBlocking { app.graph.settings.setLeelboxModule(true) }; start(); waitText("Leelbox L1 rozpoznany"); shot("modul-leelbox") }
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
}
