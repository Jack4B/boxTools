package io.github.jack4b.leelboxpilot.packages

import java.nio.ByteBuffer
import java.nio.ByteOrder

class PackageFormatException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** Czyta skompilowany XML Androida (AXML) i zwraca kolejne znaczniki otwierające. */
internal object BinaryXml {
    class Element(val name: String, val depth: Int, private val attributes: List<Attribute>) {
        /** Nazwy atrybutów bywają zaciemnione, dlatego szukamy najpierw po identyfikatorze zasobu. */
        operator fun get(resourceId: Int): Attribute? = attributes.firstOrNull { it.resourceId == resourceId }
        operator fun get(name: String): Attribute? = attributes.firstOrNull { it.resourceId == 0 && it.name == name }
    }

    class Attribute(val name: String, val resourceId: Int, private val type: Int, private val data: Int, private val text: String?) {
        val string: String? get() = text
        val int: Int? get() = if (type in 0x10..0x1f) data else text?.toIntOrNull()
        val boolean: Boolean? get() = if (type in 0x10..0x1f) data != 0 else text?.toBooleanStrictOrNull()
        val isReference: Boolean get() = type == 0x01
    }

    fun parse(bytes: ByteArray): List<Element> = try {
        read(ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN))
    } catch (e: RuntimeException) {
        // Uszkodzone przesunięcia i długości kończą się różnymi wyjątkami; znaczą to samo.
        throw PackageFormatException("Uszkodzony manifest", e)
    }

    private fun read(buffer: ByteBuffer): List<Element> {
        if (buffer.limit() < 8 || buffer.getShort(0).toInt() != 0x0003) throw PackageFormatException("To nie jest manifest Androida")
        var strings = emptyList<String>()
        var resourceIds = IntArray(0)
        val elements = mutableListOf<Element>()
        var depth = 0
        var offset = buffer.getShort(2).toInt()
        while (offset + 8 <= buffer.limit()) {
            val type = buffer.getShort(offset).toInt() and 0xffff
            val headerSize = buffer.getShort(offset + 2).toInt() and 0xffff
            val size = buffer.getInt(offset + 4)
            if (size < 8 || size > buffer.limit() - offset) throw PackageFormatException("Uszkodzony manifest")
            when (type) {
                0x0001 -> strings = strings(buffer, offset, size)
                0x0180 -> resourceIds = IntArray((size - headerSize) / 4) { buffer.getInt(offset + headerSize + it * 4) }
                0x0102 -> elements += element(buffer, offset + headerSize, strings, resourceIds, depth++)
                0x0103 -> depth--
            }
            offset += size
        }
        return elements
    }

    private fun element(b: ByteBuffer, at: Int, strings: List<String>, ids: IntArray, depth: Int): Element {
        val start = b.getShort(at + 8).toInt()
        val size = b.getShort(at + 10).toInt()
        val count = b.getShort(at + 12).toInt()
        val attributes = List(count) { i ->
            val p = at + start + i * size
            val nameIndex = b.getInt(p + 4)
            val type = b.get(p + 15).toInt() and 0xff
            val data = b.getInt(p + 16)
            val raw = b.getInt(p + 8)
            val text = when {
                type == 0x03 -> strings.getOrNull(data)
                raw >= 0 -> strings.getOrNull(raw)
                else -> null
            }
            Attribute(strings.getOrElse(nameIndex) { "" }, ids.getOrElse(nameIndex) { 0 }, type, data, text)
        }
        return Element(strings.getOrElse(b.getInt(at + 4)) { "" }, depth, attributes)
    }

    private fun strings(b: ByteBuffer, at: Int, size: Int): List<String> {
        val count = b.getInt(at + 8)
        if (count < 0 || count > size / 4) throw PackageFormatException("Uszkodzona tablica tekstów")
        val utf8 = b.getInt(at + 16) and 0x100 != 0
        val base = at + b.getInt(at + 20)
        return List(count) { i ->
            var p = base + b.getInt(at + 28 + i * 4)
            fun length8(): Int {
                val first = b.get(p++).toInt() and 0xff
                return if (first and 0x80 == 0) first else (first and 0x7f shl 8) or (b.get(p++).toInt() and 0xff)
            }
            val bytes = if (utf8) {
                length8()
                ByteArray(length8())
            } else {
                var length = b.getShort(p).toInt() and 0xffff
                p += 2
                if (length and 0x8000 != 0) {
                    length = (length and 0x7fff shl 16) or (b.getShort(p).toInt() and 0xffff)
                    p += 2
                }
                if (length > size) throw PackageFormatException("Uszkodzona tablica tekstów")
                ByteArray(length * 2)
            }
            for (k in bytes.indices) bytes[k] = b.get(p + k)
            String(bytes, if (utf8) Charsets.UTF_8 else Charsets.UTF_16LE)
        }
    }
}
