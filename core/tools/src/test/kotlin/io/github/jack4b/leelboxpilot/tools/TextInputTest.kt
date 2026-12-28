package io.github.jack4b.leelboxpilot.tools

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.TimeUnit

class TextInputTest {
    @Test fun `roznica tekstu`() {
        assertEquals(TextDelta(0, "a"), TextInput.delta("", "a"))
        assertEquals(TextDelta(3, ""), TextInput.delta("abc", ""))
        assertEquals(TextDelta(4, "ęślą"), TextInput.delta("gesla", "gęślą"))
        assertEquals(TextDelta(1, "👩‍💻"), TextInput.delta("ok 👩‍🚀", "ok 👩‍💻"))
        assertTrue(TextInput.delta("tak", "tak").isEmpty)
        // Zastosowanie różnicy zawsze daje nowy tekst.
        val words = listOf("", "za", "zażółć", "zażółć gęślą", "zażalenie", "z")
        for (a in words) for (b in words) {
            val d = TextInput.delta(a, b)
            assertEquals(b, a.dropLast(d.deletions) + d.insertion)
        }
    }

    @Test fun `tekst bez pomocnika`() {
        assertEquals("Zazolc gesla jazn", TextInput.toPlain("Zażółć gęślą jaźń"))
        assertFalse(TextInput.isPlain("ą"))
        assertEquals(listOf("input text 'a'\\''b'", "input keyevent 66", "input text '100%'", "input text 's'"), TextInput.commands("a'b\n100%s"))
        assertThrows(IllegalArgumentException::class.java) { TextInput.commands("ą") }
    }

    @Test fun `cytowanie wytrzymuje zlosliwe nazwy`() {
        val nasty = listOf("a b", "'; rm -rf /; '", "\$(reboot)", "`id`", "a\nb", "-rf", "\\", "\"", "*", "zażółć")
        nasty.forEach { value ->
            val process = ProcessBuilder("sh").start()
            process.outputStream.use { it.write("printf %s ${Shell.quote(value)}".encodeToByteArray()) }
            assertEquals(value, process.inputStream.readBytes().decodeToString())
            process.waitFor(5, TimeUnit.SECONDS)
        }
        listOf("", "a;b", "a b", "a/../b", "-r", ".a", "a..b", "a\n", "1a.b").forEach { assertFalse(it, Shell.isPackageName(it)) }
        assertTrue(Shell.isPackageName("com.example.app_2"))
        assertThrows(IllegalArgumentException::class.java) { Shell.path("sdcard") }
        assertThrows(IllegalArgumentException::class.java) { Shell.component("com.a/.B;reboot") }
        assertEquals("'com.a/.B\$C'", Shell.component("com.a/.B\$C"))
    }
}
