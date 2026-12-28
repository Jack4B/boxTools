package io.github.jack4b.leelboxpilot.remote

import io.github.jack4b.leelboxpilot.tools.Keys

/**
 * Pilot Bluetooth w standardzie HID, takim jak w zwykłych pilotach i klawiaturach: opis urządzenia i raporty.
 * Raport 1 to klawiatura, 2 klawisze multimedialne, 3 mysz.
 */
object HidRemote {
    const val KEYBOARD = 1
    const val CONSUMER = 2
    const val MOUSE = 3

    class Report(val id: Int, val data: ByteArray)

    val DESCRIPTOR: ByteArray = bytes(
        // Klawiatura: 8 modyfikatorów, bajt zapasowy, 6 klawiszy.
        0x05, 0x01, 0x09, 0x06, 0xa1, 0x01, 0x85, KEYBOARD,
        0x05, 0x07, 0x19, 0xe0, 0x29, 0xe7, 0x15, 0x00, 0x25, 0x01, 0x75, 0x01, 0x95, 0x08, 0x81, 0x02,
        0x75, 0x08, 0x95, 0x01, 0x81, 0x01,
        0x19, 0x00, 0x29, 0x65, 0x15, 0x00, 0x25, 0x65, 0x75, 0x08, 0x95, 0x06, 0x81, 0x00, 0xc0,
        // Klawisze multimedialne: jeden numer 16-bitowy.
        0x05, 0x0c, 0x09, 0x01, 0xa1, 0x01, 0x85, CONSUMER,
        0x19, 0x00, 0x2a, 0xff, 0x03, 0x15, 0x00, 0x26, 0xff, 0x03, 0x75, 0x10, 0x95, 0x01, 0x81, 0x00, 0xc0,
        // Mysz: 3 przyciski, ruch X i Y, kółko.
        0x05, 0x01, 0x09, 0x02, 0xa1, 0x01, 0x85, MOUSE, 0x09, 0x01, 0xa1, 0x00,
        0x05, 0x09, 0x19, 0x01, 0x29, 0x03, 0x15, 0x00, 0x25, 0x01, 0x75, 0x01, 0x95, 0x03, 0x81, 0x02,
        0x75, 0x05, 0x95, 0x01, 0x81, 0x01,
        0x05, 0x01, 0x09, 0x30, 0x09, 0x31, 0x09, 0x38, 0x15, 0x81, 0x25, 0x7f, 0x75, 0x08, 0x95, 0x03, 0x81, 0x06,
        0xc0, 0xc0,
    )

    private val keyboard = mapOf(
        Keys.RIGHT to 0x4f, Keys.LEFT to 0x50, Keys.DOWN to 0x51, Keys.UP to 0x52,
        Keys.ENTER to 0x28, Keys.DELETE to 0x2a, Keys.TAB to 0x2b, Keys.MOVE_END to 0x4d,
    )

    private val consumer = mapOf(
        Keys.OK to 0x41, Keys.BACK to 0x224, Keys.HOME to 0x223, Keys.MENU to 0x40, Keys.SEARCH to 0x221,
        Keys.VOLUME_UP to 0xe9, Keys.VOLUME_DOWN to 0xea, Keys.MUTE to 0xe2,
        Keys.PLAY_PAUSE to 0xcd, Keys.STOP to 0xb7, Keys.NEXT to 0xb5, Keys.PREVIOUS to 0xb6, Keys.FAST_FORWARD to 0xb3, Keys.REWIND to 0xb4,
        Keys.CHANNEL_UP to 0x9c, Keys.CHANNEL_DOWN to 0x9d, Keys.GUIDE to 0x8d, Keys.INFO to 0x60, Keys.APP_SWITCH to 0x1a2,
        Keys.POWER to 0x30, Keys.SLEEP to 0x32,
    )

    /** Wszystkie klawisze Androida, które zwykły pilot Bluetooth potrafi wysłać. */
    val supported: Set<Int> = keyboard.keys + consumer.keys

    /** Naciśnięcie klawisza Androida albo null, gdy standard go nie zna. */
    fun press(code: Int): Report? = keyboard[code]?.let { keys(0, it) } ?: consumer[code]?.let(::media)

    /** Puszczenie: pusty raport tego samego rodzaju. */
    fun release(code: Int): Report? = if (code in keyboard) keys(0, 0) else if (code in consumer) media(0) else null

    private fun keys(modifiers: Int, usage: Int) = Report(KEYBOARD, bytes(modifiers, 0, usage, 0, 0, 0, 0, 0))
    private fun media(usage: Int) = Report(CONSUMER, bytes(usage and 0xff, usage shr 8))

    fun mouse(dx: Int, dy: Int, wheel: Int, pressed: Boolean): List<Report> {
        var x = dx
        var y = dy
        var w = wheel
        // Jeden raport mieści ruch o 127, więc szybki ruch dzielimy na kilka.
        return buildList {
            do {
                val step = listOf(x, y, w).map { it.coerceIn(-127, 127) }
                add(Report(MOUSE, bytes(if (pressed) 1 else 0, step[0], step[1], step[2])))
                x -= step[0]; y -= step[1]; w -= step[2]
            } while (x != 0 || y != 0 || w != 0)
        }
    }

    /** Raporty dla tekstu z samych znaków podstawowych, w układzie amerykańskim, którego TV używa domyślnie. */
    fun type(text: String): List<Report> = text.flatMap { char ->
        val (modifiers, usage) = requireNotNull(LAYOUT[char]) { "Znak spoza klawiatury" }
        listOf(keys(modifiers, usage), keys(0, 0))
    }

    private const val SHIFT = 0x02
    private val LAYOUT: Map<Char, Pair<Int, Int>> = buildMap {
        ('a'..'z').forEachIndexed { i, c -> put(c, 0 to 0x04 + i); put(c.uppercaseChar(), SHIFT to 0x04 + i) }
        "1234567890".forEachIndexed { i, c -> put(c, 0 to 0x1e + i) }
        "!@#$%^&*()".forEachIndexed { i, c -> put(c, SHIFT to 0x1e + i) }
        put('\n', 0 to 0x28); put('\t', 0 to 0x2b); put(' ', 0 to 0x2c)
        listOf("-_" to 0x2d, "=+" to 0x2e, "[{" to 0x2f, "]}" to 0x30, "\\|" to 0x31, ";:" to 0x33, "'\"" to 0x34, "`~" to 0x35, ",<" to 0x36, ".>" to 0x37, "/?" to 0x38)
            .forEach { (pair, usage) -> put(pair[0], 0 to usage); put(pair[1], SHIFT to usage) }
    }

    private fun bytes(vararg values: Int) = ByteArray(values.size) { values[it].toByte() }
}
