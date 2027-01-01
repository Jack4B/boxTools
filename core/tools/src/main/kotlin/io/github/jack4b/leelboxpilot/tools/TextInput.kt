package io.github.jack4b.leelboxpilot.tools

import java.text.BreakIterator
import java.text.Normalizer

/** Zmiana potrzebna, by tekst na TV dogonił pole na telefonie. Zakłada kursor na końcu pola. */
data class TextDelta(val deletions: Int, val insertion: String) {
    val isEmpty get() = deletions == 0 && insertion.isEmpty()
}

object TextInput {
    /**
     * Liczy, ile znaków skasować i co dopisać. Dzięki temu autokorekta, pisanie przesuwaniem i dyktowanie
     * działają tak samo jak zwykłe klawisze: każda zmiana to nowa treść pola.
     */
    fun delta(old: String, new: String): TextDelta {
        var common = old.commonPrefixWith(new).length
        // Cięcie w środku znaku złożonego (emoji, litera z ogonkiem w NFD) zepsułoby go po obu stronach.
        while (common > 0 && !(isBoundary(old, common) && isBoundary(new, common))) common--
        return TextDelta(countCharacters(old.substring(common)), new.substring(common))
    }

    private fun isBoundary(text: String, index: Int): Boolean =
        BreakIterator.getCharacterInstance().run { setText(text); isBoundary(index) }

    private fun countCharacters(text: String): Int {
        val iterator = BreakIterator.getCharacterInstance().apply { setText(text) }
        var count = 0
        while (iterator.next() != BreakIterator.DONE) count++
        return count
    }

    /** Czy samo `input text` potrafi to wpisać. */
    fun isPlain(text: String) = text.all { it in ' '..'~' || it == '\n' || it == '\t' }

    /** Zamienia polskie i inne znaki diakrytyczne na podstawowe, a resztę usuwa. */
    fun toPlain(text: String): String {
        val special = mapOf('ł' to "l", 'Ł' to "L", 'ß' to "ss", '„' to "\"", '”' to "\"", '“' to "\"", '’' to "'", '‘' to "'", '–' to "-", '—' to "-", '…' to "...", '\u00a0' to " ")
        val expanded = buildString { text.forEach { append(special[it] ?: it.toString()) } }
        return Normalizer.normalize(expanded, Normalizer.Form.NFD).filter { it in ' '..'~' || it == '\n' || it == '\t' }
    }

    /** Polecenia `input` dla tekstu z samych znaków podstawowych. */
    fun commands(text: String): List<String> = buildList {
        require(isPlain(text)) { "Tekst wymaga pomocnika" }
        val run = StringBuilder()
        fun flush() {
            if (run.isNotEmpty()) add("input text " + Shell.quote(run.toString()))
            run.clear()
        }
        text.forEachIndexed { index, c ->
            when (c) {
                '\n' -> { flush(); add("input keyevent ${Keys.ENTER}") }
                '\t' -> { flush(); add("input keyevent ${Keys.TAB}") }
                else -> {
                    // „%s” oznacza dla `input` spację, więc rozdzielamy te znaki.
                    if (c == 's' && index > 0 && text[index - 1] == '%') flush()
                    run.append(c)
                    if (run.length >= 100) flush()
                }
            }
        }
        flush()
    }
}

/** Kody z android.view.KeyEvent używane przez pilota. */
object Keys {
    const val HOME = 3
    const val BACK = 4
    const val UP = 19
    const val DOWN = 20
    const val LEFT = 21
    const val RIGHT = 22
    const val OK = 23
    const val VOLUME_UP = 24
    const val VOLUME_DOWN = 25
    const val POWER = 26
    const val TAB = 61
    const val ENTER = 66
    const val DELETE = 67
    const val MENU = 82
    const val PLAY_PAUSE = 85
    const val STOP = 86
    const val NEXT = 87
    const val PREVIOUS = 88
    const val REWIND = 89
    const val FAST_FORWARD = 90
    const val MOVE_END = 123
    const val MUTE = 164
    const val INFO = 165
    const val CHANNEL_UP = 166
    const val CHANNEL_DOWN = 167
    const val GUIDE = 172
    const val CAPTIONS = 175
    const val SETTINGS = 176
    const val INPUT_SOURCE = 178
    const val APP_SWITCH = 187
    const val ASSIST = 219
    const val AUDIO_TRACK = 222
    const val SLEEP = 223
    const val WAKEUP = 224
    const val LAST_CHANNEL = 229
    const val SEARCH = 84
    const val HDMI_1 = 243
    const val HDMI_2 = 244
    const val HDMI_3 = 245
    const val HDMI_4 = 246

    /**
     * Włącznik bez klawisza POWER. Jego przytrzymanie otwiera okno wyłączania, a gdy w tej chwili coś zamknie okna,
     * Android 12 restartuje cały system (ShutdownThread.CloseDialogReceiver).
     */
    const val POWER_COMMAND = "if dumpsys power | grep -q mWakefulness=Awake; then input keyevent $SLEEP; else input keyevent $WAKEUP; fi"

    /** Naciśnięcie klawisza jako polecenie powłoki. */
    fun command(code: Int) = if (code == POWER) POWER_COMMAND else "input keyevent $code"
}
