package io.github.jack4b.leelboxpilot.adb

import java.io.DataInputStream
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Ramka protokołu ADB: 24 bajty nagłówka little-endian i dane. */
internal class AdbMessage(val command: Int, val arg0: Int, val arg1: Int, val payload: ByteArray = EMPTY) {

    fun writeTo(out: OutputStream) {
        val buffer = ByteBuffer.allocate(HEADER_SIZE + payload.size).order(ByteOrder.LITTLE_ENDIAN)
        buffer.putInt(command).putInt(arg0).putInt(arg1).putInt(payload.size)
        buffer.putInt(checksum(payload)).putInt(command.inv()).put(payload)
        out.write(buffer.array())
        out.flush()
    }

    companion object {
        const val HEADER_SIZE = 24
        const val VERSION = 0x01000001
        const val STLS_VERSION = 0x01000000
        const val MAX_PAYLOAD = 1024 * 1024

        const val CNXN = 0x4e584e43
        const val AUTH = 0x48545541
        const val STLS = 0x534c5453
        const val OPEN = 0x4e45504f
        const val OKAY = 0x59414b4f
        const val CLSE = 0x45534c43
        const val WRTE = 0x45545257

        const val AUTH_TOKEN = 1
        const val AUTH_SIGNATURE = 2
        const val AUTH_RSAPUBLICKEY = 3

        private val EMPTY = ByteArray(0)

        fun read(input: InputStream): AdbMessage {
            val data = DataInputStream(input)
            val header = ByteArray(HEADER_SIZE)
            data.readFully(header)
            val buffer = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)
            val command = buffer.int
            val arg0 = buffer.int
            val arg1 = buffer.int
            val length = buffer.int
            buffer.int
            if (buffer.int != command.inv()) throw AdbProtocolException("Uszkodzony nagłówek ADB")
            if (length !in 0..MAX_PAYLOAD) throw AdbProtocolException("Nieprawidłowy rozmiar ramki ADB: $length")
            val payload = if (length == 0) EMPTY else ByteArray(length).also(data::readFully)
            return AdbMessage(command, arg0, arg1, payload)
        }

        private fun checksum(data: ByteArray): Int {
            var sum = 0
            for (b in data) sum += b.toInt() and 0xff
            return sum
        }
    }
}
