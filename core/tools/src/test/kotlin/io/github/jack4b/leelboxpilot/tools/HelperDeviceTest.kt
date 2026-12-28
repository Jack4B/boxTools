package io.github.jack4b.leelboxpilot.tools

import io.github.jack4b.leelboxpilot.adb.AdbConnection
import io.github.jack4b.leelboxpilot.adb.shell
import kotlinx.coroutines.delay
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/** Wymaga aplikacji `:tv-probe`, która loguje treść pola i zdarzenia wejścia. */
class HelperDeviceTest {
    private fun withHelper(block: suspend (AdbConnection, TvHelper) -> Unit) = withDevice { c ->
        val binary = System.getenv("TV_HELPER_APK")
        assumeTrue("brak TV_HELPER_APK", binary != null)
        c.shell("logcat -c; am start -W --activity-clear-task -n com.example.probe/.Main; input keyevent 224", 60_000)
        // Na emulatorze bez KVM okno pojawia się długo po `am start`.
        var checks = 0
        while ("com.example.probe" !in c.shell("dumpsys window | grep mCurrentFocus").stdout && checks++ < 120) delay(500)
        TvHelper.start(c, File(binary!!).readBytes()).use { block(c, it) }
    }

    private suspend fun AdbConnection.probe(condition: (List<String>) -> Boolean): List<String> {
        var lines = emptyList<String>()
        repeat(40) {
            lines = shell("logcat -d -v raw -s Probe:I").stdout.lines()
            if (condition(lines)) return lines
            delay(250)
        }
        return lines
    }

    @Test fun `polski tekst emoji i schowek`() = withHelper { c, h ->
        h.setClipboard("wcześniejszy schowek")
        // Pisanie na żywo: znak po znaku, na przemian z mapy klawiszy i przez wklejanie.
        "Zażółć gęślą jaźń ".forEach { h.text(it.toString()) }
        h.text("🎬 i % s %s '\"$")
        val expected = "Zażółć gęślą jaźń 🎬 i % s %s '\"$"
        val lines = c.probe { "TEXT[$expected]" in it }
        assertTrue(lines.takeLast(3).toString(), "TEXT[$expected]" in lines)
        assertEquals("wcześniejszy schowek", h.clipboard())

        val long = "Długi tekst z wieloma słowami. ".repeat(60)
        h.text(long)
        assertTrue("TEXT[$expected$long]" in c.probe { "TEXT[$expected$long]" in it })
    }

    @Test fun `kasowanie po poprawce autokorekty`() = withHelper { c, h ->
        h.text("gesla")
        val delta = TextInput.delta("gesla", "gęślą")
        h.text(delta)
        assertTrue("TEXT[gęślą]" in c.probe { "TEXT[gęślą]" in it })
    }

    @Test fun `przytrzymanie powtarza klawisz i konczy sie po puszczeniu`() = withHelper { c, h ->
        h.key(Keys.OK, KeyAction.DOWN)
        delay(900)
        h.key(Keys.OK, KeyAction.UP)
        // W polu tekstowym OK przejmuje klawiatura ekranowa TV, dlatego sprawdzamy klawisze, zanim do niej trafią.
        val lines = c.probe { l -> l.any { it.startsWith("PRE 23 a1") } }.filter { it.startsWith("PRE 23") }
        assertEquals(lines.toString(), "PRE 23 a0 r0 longfalse", lines.first())
        assertTrue(lines.toString(), "PRE 23 a0 r1 longtrue" in lines)
        assertEquals(lines.toString(), "PRE 23 a1 r0 longfalse", lines.last())
    }

    @Test fun `przytrzymanie OK na przycisku to dlugie klikniecie`() = withHelper { c, h ->
        c.shell("logcat -c; am start -W --activity-clear-task -n com.example.probe/.Main --ez button true", 60_000)
        c.probe { "FOCUS true" in it }
        h.key(Keys.OK, KeyAction.DOWN)
        delay(900)
        h.key(Keys.OK, KeyAction.UP)
        val all = c.probe { l -> l.any { it.startsWith("KEY 23 a1") } }
        assertTrue(all.toString(), "KEY 23 a0 r1 longtrue" in all && all.last { it.startsWith("KEY 23") }.startsWith("KEY 23 a1"))
        assertEquals(all.toString(), 1, all.count { it == "LONGCLICK" })
        assertTrue(all.toString(), "CLICK" !in all)
    }

    @Test fun `mysz i dotyk docieraja do aplikacji`() = withHelper { c, h ->
        assertTrue("uhid niedostępny", h.hasMouse)
        repeat(30) { h.mouse(12, 6); delay(40) }
        h.mouse(0, 0, pressed = true)
        h.mouse(0, 0, pressed = false)
        h.touch(TouchAction.DOWN, 500f, 300f)
        h.touch(TouchAction.UP, 500f, 300f)
        val lines = c.probe { l -> l.any { "src2002" in it } && l.any { "x500 y300" in it } }
        assertTrue(lines.toString(), lines.any { "src2002" in it })
        assertTrue(lines.toString(), lines.any { it.startsWith("TOUCH 0 src1002 x500 y300") })
    }

    @Test fun `nazwy i ikony aplikacji`() = withHelper { _, h ->
        val apps = h.apps()
        assertTrue(apps.any { it.packageName == "com.example.probe" && it.label == "Probe" && it.onPhoneLauncher })
        assertTrue(apps.any { it.packageName == "com.google.android.youtube.tv" && it.onTvLauncher })
        val png = h.icon("com.google.android.youtube.tv")
        assertEquals(listOf(0x89, 0x50, 0x4e, 0x47), png.take(4).map { it.toInt() and 0xff })
    }
}
