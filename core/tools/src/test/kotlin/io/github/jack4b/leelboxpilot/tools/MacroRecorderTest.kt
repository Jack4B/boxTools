package io.github.jack4b.leelboxpilot.tools

import io.github.jack4b.leelboxpilot.tools.MacroStep.Key
import io.github.jack4b.leelboxpilot.tools.MacroStep.Launch
import io.github.jack4b.leelboxpilot.tools.MacroStep.Wait
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MacroRecorderTest {
    private val home = "com.example.home"
    private val tivimate = "ar.tvplayer.tv"
    private val recorder = MacroRecorder(home)

    private fun keys(vararg pressed: Pair<Int, Long>) = pressed.forEach { (code, at) -> recorder.key(code, false, at) }

    @Test fun `droga przez ekran glowny zamienia sie w uruchomienie`() {
        recorder.app("com.google.android.youtube.tv", 0)
        keys(Keys.HOME to 100)
        recorder.app(home, 1_000)
        keys(Keys.RIGHT to 2_000, Keys.DOWN to 2_500, Keys.OK to 3_000)
        recorder.app(tivimate, 4_000)
        assertEquals(listOf(Launch(tivimate)), recorder.steps())
    }

    @Test fun `klawisze w aplikacji zostaja nawet gdy TV odpowiada z opoznieniem`() {
        keys(Keys.HOME to 0)
        recorder.app(home, 1_000)
        // Drugi OK trafił już do aplikacji, choć jeszcze o niej nie wiedzieliśmy.
        keys(Keys.RIGHT to 1_500, Keys.OK to 2_000, Keys.OK to 8_000)
        recorder.app(tivimate, 8_100)
        keys(Keys.CHANNEL_UP to 8_300)
        assertEquals(listOf(Launch(tivimate), Wait(6_000), Key(Keys.OK), Key(Keys.CHANNEL_UP)), recorder.steps())
    }

    @Test fun `zimna aplikacja dostaje czas na start a dlugi namysl jest skracany`() {
        keys(Keys.HOME to 0); recorder.app(home, 500); keys(Keys.OK to 1_000); recorder.app(tivimate, 2_000)
        keys(Keys.OK to 2_200, Keys.DOWN to 60_000)
        assertEquals(listOf(Launch(tivimate), Wait(3_000), Key(Keys.OK), Wait(10_000), Key(Keys.DOWN)), recorder.steps())
    }

    @Test fun `dwie aplikacje po kolei`() {
        keys(Keys.HOME to 0); recorder.app(home, 500); keys(Keys.OK to 1_000); recorder.app(tivimate, 1_500)
        keys(Keys.PLAY_PAUSE to 2_000, Keys.BACK to 2_400)
        recorder.app(home, 3_000)
        keys(Keys.LEFT to 3_500, Keys.OK to 4_000)
        recorder.app("com.example.b", 5_000)
        assertEquals(listOf(Launch(tivimate), Wait(3_000), Key(Keys.PLAY_PAUSE), Key(Keys.BACK), Wait(1_500), Launch("com.example.b")), recorder.steps())
    }

    @Test fun `aplikacja otwarta skrotem albo pilotem od boxa`() {
        keys(Keys.HOME to 0); recorder.app(home, 500); recorder.app(tivimate, 1_500)
        assertEquals(listOf(Launch(tivimate)), recorder.steps())
        recorder.app("com.example.b", 20_000)
        assertEquals(listOf(Launch(tivimate), Wait(10_000), Launch("com.example.b")), recorder.steps())
    }

    @Test fun `aplikacja otwarta z innej aplikacji zostaje przy klawiszach`() {
        keys(Keys.HOME to 0); recorder.app(home, 500); keys(Keys.OK to 1_000); recorder.app(tivimate, 1_500)
        keys(Keys.OK to 6_000); recorder.app("org.videolan.vlc", 7_000)
        assertEquals(listOf(Launch(tivimate), Wait(5_000), Key(Keys.OK)), recorder.steps())
    }

    @Test fun `samo wyjscie na ekran glowny to nie makro`() {
        assertEquals(emptyList<MacroStep>(), recorder.steps())
        keys(Keys.HOME to 0); recorder.app(home, 500)
        assertEquals(emptyList<MacroStep>(), recorder.steps())
        recorder.key(Keys.OK, true, 1_000)
        assertTrue(recorder.isOpening(2_000)); assertFalse(recorder.isOpening(9_000))
        assertEquals(listOf(Key(Keys.HOME), Wait(1_000), Key(Keys.OK, hold = true)), recorder.steps())
    }

    @Test fun `widoczna aplikacja z roznych Androidow`() {
        assertEquals("com.a.b", MacroRecorder.parseForeground("    mResumedActivity: ActivityRecord{abc u0 com.a.b/.Main t5}"))
        assertEquals(tivimate, MacroRecorder.parseForeground("  topResumedActivity=ActivityRecord{1f u0 $tivimate/.ui.MainActivity t12}"))
        assertNull(MacroRecorder.parseForeground("")); assertNull(MacroRecorder.parseForeground("  topResumedActivity=null"))
    }

    @Test fun `dlugie nacisniecie i stare makra`() {
        assertEquals("input keyevent --longpress 23", Key(Keys.OK, hold = true).preview)
        assertEquals("input keyevent 23", Key(Keys.OK).preview)
        assertEquals(listOf(Key(3)), Macro.decode("""{"name":"x","steps":[{"type":"key","code":3}]}""").steps)
        assertEquals("aplikacja jeszcze nie wybrana", null, Launch("").preview)
    }
}
