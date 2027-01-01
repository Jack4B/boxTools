package io.github.jack4b.leelboxpilot

import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.provider.OpenableColumns
import io.github.jack4b.leelboxpilot.adb.shell
import io.github.jack4b.leelboxpilot.data.WifiState
import io.github.jack4b.leelboxpilot.remote.CastClient
import io.github.jack4b.leelboxpilot.remote.CastPlayerState
import io.github.jack4b.leelboxpilot.remote.LocalMediaServer
import io.github.jack4b.leelboxpilot.remote.MediaSource
import io.github.jack4b.leelboxpilot.remote.OpenedMedia
import io.github.jack4b.leelboxpilot.tools.Keys
import io.github.jack4b.leelboxpilot.tools.Shell
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.FileInputStream
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.util.Locale
import java.util.UUID
import kotlin.math.max
import kotlin.math.roundToInt

enum class CastMediaKind { PHOTO, VIDEO }

enum class CastTransport { NONE, CAST, ADB, BROWSER }

data class CastMediaItem(
    val id: String,
    val uri: Uri,
    val name: String,
    val mimeType: String,
    val size: Long,
    val kind: CastMediaKind,
)

data class MediaCastState(
    val queue: List<CastMediaItem> = emptyList(),
    val currentIndex: Int = -1,
    val transport: CastTransport = CastTransport.NONE,
    val targetName: String = "",
    val isLoading: Boolean = false,
    val playerState: CastPlayerState = CastPlayerState.IDLE,
    val positionSec: Double = 0.0,
    val durationSec: Double? = null,
    val updatedAtNanos: Long = System.nanoTime(),
    val slideshow: Boolean = false,
    val error: String? = null,
) {
    val current: CastMediaItem? get() = queue.getOrNull(currentIndex)
    val isActive: Boolean get() = current != null && (transport != CastTransport.NONE || isLoading)
    val hasPrevious: Boolean get() = currentIndex > 0
    val hasNext: Boolean get() = currentIndex in 0 until queue.lastIndex

    fun estimatedPositionSec(nowNanos: Long = System.nanoTime()): Double {
        if (playerState != CastPlayerState.PLAYING) return positionSec.coerceAtLeast(0.0)
        val elapsed = ((nowNanos - updatedAtNanos).coerceAtLeast(0L)) / 1_000_000_000.0
        val estimate = positionSec + elapsed
        return durationSec?.let { estimate.coerceIn(0.0, it) } ?: estimate.coerceAtLeast(0.0)
    }
}

/**
 * Udostępnia lokalnie wybrane zdjęcia i filmy z galerii telefonu i steruje ich odtwarzaniem na TV:
 * 1. Najpierw natywny Google Cast v2 (port 8009, Default Media Receiver `CC1AD845`) — działa bez ADB i dodatkowych aplikacji na TV.
 * 2. Fallback przez ADB (`am start -a VIEW`), gdy box nie ma odbiornika Cast — najpierw natywny odtwarzacz, potem pełnoekranowy podgląd HTML5.
 */
class MediaCastManager(
    private val graph: AppGraph,
    private val castPort: Int = CastClient.PORT,
) {
    private val context: Context get() = graph.app
    private val _state = MutableStateFlow(MediaCastState())
    val state: StateFlow<MediaCastState> = _state.asStateFlow()
    val isActive: Boolean get() = _state.value.isActive

    private val castMutex = Mutex()
    private val serverLock = Any()
    private val photoLock = Any()
    private var server: LocalMediaServer? = null
    private var castClient: CastClient? = null
    private var castHost: String? = null
    private var loadJob: Job? = null
    private var statusJob: Job? = null
    private var pollJob: Job? = null
    private var slideshowJob: Job? = null
    @Volatile private var cachedPhoto: Pair<String, ByteArray>? = null

    /** Dla testów UI: ustawia stan podglądu bez uruchamiania gniazd sieciowych. */
    internal fun setStateForTest(value: MediaCastState) {
        _state.value = value
    }

    /** Dodaje wybrane pliki (z systemowego wyboru zdjęć/filmów albo z „Udostępnij”) i zaczyna odtwarzanie. */
    fun castUris(uris: List<Uri>, replace: Boolean = false) {
        if (uris.isEmpty()) return
        graph.scope.launch {
            val described = runInterruptible(Dispatchers.IO) {
                uris.take(MAX_QUEUE).mapNotNull { describeMedia(context.contentResolver, it) }
            }
            if (described.isEmpty()) {
                graph.message(R.string.media_unsupported)
                return@launch
            }
            val startAt: Int
            val updatedQueue: List<CastMediaItem>
            if (replace) {
                updatedQueue = described
                startAt = 0
            } else {
                val existing = _state.value.queue
                updatedQueue = (existing + described).take(MAX_QUEUE)
                startAt = if (_state.value.isActive) _state.value.currentIndex else existing.size.coerceAtMost(updatedQueue.lastIndex)
            }
            val wasActive = _state.value.isActive
            _state.update { it.copy(queue = updatedQueue, error = null) }
            syncServerSources(updatedQueue)
            if (replace || !wasActive) playIndex(startAt)
        }
    }

    fun playIndex(index: Int) {
        val currentQueue = _state.value.queue
        val item = currentQueue.getOrNull(index) ?: return
        loadJob?.cancel()
        statusJob?.cancel()
        slideshowJob?.cancel()
        pollJob?.cancel()
        val target = resolveTarget()
        if (target == null) {
            _state.update {
                it.copy(
                    currentIndex = index,
                    isLoading = false,
                    transport = CastTransport.NONE,
                    error = context.getString(R.string.media_no_tv),
                )
            }
            return
        }
        val (host, name) = target
        _state.update {
            it.copy(
                currentIndex = index,
                targetName = name,
                isLoading = true,
                playerState = CastPlayerState.BUFFERING,
                positionSec = 0.0,
                durationSec = null,
                updatedAtNanos = System.nanoTime(),
                error = null,
            )
        }
        loadJob = graph.scope.launch {
            try {
                val localIp = runInterruptible(Dispatchers.IO) { graph.lan.localIpv4(host) }
                    ?: throw IOException(context.getString(R.string.media_no_lan))
                val http = ensureServer()
                val source = sourceFor(item)
                http.register(source)
                val mediaUrl = http.mediaUrl(localIp, source)
                val viewerUrl = http.viewerUrl(localIp, source)

                val castError = tryCast(host, mediaUrl, source, item)
                if (castError == null) {
                    _state.update {
                        it.copy(
                            transport = CastTransport.CAST,
                            isLoading = false,
                            error = null,
                        )
                    }
                    startPollingAndSlideshow(item)
                    return@launch
                }

                val adbLink = graph.link.link
                if (adbLink != null) {
                    val adbTransport = tryAdb(adbLink.connection, mediaUrl, viewerUrl, source.mimeType)
                    if (adbTransport != null) {
                        _state.update {
                            it.copy(
                                transport = adbTransport,
                                isLoading = false,
                                playerState = CastPlayerState.PLAYING,
                                durationSec = null,
                                positionSec = 0.0,
                                updatedAtNanos = System.nanoTime(),
                                error = null,
                            )
                        }
                        startSlideshowIfNeeded(item)
                        return@launch
                    }
                    throw IOException(context.getString(R.string.media_no_receiver))
                }
                throw IOException(context.getString(R.string.media_cast_failed))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update {
                    it.copy(
                        isLoading = false,
                        transport = CastTransport.NONE,
                        playerState = CastPlayerState.IDLE,
                        error = e.message?.takeIf(String::isNotBlank) ?: context.getString(R.string.media_cast_failed),
                    )
                }
            }
        }
    }

    fun retry() {
        val idx = _state.value.currentIndex.takeIf { it >= 0 } ?: if (_state.value.queue.isNotEmpty()) 0 else return
        playIndex(idx)
    }

    fun next() {
        val s = _state.value
        if (s.hasNext) playIndex(s.currentIndex + 1)
    }

    fun previous() {
        val s = _state.value
        if (s.hasPrevious) playIndex(s.currentIndex - 1)
    }

    fun togglePlayPause() {
        val s = _state.value
        if (!s.isActive) return
        when (s.transport) {
            CastTransport.CAST -> graph.scope.launch {
                try {
                    val client = castMutex.withLock { castClient } ?: return@launch
                    if (s.playerState == CastPlayerState.PAUSED) client.play() else client.pause()
                } catch (e: IOException) {
                    graph.report(e)
                }
            }
            CastTransport.ADB, CastTransport.BROWSER -> {
                graph.input.click(Keys.PLAY_PAUSE)
                _state.update {
                    it.copy(
                        playerState = if (it.playerState == CastPlayerState.PAUSED) CastPlayerState.PLAYING else CastPlayerState.PAUSED,
                        updatedAtNanos = System.nanoTime(),
                    )
                }
            }
            CastTransport.NONE -> Unit
        }
    }

    fun seekTo(seconds: Double) {
        val s = _state.value
        if (s.transport != CastTransport.CAST) return
        val clamped = s.durationSec?.let { seconds.coerceIn(0.0, it) } ?: seconds.coerceAtLeast(0.0)
        _state.update { it.copy(positionSec = clamped, updatedAtNanos = System.nanoTime()) }
        graph.scope.launch {
            try {
                castMutex.withLock { castClient }?.seek(clamped)
            } catch (e: IOException) {
                graph.report(e)
            }
        }
    }

    fun seekBy(deltaSec: Double) {
        val s = _state.value
        if (!s.isActive) return
        when (s.transport) {
            CastTransport.CAST -> seekTo(s.estimatedPositionSec() + deltaSec)
            CastTransport.ADB, CastTransport.BROWSER ->
                graph.input.click(if (deltaSec >= 0) Keys.FAST_FORWARD else Keys.REWIND)
            CastTransport.NONE -> Unit
        }
    }

    fun toggleSlideshow() {
        val enabled = !_state.value.slideshow
        _state.update { it.copy(slideshow = enabled) }
        slideshowJob?.cancel()
        val current = _state.value.current
        if (enabled && _state.value.isActive && current != null) startSlideshowIfNeeded(current)
    }

    fun removeAt(index: Int) {
        val s = _state.value
        if (index !in s.queue.indices) return
        val removed = s.queue[index]
        val nextQueue = s.queue.toMutableList().apply { removeAt(index) }
        synchronized(serverLock) { server?.unregister(removed.id) }
        synchronized(photoLock) { if (cachedPhoto?.first == removed.id) cachedPhoto = null }

        when {
            nextQueue.isEmpty() -> {
                _state.update { it.copy(queue = emptyList(), currentIndex = -1, slideshow = false) }
                stop()
            }
            index < s.currentIndex -> _state.update { it.copy(queue = nextQueue, currentIndex = s.currentIndex - 1) }
            index == s.currentIndex -> {
                val targetIdx = index.coerceAtMost(nextQueue.lastIndex)
                _state.update { it.copy(queue = nextQueue, currentIndex = targetIdx) }
                if (s.isActive) playIndex(targetIdx)
            }
            else -> _state.update { it.copy(queue = nextQueue) }
        }
    }

    fun clearQueue() {
        stop()
        _state.update { it.copy(queue = emptyList(), currentIndex = -1, error = null) }
    }

    /** Zatrzymuje odtwarzanie na TV, zamyka lokalny serwer HTTP i połączenie Cast. */
    fun stop() {
        val prevTransport = _state.value.transport
        val prevItem = _state.value.current
        loadJob?.cancel()
        statusJob?.cancel()
        pollJob?.cancel()
        slideshowJob?.cancel()
        synchronized(photoLock) { cachedPhoto = null }
        _state.update {
            it.copy(
                transport = CastTransport.NONE,
                isLoading = false,
                playerState = CastPlayerState.IDLE,
                positionSec = 0.0,
                durationSec = null,
                slideshow = false,
                error = null,
            )
        }
        synchronized(serverLock) {
            runCatching { server?.close() }.let {}
            server = null
        }
        if (prevTransport == CastTransport.ADB || prevTransport == CastTransport.BROWSER) {
            graph.input.click(if (prevItem?.kind == CastMediaKind.VIDEO) Keys.STOP else Keys.BACK)
        }
        graph.scope.launch {
            castMutex.withLock {
                val c = castClient
                castClient = null
                castHost = null
                if (c != null) {
                    runCatching { c.stopReceiver() }.let {}
                    runCatching { c.close() }.let {}
                }
            }
        }
    }

    private suspend fun tryCast(host: String, mediaUrl: String, source: MediaSource, item: CastMediaItem): Throwable? = try {
        val client = castMutex.withLock {
            val existing = castClient
            if (existing != null && !existing.isClosed && castHost == host) {
                existing
            } else {
                runCatching { existing?.close() }.let {}
                CastClient.connect(host, graph.lan::newSocket, castPort).also {
                    castClient = it
                    castHost = host
                }
            }
        }
        val initial = client.load(mediaUrl, source.mimeType, item.name, isImage = item.kind == CastMediaKind.PHOTO)
        _state.update {
            it.copy(
                playerState = initial.playerState,
                positionSec = initial.currentTimeSec,
                durationSec = initial.durationSec,
                updatedAtNanos = initial.updatedAtNanos,
            )
        }
        observeCastStatus(client, item, initial.mediaSessionId)
        null
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        castMutex.withLock {
            runCatching { castClient?.close() }.let {}
            castClient = null
            castHost = null
        }
        e
    }

    private fun observeCastStatus(client: CastClient, item: CastMediaItem, expectedSessionId: Int) {
        statusJob?.cancel()
        var sawActivePlayback = client.status.value.playerState == CastPlayerState.PLAYING ||
            client.status.value.playerState == CastPlayerState.PAUSED
        statusJob = graph.scope.launch {
            client.status.collect { cs ->
                if (expectedSessionId > 0 && cs.mediaSessionId > 0 && cs.mediaSessionId != expectedSessionId) return@collect
                if (cs.playerState == CastPlayerState.PLAYING || cs.playerState == CastPlayerState.PAUSED) {
                    sawActivePlayback = true
                }
                _state.update { s ->
                    if (s.transport != CastTransport.CAST && !s.isLoading) s
                    else s.copy(
                        playerState = cs.playerState,
                        positionSec = cs.currentTimeSec,
                        durationSec = cs.durationSec,
                        updatedAtNanos = cs.updatedAtNanos,
                    )
                }
                if (item.kind == CastMediaKind.VIDEO && sawActivePlayback && cs.playerState == CastPlayerState.IDLE && cs.idleReason == "FINISHED") {
                    if (_state.value.hasNext) next()
                }
            }
        }
    }

    private fun startPollingAndSlideshow(item: CastMediaItem) {
        if (item.kind == CastMediaKind.VIDEO) {
            pollJob = graph.scope.launch {
                while (isActive) {
                    delay(STATUS_POLL_MS)
                    val s = _state.value
                    if (s.transport != CastTransport.CAST) break
                    if (s.playerState == CastPlayerState.PLAYING || s.playerState == CastPlayerState.BUFFERING) {
                        runCatching { castMutex.withLock { castClient }?.refreshStatus() }.let {}
                    }
                }
            }
        } else {
            startSlideshowIfNeeded(item)
        }
    }

    private fun startSlideshowIfNeeded(item: CastMediaItem) {
        slideshowJob?.cancel()
        if (item.kind != CastMediaKind.PHOTO || !_state.value.slideshow || !_state.value.hasNext) return
        slideshowJob = graph.scope.launch {
            delay(SLIDESHOW_INTERVAL_MS)
            val s = _state.value
            if (s.isActive && s.slideshow && s.hasNext) next()
        }
    }

    private suspend fun tryAdb(
        connection: io.github.jack4b.leelboxpilot.adb.AdbConnection,
        mediaUrl: String,
        viewerUrl: String,
        mime: String,
    ): CastTransport? {
        val direct = connection.shell("am start -a android.intent.action.VIEW -d ${Shell.quote(mediaUrl)} -t ${Shell.quote(mime)} --activity-clear-top")
        if (isAmStartOk(direct.isSuccess, "${direct.stdout}\n${direct.stderr}")) return CastTransport.ADB
        val web = connection.shell("am start -a android.intent.action.VIEW -d ${Shell.quote(viewerUrl)}")
        if (isAmStartOk(web.isSuccess, "${web.stdout}\n${web.stderr}")) return CastTransport.BROWSER
        return null
    }

    private fun resolveTarget(): Pair<String, String>? {
        (graph.wifi.state.value as? WifiState.Connected)?.let { return it.tv.host to it.tv.name.ifBlank { it.tv.host } }
        graph.link.link?.let { return it.profile.host to it.profile.name.ifBlank { it.profile.host } }
        return null
    }

    private fun ensureServer(): LocalMediaServer = synchronized(serverLock) {
        server?.takeUnless { it.isClosed } ?: LocalMediaServer().also { server = it }
    }

    private fun syncServerSources(items: List<CastMediaItem>) {
        val http = synchronized(serverLock) { server?.takeUnless { it.isClosed } } ?: return
        http.replaceAll(items.map(::sourceFor))
    }

    private fun sourceFor(item: CastMediaItem): MediaSource =
        if (item.kind == CastMediaKind.PHOTO && !item.mimeType.equals("image/gif", ignoreCase = true)) {
            NormalizedPhotoSource(context.contentResolver, item, ::getOrRenderPhoto)
        } else {
            DirectContentSource(context.contentResolver, item)
        }

    /**
     * Dekoduje zdjęcie przez ImageDecoder (obsługuje HEIC/HEIF/AVIF/WebP i automatycznie prostuje obrót EXIF),
     * skaluje do maks. 4K (3840 px) i koduje jako JPEG, aby każde TV wyświetliło je prosto i bez błędu pamięci.
     */
    private fun getOrRenderPhoto(item: CastMediaItem): ByteArray? = synchronized(photoLock) {
        cachedPhoto?.let { (id, bytes) -> if (id == item.id) return bytes }
        val bytes = runCatching {
            val source = ImageDecoder.createSource(context.contentResolver, item.uri)
            val bitmap = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val w = info.size.width
                val h = info.size.height
                val longest = max(w, h)
                if (longest > MAX_PHOTO_PX) {
                    val scale = MAX_PHOTO_PX.toFloat() / longest
                    decoder.setTargetSize((w * scale).roundToInt().coerceAtLeast(1), (h * scale).roundToInt().coerceAtLeast(1))
                }
            }
            try {
                ByteArrayOutputStream(256 * 1024).also { out ->
                    bitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)
                }.toByteArray()
            } finally {
                bitmap.recycle()
            }
        }.getOrNull() ?: return null
        cachedPhoto = item.id to bytes
        return bytes
    }

    private class NormalizedPhotoSource(
        private val resolver: ContentResolver,
        private val item: CastMediaItem,
        private val render: (CastMediaItem) -> ByteArray?,
    ) : MediaSource {
        override val id: String get() = item.id
        override val fileName: String get() = item.name.substringBeforeLast('.') + ".jpg"
        override val mimeType: String get() = "image/jpeg"

        override fun open(offset: Long): OpenedMedia {
            val rendered = render(item)
            if (rendered != null) {
                val start = offset.coerceIn(0L, rendered.size.toLong()).toInt()
                return OpenedMedia(ByteArrayInputStream(rendered, start, rendered.size - start), rendered.size.toLong())
            }
            return DirectContentSource(resolver, item).open(offset)
        }
    }

    private class DirectContentSource(
        private val resolver: ContentResolver,
        private val item: CastMediaItem,
    ) : MediaSource {
        override val id: String get() = item.id
        override val fileName: String get() = item.name
        override val mimeType: String get() = item.mimeType

        override fun open(offset: Long): OpenedMedia {
            val afd = runCatching { resolver.openAssetFileDescriptor(item.uri, "r") }.getOrNull()
            if (afd != null) {
                try {
                    val fis = FileInputStream(afd.fileDescriptor)
                    val channel = fis.channel
                    val total = when {
                        afd.declaredLength >= 0 -> afd.declaredLength
                        afd.length >= 0 -> afd.length
                        item.size >= 0 -> item.size
                        else -> runCatching { channel.size() }.getOrDefault(-1L)
                    }
                    val targetPos = afd.startOffset + offset.coerceAtLeast(0L)
                    if (targetPos > 0) channel.position(targetPos)
                    val wrapped = object : FilterInputStream(fis) {
                        override fun close() {
                            try {
                                super.close()
                            } finally {
                                runCatching { afd.close() }.let {}
                            }
                        }
                    }
                    return OpenedMedia(wrapped, total)
                } catch (e: IOException) {
                    runCatching { afd.close() }.let {}
                    throw e
                }
            }
            val stream = resolver.openInputStream(item.uri) ?: throw IOException("Nie można otworzyć pliku")
            if (offset > 0 && (item.size < 0 || offset < item.size)) skipFully(stream, offset)
            return OpenedMedia(stream, item.size)
        }

        private fun skipFully(stream: InputStream, bytes: Long) {
            var left = bytes
            val discard = ByteArray(16 * 1024)
            while (left > 0) {
                val skipped = stream.skip(left)
                if (skipped > 0) {
                    left -= skipped
                } else {
                    val read = stream.read(discard, 0, minOf(discard.size.toLong(), left).toInt())
                    if (read < 0) break
                    left -= read
                }
            }
        }
    }

    companion object {
        const val MAX_QUEUE = 100
        private const val MAX_PHOTO_PX = 3_840
        private const val JPEG_QUALITY = 92
        private const val STATUS_POLL_MS = 5_000L
        private const val SLIDESHOW_INTERVAL_MS = 6_000L

        private val IMAGE_MIMES = mapOf(
            "jpg" to "image/jpeg",
            "jpeg" to "image/jpeg",
            "png" to "image/png",
            "webp" to "image/webp",
            "gif" to "image/gif",
            "heic" to "image/heic",
            "heif" to "image/heif",
            "avif" to "image/avif",
            "bmp" to "image/bmp",
        )
        private val VIDEO_MIMES = mapOf(
            "mp4" to "video/mp4",
            "m4v" to "video/mp4",
            "mkv" to "video/x-matroska",
            "webm" to "video/webm",
            "mov" to "video/quicktime",
            "avi" to "video/x-msvideo",
            "3gp" to "video/3gpp",
            "ts" to "video/mp2t",
            "mpg" to "video/mpeg",
            "mpeg" to "video/mpeg",
        )

        internal fun isAmStartOk(isSuccess: Boolean, output: String): Boolean =
            isSuccess && !output.contains("Error:", ignoreCase = true) && !output.contains("unable to resolve", ignoreCase = true)

        fun inferMediaKind(mime: String?, name: String): Pair<CastMediaKind, String>? {
            val cleanMime = mime?.substringBefore(';')?.trim()?.lowercase(Locale.ROOT)
            if (cleanMime != null) {
                if (cleanMime.startsWith("image/")) return CastMediaKind.PHOTO to cleanMime
                if (cleanMime.startsWith("video/")) return CastMediaKind.VIDEO to cleanMime
            }
            val ext = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
            IMAGE_MIMES[ext]?.let { return CastMediaKind.PHOTO to it }
            VIDEO_MIMES[ext]?.let { return CastMediaKind.VIDEO to it }
            return null
        }

        fun describeMedia(resolver: ContentResolver, uri: Uri): CastMediaItem? {
            if (uri.scheme != "content" || uri.authority.orEmpty().startsWith("io.github.jack4b.leelboxpilot")) return null
            var displayName: String? = null
            var size = -1L
            runCatching {
                resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
                    if (c.moveToFirst()) {
                        if (!c.isNull(0)) displayName = c.getString(0)
                        if (!c.isNull(1)) size = c.getLong(1)
                    }
                }
            }.let {}
            val mime = runCatching { resolver.getType(uri) }.getOrNull()
            val safeName = PhoneFiles.safeName(displayName ?: uri.lastPathSegment ?: "media")
            val (kind, resolvedMime) = inferMediaKind(mime, safeName) ?: return null
            return CastMediaItem(
                id = UUID.randomUUID().toString().replace("-", "").take(12),
                uri = uri,
                name = safeName,
                mimeType = resolvedMime,
                size = size,
                kind = kind,
            )
        }
    }
}
