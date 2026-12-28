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
    private fun withHelper(button: Boolean = false, block: suspend (AdbConnection, TvHelper) -> Unit) = withDevice { c ->
        val binary = System.getenv("TV_HELPER_APK")
        assumeTrue("brak TV_HELPER_APK", binary != null)
        c.mark()
        c.shell("input keyevent 224; am start -W --activity-clear-task -n com.example.probe/.Main --ez button $button", 60_000)
        // Na emulatorze bez KVM okno pojawia się długo po `am start`.
        var checks = 0
        while ("com.example.probe" !in c.shell("dumpsys window | grep mCurrentFocus").stdout && checks++ < 120) delay(500)
        TvHelper.start(c, File(binary!!).readBytes()).use { block(c, it) }
    }

    /** Początek nowego fragmentu dziennika. `logcat -c` na części systemów niczego nie czyści. */
    private suspend fun AdbConnection.mark() {
        start = "MARK ${System.nanoTime()}"
        shell("log -p i -t Probe '$start'")
    }

    private var start = ""

    private suspend fun AdbConnection.probe(condition: (List<String>) -> Boolean): List<String> {
        var lines = emptyList<String>()
        repeat(40) {
            lines = shell("logcat -d -v raw -s Probe:I").stdout.lines().run { drop(lastIndexOf(start) + 1) }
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
        assertTrue(lines.joinToString("\n"), "TEXT[$expected]" in lines)
        assertEquals("wcześniejszy schowek", h.clipboard())

        val long = "Długi tekst z wieloma słowami. ".repeat(60)
        h.text(long)
        assertTrue("TEXT[$expected$long]" in c.probe { "TEXT[$expected$long]" in it })
    }

    @Test fun `najszybsze pisanie nie przestawia liter`() = withHelper { c, h ->
        val pangram = "Pchnąć w tę łódź jeża lub ośm skrzyń fig. "
        var expected = ""
        repeat(4) { round ->
            pangram.forEach { h.text(it.toString()) }
            // Poprawka z telefonu w środku pisania: kasowanie i nowe słowo.
            h.text("gesla")
            h.text(TextInput.delta("gesla", "gęślą "))
            expected += pangram + "gęślą "
            val lines = c.probe { "TEXT[$expected]" in it }
            assertTrue("próba $round\n" + lines.joinToString("\n"), "TEXT[$expected]" in lines)
        }
    }

    @Test fun `polskie litery w tempie czlowieka`() = withHelper { c, h ->
        delay(2_000)
        "Zażółć gęślą jaźń ".forEach { h.text(it.toString()); delay(90) }
        val lines = c.probe { "TEXT[Zażółć gęślą jaźń ]" in it }
        assertTrue(lines.joinToString("\n"), "TEXT[Zażółć gęślą jaźń ]" in lines)
    }

    @Test fun `kasowanie po poprawce autokorekty`() = withHelper { c, h ->
        h.text("gesla")
        val delta = TextInput.delta("gesla", "gęślą")
        h.text(delta)
        assertTrue("TEXT[gęślą]" in c.probe { "TEXT[gęślą]" in it })
    }

    /** Trzyma OK przez 900 ms i sprawdza, że okno na TV dostało pełną sekwencję. */
    private suspend fun hold(c: AdbConnection, h: TvHelper): List<String> {
        h.key(Keys.OK, KeyAction.DOWN)
        delay(900)
        h.key(Keys.OK, KeyAction.UP)
        // PRE to klawisze przed klawiaturą ekranową TV, która w polu tekstowym zabiera OK dla siebie.
        val all = c.probe { l -> l.any { it.startsWith("PRE 23 a1") } }
        val lines = all.filter { it.startsWith("PRE 23") }
        assertEquals(all.toString(), "PRE 23 a0 r0 longfalse", lines.firstOrNull())
        assertEquals(all.toString(), 1, lines.count { it == "PRE 23 a0 r1 longtrue" })
        assertEquals(all.toString(), "PRE 23 a1 r0 longfalse", lines.last())
        return all
    }

    @Test fun `przytrzymanie powtarza klawisz i konczy sie po puszczeniu`() = withHelper { c, h -> hold(c, h) }

    @Test fun `przytrzymanie OK na przycisku to jedno dlugie klikniecie`() = withHelper(button = true) { c, h ->
        c.probe { "FOCUS true" in it }
        repeat(5) { round ->
            c.mark()
            hold(c, h)
            val all = c.probe { "LONGCLICK" in it }
            assertEquals("próba $round: $all", 1, all.count { it == "LONGCLICK" })
            assertTrue("próba $round: $all", "CLICK" !in all)
        }
    }

    @Test fun `przytrzymanie dociera od razu po zmianie okna`() = withHelper { c, h ->
        c.mark()
        c.shell("am start -W --activity-clear-task -n com.example.probe/.Main --ez button true", 60_000)
        c.probe { "FOCUS true" in it }
        println("Po zmianie okna: ${hold(c, h)}")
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
        val png = h.icon(apps.first { it.onTvLauncher }.packageName)
        assertEquals(listOf(0x89, 0x50, 0x4e, 0x47), png.take(4).map { it.toInt() and 0xff })
    }
}
