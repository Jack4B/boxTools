package io.github.jack4b.leelboxpilot.remote

import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.InputStream

/** Tyle formatu Protocol Buffers, ile używa pilot: liczby, teksty, bajty i zagnieżdżone wiadomości. */
class ProtoWriter {
    private val out = ByteArrayOutputStream()

    fun int(field: Int, value: Int) = apply { varint(field.toLong() shl 3); varint(value.toLong()) }
    fun bytes(field: Int, value: ByteArray) = apply { varint(field.toLong() shl 3 or 2); varint(value.size.toLong()); out.write(value) }
    fun string(field: Int, value: String) = bytes(field, value.encodeToByteArray())
    fun message(field: Int, body: ProtoWriter.() -> Unit) = bytes(field, proto(body))
    fun toByteArray(): ByteArray = out.toByteArray()

    private fun varint(value: Long) {
        var rest = value
        while (rest and 0x7fL.inv() != 0L) {
            out.write((rest and 0x7f or 0x80).toInt())
            rest = rest ushr 7
        }
        out.write(rest.toInt())
    }
}

fun proto(body: ProtoWriter.() -> Unit): ByteArray = ProtoWriter().apply(body).toByteArray()

/** Odczytana wiadomość. Nieznane pola zostają pominięte, więc nowsza usługa na TV nie przeszkadza. */
class ProtoMessage private constructor(
    private val numbers: Map<Int, Long>,
    private val blobs: Map<Int, List<ByteArray>>,
) {
    operator fun contains(field: Int) = field in numbers || field in blobs
    fun int(field: Int): Int = numbers[field]?.toInt() ?: 0
    fun bytes(field: Int): ByteArray? = blobs[field]?.lastOrNull()
    fun string(field: Int): String = bytes(field)?.decodeToString().orEmpty()
    fun strings(field: Int): List<String> = blobs[field]?.map(ByteArray::decodeToString).orEmpty()
    fun message(field: Int): ProtoMessage? = bytes(field)?.let(::parse)

    companion object {
        /** @throws RemoteProtocolException gdy dane są uszkodzone */
        fun parse(data: ByteArray): ProtoMessage {
            val numbers = HashMap<Int, Long>()
            val blobs = HashMap<Int, MutableList<ByteArray>>()
            val input = data.inputStream()
            try {
                while (input.available() > 0) {
                    val tag = input.varint()
                    val field = (tag ushr 3).toInt()
                    when ((tag and 7).toInt()) {
                        0 -> numbers[field] = input.varint()
                        1 -> input.exactly(8)
                        2 -> {
                            val bytes = input.varint().let { if (it in 0..data.size) input.exactly(it.toInt()) else throw EOFException() }
                            blobs.getOrPut(field) { ArrayList(1) }.add(bytes)
                        }
                        5 -> input.exactly(4)
                        else -> throw RemoteProtocolException("Nieznany typ pola")
                    }
                }
            } catch (e: EOFException) {
                throw RemoteProtocolException("Ucięta wiadomość", e)
            }
            return ProtoMessage(numbers, blobs)
        }
    }
}

private const val MAX_MESSAGE = 1024 * 1024

/** Każda wiadomość na gnieździe jest poprzedzona swoją długością. */
internal fun InputStream.readMessage(): ProtoMessage {
    val size = varint()
    if (size !in 0..MAX_MESSAGE) throw RemoteProtocolException("Za długa wiadomość")
    return ProtoMessage.parse(exactly(size.toInt()))
}

internal fun frame(message: ByteArray): ByteArray {
    val out = ByteArrayOutputStream()
    var size = message.size
    while (size > 0x7f) {
        out.write(size and 0x7f or 0x80)
        size = size ushr 7
    }
    out.write(size)
    out.write(message)
    return out.toByteArray()
}

private fun InputStream.varint(): Long {
    var value = 0L
    for (shift in 0 until 64 step 7) {
        val byte = read()
        if (byte < 0) throw EOFException()
        value = value or ((byte and 0x7f).toLong() shl shift)
        if (byte and 0x80 == 0) return value
    }
    throw RemoteProtocolException("Za długa liczba")
}

private fun InputStream.exactly(size: Int): ByteArray = ByteArray(size).also { data ->
    var read = 0
    while (read < size) read += read(data, read, size - read).also { if (it < 0) throw EOFException() }
}
