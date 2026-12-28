package io.github.jack4b.leelboxpilot

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.view.Surface
import io.github.jack4b.leelboxpilot.adb.AdbConnection
import io.github.jack4b.leelboxpilot.adb.exec
import io.github.jack4b.leelboxpilot.data.TvLink
import io.github.jack4b.leelboxpilot.tools.SystemCommands
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream
import java.io.IOException

/** Klatka gotowa dla dekodera. */
class AccessUnit(val data: ByteArray, val isConfig: Boolean)

/**
 * Składa klatki ze strumienia Annex B. Dekoder wymaga całych klatek, a kawałki z ADB dzielą się gdziekolwiek.
 * Klatka może mieć kilka plastrów, więc nową zaczyna dopiero plaster z pierwszym makroblokiem.
 */
class H264Splitter {
    private var buffer = ByteArray(0)
    private val frame = ByteArrayOutputStream()
    private var hasSlice = false
    private val config = ByteArrayOutputStream()

    fun feed(data: ByteArray): List<AccessUnit> = buildList {
        buffer += data
        while (true) {
            val start = startCode(buffer, 0)
            if (start < 0) break
            val next = startCode(buffer, start + 3)
            if (next < 0) break
            unit(buffer.copyOfRange(start, next), this)
            buffer = buffer.copyOfRange(next, buffer.size)
        }
    }

    /** Wywoływane, gdy strumień na chwilę ucichł: ostatnia klatka jest już cała, choć nie ma po niej następnej. */
    fun flush(): List<AccessUnit> = buildList {
        val start = startCode(buffer, 0)
        if (start >= 0 && buffer.size > start + 4) {
            unit(buffer.copyOfRange(start, buffer.size), this)
            buffer = ByteArray(0)
        }
        endFrame(this)
    }

    private fun unit(nal: ByteArray, out: MutableList<AccessUnit>) {
        val header = if (nal[2].toInt() == 1) 3 else 4
        if (nal.size <= header + 1) return
        when (nal[header].toInt() and 0x1f) {
            1, 5 -> {
                // Pierwszy bit po nagłówku równy 1 oznacza first_mb_in_slice = 0.
                val isFirstSlice = nal[header + 1].toInt() and 0x80 != 0
                if (isFirstSlice && hasSlice) endFrame(out)
                endConfig(out)
                frame.write(nal)
                hasSlice = true
            }
            7, 8 -> {
                endFrame(out)
                config.write(nal)
            }
            else -> if (hasSlice) endFrame(out)
        }
    }

    private fun endFrame(out: MutableList<AccessUnit>) {
        if (hasSlice) out += AccessUnit(frame.toByteArray(), false)
        frame.reset()
        hasSlice = false
    }

    private fun endConfig(out: MutableList<AccessUnit>) {
        if (config.size() > 0) out += AccessUnit(config.toByteArray(), true)
        config.reset()
    }

    /** Położenie `00 00 01` lub `00 00 00 01`. */
    private fun startCode(data: ByteArray, from: Int): Int {
        for (i in from..data.size - 3) {
            if (data[i].toInt() == 0 && data[i + 1].toInt() == 0 && data[i + 2].toInt() == 1) return if (i > from && data[i - 1].toInt() == 0) i - 1 else i
        }
        return -1
    }
}

enum class MirrorState { STARTING, LIVE, SNAPSHOTS, FAILED }

/** Podgląd ekranu TV z `screenrecord`. Gdy dekodowanie zawiedzie, wyżej można pokazać pojedyncze zrzuty. */
class ScreenMirror(private val link: TvLink) {
    private val _state = MutableStateFlow(MirrorState.STARTING)
    val state: StateFlow<MirrorState> = _state.asStateFlow()

    val aspectRatio: Float get() = if (link.specs.width > 0 && link.specs.height > 0) link.specs.width.toFloat() / link.specs.height else 16f / 9

    /** Działa do anulowania. Android przerywa nagranie po 180 s, więc zaczynamy je od nowa. */
    suspend fun run(surface: Surface, height: Int = 540) = withContext(Dispatchers.IO) {
        val h = height / 16 * 16
        val w = (h * aspectRatio).toInt() / 16 * 16
        var failures = 0
        while (isActive && !link.connection.isClosed) {
            val frames = try {
                stream(link.connection, surface, w, h)
            } catch (e: CancellationException) {
                throw e
            } catch (_: IOException) {
                0
            } catch (_: MediaCodec.CodecException) {
                0
            } catch (_: IllegalStateException) {
                0
            }
            failures = if (frames > 0) 0 else failures + 1
            if (failures >= 2) {
                _state.value = MirrorState.FAILED
                return@withContext
            }
            delay(200)
        }
    }

    private suspend fun stream(connection: AdbConnection, surface: Surface, width: Int, height: Int): Int = coroutineScope {
        val codec = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        val stream = runInterruptible { connection.exec(SystemCommands.mirror(width, height)) }
        var frames = 0
        try {
            val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height)
            if (codec.codecInfo.getCapabilitiesForType(MediaFormat.MIMETYPE_VIDEO_AVC).isFeatureSupported(MediaCodecInfo.CodecCapabilities.FEATURE_LowLatency)) {
                format.setInteger(MediaFormat.KEY_LOW_LATENCY, 1)
            }
            codec.configure(format, surface, null, 0)
            codec.start()

            val chunks = Channel<ByteArray>(64)
            val reader = launch {
                val buffer = ByteArray(64 * 1024)
                try {
                    while (true) {
                        val read = runInterruptible { stream.inputStream.read(buffer) }
                        if (read < 0) break
                        chunks.send(buffer.copyOf(read))
                    }
                } catch (_: IOException) {
                    // Koniec strumienia obsługuje pętla poniżej.
                } finally {
                    chunks.close()
                }
            }
            val splitter = H264Splitter()
            val info = MediaCodec.BufferInfo()
            fun drain() {
                while (true) {
                    val index = codec.dequeueOutputBuffer(info, 0)
                    if (index == MediaCodec.INFO_TRY_AGAIN_LATER) return
                    if (index >= 0) {
                        codec.releaseOutputBuffer(index, true)
                        frames++
                        _state.value = MirrorState.LIVE
                    }
                }
            }
            suspend fun decode(units: List<AccessUnit>) = units.forEach { unit ->
                var index = codec.dequeueInputBuffer(10_000)
                while (index < 0) {
                    drain()
                    delay(2)
                    index = codec.dequeueInputBuffer(10_000)
                }
                codec.getInputBuffer(index)!!.apply { clear(); put(unit.data) }
                codec.queueInputBuffer(index, 0, unit.data.size, System.nanoTime() / 1000, if (unit.isConfig) MediaCodec.BUFFER_FLAG_CODEC_CONFIG else 0)
                drain()
            }
            var silence = 0
            while (true) {
                val result = withTimeoutOrNull(IDLE_MS) { chunks.receiveCatching() }
                if (result == null) {
                    if (silence++ == 0) decode(splitter.flush())
                    drain()
                    // Pierwszy obraz pojawia się po kilku sekundach albo wcale (np. zajęty koder TV).
                    if (frames == 0 && silence * IDLE_MS > FIRST_FRAME_MS) break
                    continue
                }
                silence = 0
                decode(splitter.feed(result.getOrNull() ?: break))
            }
            reader.cancel()
        } finally {
            stream.close()
            runCatching { codec.stop() }
            codec.release()
        }
        frames
    }

    private companion object {
        const val IDLE_MS = 25L
        const val FIRST_FRAME_MS = 8_000L
    }
}
