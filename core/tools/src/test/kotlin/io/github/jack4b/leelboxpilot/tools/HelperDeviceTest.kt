package io.github.jack4b.leelboxpilot.tools

import io.github.jack4b.leelboxpilot.adb.shell
import kotlinx.coroutines.delay
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/** Wymaga aplikacji `:tv-probe`, która loguje treść pola i zdarzenia wejścia. */
class HelperDeviceTest {
    private fun withHelper(button: Boolean = false, block: suspend (Probe, TvHelper) -> Unit) = withDevice { c ->
        val binary = System.getenv("TV_HELPER_APK")
        assumeTrue("brak TV_HELPER_APK", binary != null)
        val probe = Probe(c)
        probe.open(button)
        TvHelper.start(c, File(binary!!).readBytes()).use { block(probe, it) }
    }

    @Test fun `polski tekst emoji i schowek`() = withHelper { p, h ->
        h.setClipboard("wcześniejszy schowek")
        // Pisanie na żywo: znak po znaku, na przemian z mapy klawiszy i przez wklejanie.
        "Zażółć gęślą jaźń ".forEach { h.text(it.toString()) }
        h.text("🎬 i % s %s '\"$")
        val expected = "Zażółć gęślą jaźń 🎬 i % s %s '\"$"
        val lines = p.lines { "TEXT[$expected]" in it }
        assertTrue(lines.joinToString("\n"), "TEXT[$expected]" in lines)
        assertEquals("wcześniejszy schowek", h.clipboard())

        val long = "Długi tekst z wieloma słowami. ".repeat(60)
        h.text(long)
        assertTrue("TEXT[$expected$long]" in p.lines { "TEXT[$expected$long]" in it })
    }

    @Test fun `co teraz gra na TV`() = withHelper { p, h ->
        p.open(media = true)
        // Zapas na powolny emulator. Pozycja musi uwzględniać czas, który minął od zgłoszenia jej przez odtwarzacz.
        fun check(s: TvNowPlaying?, source: String) {
            assertTrue("$source: $s", s != null && s.isPlaying && s.positionMs in 605_000L..720_000L)
            assertEquals(source, "Kanał 1", s!!.title)
        }
        val dump = p.connection.shell(MediaSessions.COMMAND).stdout
        check(MediaSessions.parse(dump).firstOrNull { it.packageName == "com.example.probe" }, "dumpsys\n$dump")

        val sdk = System.getenv("ADB_TEST_SDK")?.toIntOrNull() ?: 31
        val sessions = try {
            h.media()
        } catch (e: HelperException) {
            // Dopiero od Androida 12 powłoka może czytać sesje. Starszym zostaje dumpsys.
            if (sdk >= 31) throw e else return@withHelper
        }
        val session = sessions.firstOrNull { it.packageName == "com.example.probe" }
        check(session, "pomocnik $sessions")
        assertEquals("Wiadomości, wydanie główne", session!!.subtitle)
        assertEquals(3_600_000L, session.durationMs)
    }

    @Test fun `najszybsze pisanie nie przestawia liter`() = withHelper { p, h ->
        val pangram = "Pchnąć w tę łódź jeża lub ośm skrzyń fig. "
        var expected = ""
        repeat(4) { round ->
            pangram.forEach { h.text(it.toString()) }
            // Poprawka z telefonu w środku pisania: kasowanie i nowe słowo.
            h.text("gesla")
            h.text(TextInput.delta("gesla", "gęślą "))
            expected += pangram + "gęślą "
            val lines = p.lines { "TEXT[$expected]" in it }
            assertTrue("próba $round\n" + lines.joinToString("\n"), "TEXT[$expected]" in lines)
        }
    }

    @Test fun `polskie litery w tempie czlowieka`() = withHelper { p, h ->
        delay(2_000)
        "Zażółć gęślą jaźń ".forEach { h.text(it.toString()); delay(90) }
        val lines = p.lines { "TEXT[Zażółć gęślą jaźń ]" in it }
        assertTrue(lines.joinToString("\n"), "TEXT[Zażółć gęślą jaźń ]" in lines)
    }

    @Test fun `kasowanie po poprawce autokorekty`() = withHelper { p, h ->
        h.text("gesla")
        val delta = TextInput.delta("gesla", "gęślą")
        h.text(delta)
        assertTrue("TEXT[gęślą]" in p.lines { "TEXT[gęślą]" in it })
    }

    /** Trzyma OK przez 900 ms i sprawdza, że okno na TV dostało pełną sekwencję. */
    private suspend fun hold(p: Probe, h: TvHelper): List<String> {
        h.key(Keys.OK, KeyAction.DOWN)
        delay(900)
        h.key(Keys.OK, KeyAction.UP)
        // PRE to klawisze przed klawiaturą ekranową TV, która w polu tekstowym zabiera OK dla siebie.
        val all = p.lines { l -> l.any { it.startsWith("PRE 23 a1") } }
        val lines = all.filter { it.startsWith("PRE 23") }
        assertEquals(all.toString(), "PRE 23 a0 r0 longfalse", lines.firstOrNull())
        assertEquals(all.toString(), 1, lines.count { it == "PRE 23 a0 r1 longtrue" })
        assertEquals(all.toString(), "PRE 23 a1 r0 longfalse", lines.last())
        return all
    }

    @Test fun `przytrzymanie powtarza klawisz i konczy sie po puszczeniu`() = withHelper { p, h -> hold(p, h) }

    @Test fun `przytrzymanie OK na przycisku to jedno dlugie klikniecie`() = withHelper(button = true) { p, h ->
        p.lines { "FOCUS true" in it }
        repeat(5) { round ->
            p.mark()
            hold(p, h)
            val all = p.lines { "LONGCLICK" in it }
            assertEquals("próba $round: $all", 1, all.count { it == "LONGCLICK" })
            assertTrue("próba $round: $all", "CLICK" !in all)
        }
    }

    @Test fun `przytrzymanie dociera od razu po zmianie okna`() = withHelper { p, h ->
        p.open(button = true)
        p.lines { "FOCUS true" in it }
        println("Po zmianie okna: ${hold(p, h)}")
    }

    @Test fun `mysz i dotyk docieraja do aplikacji`() = withHelper { p, h ->
        assertTrue("uhid niedostępny", h.hasMouse)
        repeat(30) { h.mouse(12, 6); delay(40) }
        h.mouse(0, 0, pressed = true)
        h.mouse(0, 0, pressed = false)
        h.touch(TouchAction.DOWN, 500f, 300f)
        h.touch(TouchAction.UP, 500f, 300f)
        val lines = p.lines { l -> l.any { "src2002" in it } && l.any { "x500 y300" in it } }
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
