package io.github.jack4b.leelboxpilot.packages

import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Buduje minimalne APK z prawdziwym binarnym manifestem. */
object TestApk {
    fun apk(
        dir: File, name: String = "app.apk", pkg: String = "com.example.app", code: Int = 21, minSdk: Int = 24,
        split: String? = null, abis: List<String> = emptyList(), extra: Map<String, ByteArray> = emptyMap(),
    ): File = zip(
        File(dir, name),
        mapOf("AndroidManifest.xml" to manifest(pkg, code, minSdk, split)) +
            abis.associate { "lib/$it/libx.so" to ByteArray(10) } + extra,
    )

    fun zip(file: File, entries: Map<String, ByteArray>): File {
        ZipOutputStream(file.outputStream()).use { zip ->
            entries.forEach { (name, data) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(data)
            }
        }
        return file
    }

    private const val NONE = -1

    fun manifest(pkg: String, code: Int, minSdk: Int, split: String?): ByteArray {
        // Pierwsze dwa teksty odpowiadają wpisom mapy zasobów (versionCode, minSdkVersion).
        val strings = listOf("versionCode", "minSdkVersion", "manifest", "uses-sdk", "package", "split", pkg, split ?: "")
        fun chunk(type: Int, header: Int, body: ByteArray): ByteArray =
            ByteBuffer.allocate(8 + body.size).order(ByteOrder.LITTLE_ENDIAN).putShort(type.toShort()).putShort(header.toShort())
                .putInt(8 + body.size).put(body).array()
        fun ints(vararg v: Int) = ByteBuffer.allocate(v.size * 4).order(ByteOrder.LITTLE_ENDIAN).apply { v.forEach(::putInt) }.array()
        val data = ByteArrayOutputStream()
        val offsets = strings.map { s ->
            data.size().also {
                val b = s.encodeToByteArray()
                data.write(byteArrayOf(s.length.toByte(), b.size.toByte()) + b + 0)
            }
        }
        while (data.size() % 4 != 0) data.write(0)
        val pool = chunk(1, 28, ints(strings.size, 0, 0x100, 28 + strings.size * 4, 0) + ints(*offsets.toIntArray()) + data.toByteArray())
        fun attr(name: Int, type: Int, value: Int) =
            ints(NONE, name, if (type == 3) value else NONE) + byteArrayOf(8, 0, 0, type.toByte()) + ints(value)
        fun start(name: Int, vararg attrs: ByteArray) = chunk(
            0x102, 16,
            ints(1, NONE, NONE, name) + ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN).putShort(20).putShort(20)
                .putShort(attrs.size.toShort()).array() + attrs.fold(ByteArray(0), ByteArray::plus),
        )
        fun end(name: Int) = chunk(0x103, 16, ints(1, NONE, NONE, name))
        val attrs = listOfNotNull(attr(0, 0x10, code), attr(4, 3, 6), if (split != null) attr(5, 3, 7) else null)
        val body = pool + chunk(0x180, 8, ints(0x0101021b, 0x0101020c)) +
            start(2, *attrs.toTypedArray()) + start(3, attr(1, 0x10, minSdk)) + end(3) + end(2)
        return chunk(3, 8, body)
    }
}
