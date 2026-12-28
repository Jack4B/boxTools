package io.github.jack4b.leelboxpilot

import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.CodingErrorAction

/** Dekoduje UTF-8 porcjami. Znak rozcięty między pakietami czeka na resztę bajtów. */
class Utf8Stream {
    private val decoder = Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPLACE).onUnmappableCharacter(CodingErrorAction.REPLACE)
    private var rest = ByteArray(0)

    fun decode(data: ByteArray): String {
        val input = ByteBuffer.wrap(rest + data)
        val output = CharBuffer.allocate(input.remaining() + 1)
        decoder.decode(input, output, false)
        rest = ByteArray(input.remaining()).also(input::get)
        output.flip()
        return output.toString()
    }
}
