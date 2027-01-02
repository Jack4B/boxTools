package io.github.jack4b.leelboxpilot

import android.content.ContentResolver
import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import io.github.jack4b.leelboxpilot.adb.shell
import io.github.jack4b.leelboxpilot.data.SlideFitMode
import io.github.jack4b.leelboxpilot.data.SlideshowSettings
import io.github.jack4b.leelboxpilot.data.WifiState
import io.github.jack4b.leelboxpilot.remote.CastClient
import io.github.jack4b.leelboxpilot.remote.CastPlayerState
import io.github.jack4b.leelboxpilot.remote.LocalMediaServer
import io.github.jack4b.leelboxpilot.remote.MediaSource
import io.github.jack4b.leelboxpilot.remote.OpenedMedia
import io.github.jack4b.leelboxpilot.remote.ReceiverClosedException
import io.github.jack4b.leelboxpilot.tools.Keys
import io.github.jack4b.leelboxpilot.tools.MacroRecorder
import io.github.jack4b.leelboxpilot.tools.Shell
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.ByteArrayInputStream
import java.io.FileInputStream
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.util.Locale
import java.util.UUID
import kotlin.random.Random

enum class CastMediaKind { PHOTO, VIDEO }

enum class CastTransport { NONE, CAST, ADB, BROWSER }

data class CastMediaItem(
    val id: String,
    val uri: Uri,
    val name: String,
    val mimeType: String,
    val size: Long,
    val kind: CastMediaKind,
    val exif: PhotoExif? = null,
    val rotationDeg: Int = 0,
) {
    val isAnimatedGif: Boolean
        get() = kind == CastMediaKind.PHOTO && mimeType.equals("image/gif", ignoreCase = true)

    /** Czy zdjęcie jest pionowe po uwzględnieniu orientacji EXIF i ręcznego obrotu o 90°/270°. */
    val effectivePortrait: Boolean
        get() {
            val base = exif?.isPortrait ?: return false
            val quarter = ((rotationDeg % 360) + 360) % 360
            return if (quarter == 90 || quarter == 270) !base else base
        }
}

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
    val slideshowPaused: Boolean = false,
    val slideStartedAtNanos: Long = 0L,
    val settings: SlideshowSettings = SlideshowSettings(),
    val sleepEndsAtMillis: Long? = null,
    val diptychPartnerIndex: Int? = null,
    val renderVersion: Int = 0,
    val navHasPrevious: Boolean? = null,
    val navHasNext: Boolean? = null,
    val error: String? = null,
) {
    val current: CastMediaItem? get() = queue.getOrNull(currentIndex)
    val diptychPartner: CastMediaItem? get() = diptychPartnerIndex?.let(queue::getOrNull)
    val isActive: Boolean get() = current != null && (transport != CastTransport.NONE || isLoading)

    /** Czy telefon ma jeszcze coś do zrobienia, gdy zgaśnie mu ekran: odliczanie, zegar albo wysyłanie filmu. */
    val needsAwake: Boolean
        get() = isActive && (
            isLoading || (slideshow && !slideshowPaused) || sleepEndsAtMillis != null ||
                (transport == CastTransport.CAST && settings.showClock) ||
                (current?.kind == CastMediaKind.VIDEO && playerState != CastPlayerState.PAUSED && playerState != CastPlayerState.IDLE)
            )
    val hasPrevious: Boolean
        get() = navHasPrevious ?: (currentIndex in queue.indices && (currentIndex > 0 || (settings.loop && queue.size > 1)))
    val hasNext: Boolean
        get() = navHasNext ?: (currentIndex in queue.indices && (currentIndex < queue.lastIndex || (settings.loop && queue.size > 1)))
    val canGoPrevious: Boolean get() = hasPrevious
    val canGoNext: Boolean get() = hasNext
    val hasExifDates: Boolean get() = queue.count { it.exif?.takenAtEpochMs != null } >= 2

    fun estimatedPositionSec(nowNanos: Long = System.nanoTime()): Double {
        if (playerState != CastPlayerState.PLAYING) return positionSec.coerceAtLeast(0.0)
        val elapsed = ((nowNanos - updatedAtNanos).coerceAtLeast(0L)) / 1_000_000_000.0
        val estimate = positionSec + elapsed
        return durationSec?.let { estimate.coerceIn(0.0, it) } ?: estimate.coerceAtLeast(0.0)
    }

    /** Postęp odliczania bieżącego slajdu [0..1] w aktywnym pokazie. */
    fun slideshowProgress(nowNanos: Long = System.nanoTime()): Float {
        if (!slideshow || slideshowPaused || slideStartedAtNanos <= 0L) return 0f
        val elapsedMs = ((nowNanos - slideStartedAtNanos).coerceAtLeast(0L)) / 1_000_000.0
        val totalMs = settings.intervalMs.toDouble().coerceAtLeast(1_000.0)
        return (elapsedMs / totalMs).toFloat().coerceIn(0f, 1f)
    }
}

/**
 * Udostępnia lokalnie wybrane zdjęcia i filmy z galerii telefonu i steruje ich odtwarzaniem na TV:
 * 1. Najpierw natywny Google Cast v2 (port 8009, Default Media Receiver `CC1AD845`) — działa bez ADB i dodatkowych aplikacji na TV.
 * 2. Fallback przez ADB (`am start -a VIEW`), gdy box nie ma odbiornika Cast — najpierw natywny odtwarzacz, potem pełnoekranowy podgląd HTML5.
 * 3. Dla zdjęć przygotowuje kompozycje 16:9 w [SlideRenderer] (kadrowanie pionu, ręczny obrót, EXIF, mapa GPS offline, zegar).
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
    private val orderLock = Any()

    private var server: LocalMediaServer? = null
    private var castClient: CastClient? = null
    private var castHost: String? = null
    private var loadJob: Job? = null
    private var statusJob: Job? = null
    private var pollJob: Job? = null
    private var slideshowJob: Job? = null
    private var preloadJob: Job? = null
    private var sleepJob: Job? = null
    private var clockJob: Job? = null
    private var closedJob: Job? = null

    /** Odbiornik Cast już działał, więc w trakcie pokazu nie wolno uruchamiać go ponownie, gdy ktoś z niego wyszedł. */
    @Volatile private var receiverStarted = false
    @Volatile private var lastTarget: Pair<String, String>? = null

    /** Kolejne nieudane slajdy. Pojedynczy zły plik pokaz omija, a seria oznacza, że TV nie odpowiada. */
    @Volatile private var failures = 0
    private val settingsMutex = Mutex()

    private var playOrder: List<Int> = emptyList()
    @Volatile private var frozenForTest: Boolean = false
    private val photoCache = object : LinkedHashMap<String, ByteArray>(4, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ByteArray>?): Boolean =
            size > MAX_PHOTO_CACHE
    }

    init {
        graph.scope.launch {
            // Tylko raz, bo ustawienia pokazu zmienia wyłącznie ta klasa. Późniejszy odczyt mógłby cofnąć nowszą zmianę.
            val loaded = graph.settings.settings.first().slideshow
            if (!frozenForTest && loaded != _state.value.settings) applySettings(loaded, persist = false)
        }
    }

    /** Dla testów UI: ustawia stan podglądu bez uruchamiania gniazd sieciowych. */
    internal fun setStateForTest(value: MediaCastState) {
        frozenForTest = true
        synchronized(orderLock) {
            playOrder = value.queue.indices.toList()
        }
        _state.value = value
    }

    /** Aktualizuje i zapisuje ustawienia pokazu slajdów; przy zmianie kadru/nakładek od razu odświeża aktywny slajd na TV. */
    fun updateSettings(transform: (SlideshowSettings) -> SlideshowSettings) {
        val next = transform(_state.value.settings)
        if (next == _state.value.settings) return
        applySettings(next, persist = true)
    }

    /** Zapisuje zawsze najnowszy stan, więc kolejność dwóch szybkich zmian nie ma znaczenia. */
    private fun saveSettings() {
        graph.scope.launch { settingsMutex.withLock { graph.settings.setSlideshow(_state.value.settings) } }
    }

    private fun applySettings(next: SlideshowSettings, persist: Boolean) {
        val prev = _state.value.settings
        val visualChanged = prev.fitMode != next.fitMode ||
            prev.showExif != next.showExif ||
            prev.showMap != next.showMap ||
            prev.showClock != next.showClock ||
            prev.quality != next.quality
        val shuffleChanged = prev.shuffle != next.shuffle
        val intervalChanged = prev.intervalSec != next.intervalSec
        val sleepChanged = prev.sleepTimerMin != next.sleepTimerMin
        val navChanged = shuffleChanged || prev.loop != next.loop || prev.playVideos != next.playVideos || prev.fitMode != next.fitMode

        if (visualChanged) {
            synchronized(photoLock) { photoCache.clear() }
        }
        if (shuffleChanged) {
            val s = _state.value
            synchronized(orderLock) {
                playOrder = buildPlayOrder(s.queue.size, s.currentIndex, next.shuffle)
            }
        }

        _state.update { s ->
            val order = currentPlayOrder(s.queue.size)
            val skipVideos = s.slideshow && !next.playVideos
            val partner = if (s.currentIndex in s.queue.indices) {
                findDiptychPartner(s.queue, order, s.currentIndex, next, skipVideos)
            } else null
            val (hasPrev, hasNext) = computeNavFlags(s.queue, order, s.currentIndex, next, s.slideshow, partner)
            s.copy(
                settings = next,
                diptychPartnerIndex = partner,
                navHasPrevious = hasPrev,
                navHasNext = hasNext,
                renderVersion = if (visualChanged && persist) s.renderVersion + 1 else s.renderVersion,
            )
        }

        if (!persist) return
        saveSettings()

        val currentState = _state.value
        if (sleepChanged) {
            if (currentState.isActive && next.sleepTimerMin > 0) {
                scheduleSleepTimer(next.sleepTimerMin)
            } else {
                cancelSleepTimer()
            }
        }

        val activeItem = currentState.current
        if (visualChanged && currentState.isActive && activeItem != null && activeItem.kind == CastMediaKind.PHOTO && !activeItem.isAnimatedGif) {
            playIndex(currentState.currentIndex)
            return
        }

        if ((intervalChanged || navChanged) && currentState.isActive && currentState.slideshow && !currentState.slideshowPaused && activeItem != null) {
            startSlideshowIfNeeded(activeItem)
        }
        if (prev.showClock != next.showClock && currentState.isActive && activeItem != null) {
            startClockRefreshIfNeeded(activeItem)
        }
    }

    /** Dodaje wybrane pliki (z systemowego wyboru zdjęć/filmów, „Pliki z GPS” albo z „Udostępnij”) i zaczyna odtwarzanie. */
    fun castUris(uris: List<Uri>, replace: Boolean = false) {
        if (uris.isEmpty()) return
        graph.scope.launch {
            val described = runInterruptible(Dispatchers.IO) {
                // Najpierw prawa do wszystkich plików, bo opis długiej listy trwa, a okno aplikacji może w tym czasie zniknąć.
                val chosen = uris.take(MAX_QUEUE).onEach(graph.files::hold)
                chosen.mapNotNull { describeMedia(context.contentResolver, it, includeExif = true) }
            }
            if (described.isEmpty()) {
                releaseUnused(uris)
                graph.message(R.string.media_unsupported)
                return@launch
            }
            val prevState = _state.value
            val startAt: Int
            val updatedQueue: List<CastMediaItem>
            if (replace) {
                updatedQueue = described
                startAt = 0
                synchronized(photoLock) { photoCache.clear() }
                synchronized(orderLock) {
                    playOrder = buildPlayOrder(updatedQueue.size, startAt, prevState.settings.shuffle)
                }
            } else {
                val existing = prevState.queue
                updatedQueue = (existing + described).take(MAX_QUEUE)
                startAt = if (prevState.isActive) prevState.currentIndex else existing.size.coerceAtMost(updatedQueue.lastIndex)
                synchronized(orderLock) {
                    val existingOrder = if (playOrder.size == existing.size) playOrder else existing.indices.toList()
                    val addedIndices = (existing.size until updatedQueue.size).toMutableList()
                    if (prevState.settings.shuffle) addedIndices.shuffle()
                    playOrder = if (prevState.isActive) {
                        existingOrder + addedIndices
                    } else {
                        buildPlayOrder(updatedQueue.size, startAt, prevState.settings.shuffle)
                    }
                }
            }
            val wasActive = prevState.isActive
            _state.update { s ->
                val order = currentPlayOrder(updatedQueue.size)
                val idx = if (replace || !wasActive) startAt else s.currentIndex
                val skipVideos = s.slideshow && !s.settings.playVideos
                val partner = if (idx in updatedQueue.indices) findDiptychPartner(updatedQueue, order, idx, s.settings, skipVideos) else null
                val (hasPrev, hasNext) = computeNavFlags(updatedQueue, order, idx, s.settings, s.slideshow, partner)
                s.copy(
                    queue = updatedQueue,
                    diptychPartnerIndex = partner,
                    navHasPrevious = hasPrev,
                    navHasNext = hasNext,
                    error = null,
                )
            }
            releaseUnused(uris + prevState.queue.map { it.uri })
            syncServerSources(_state.value)
            if (replace || !wasActive) {
                playIndex(startAt)
            } else {
                // Odliczanie skończyło się, gdy nie było następnego slajdu. Teraz już jest.
                val s = _state.value
                if (s.transport != CastTransport.NONE && !s.isLoading) {
                    s.current?.takeIf { slideshowJob?.isActive != true }?.let(::startSlideshowIfNeeded)
                    schedulePreloadNext(s.currentIndex, s.diptychPartnerIndex)
                }
            }
        }
    }

    /** Oddaje prawa do plików, których nie ma już w kolejce. */
    private fun releaseUnused(uris: Collection<Uri>) {
        val used = _state.value.queue.mapTo(HashSet()) { it.uri }
        uris.toSet().filterNot { it in used }.forEach(graph.files::release)
    }

    fun playIndex(index: Int) {
        failures = 0
        play(index, auto = false)
    }

    /** @param auto zmiana z odliczania, a nie z przycisku. Nie wraca wtedy na TV, na którym ktoś zamknął pokaz. */
    private fun play(index: Int, auto: Boolean) {
        val currentQueue = _state.value.queue
        val item = currentQueue.getOrNull(index) ?: return
        loadJob?.cancel()
        closedJob?.cancel()
        statusJob?.cancel()
        slideshowJob?.cancel()
        pollJob?.cancel()
        preloadJob?.cancel()
        clockJob?.cancel()

        val order = currentPlayOrder(currentQueue.size)
        val settingsSnapshot = _state.value.settings
        val skipVideos = _state.value.slideshow && !settingsSnapshot.playVideos
        val partnerIndex = findDiptychPartner(currentQueue, order, index, settingsSnapshot, skipVideos)
        val partnerItem = partnerIndex?.let(currentQueue::getOrNull)
        val (hasPrev, hasNext) = computeNavFlags(currentQueue, order, index, settingsSnapshot, _state.value.slideshow, partnerIndex)

        val target = resolveTarget() ?: lastTarget?.takeIf { auto }
        if (target == null) {
            _state.update {
                it.copy(
                    currentIndex = index,
                    diptychPartnerIndex = partnerIndex,
                    navHasPrevious = hasPrev,
                    navHasNext = hasNext,
                    isLoading = false,
                    transport = CastTransport.NONE,
                    slideStartedAtNanos = 0L,
                    error = context.getString(R.string.media_no_tv),
                )
            }
            return
        }
        lastTarget = target
        val (host, name) = target
        val version = _state.value.renderVersion
        _state.update {
            it.copy(
                currentIndex = index,
                diptychPartnerIndex = partnerIndex,
                navHasPrevious = hasPrev,
                navHasNext = hasNext,
                targetName = name,
                isLoading = true,
                playerState = CastPlayerState.BUFFERING,
                positionSec = 0.0,
                durationSec = null,
                updatedAtNanos = System.nanoTime(),
                slideStartedAtNanos = 0L,
                error = null,
            )
        }
        if (settingsSnapshot.sleepTimerMin > 0 && _state.value.sleepEndsAtMillis == null) {
            scheduleSleepTimer(settingsSnapshot.sleepTimerMin)
        }
        loadJob = graph.scope.launch {
            try {
                val localIp = runInterruptible(Dispatchers.IO) { graph.lan.localIpv4(host) }
                    ?: throw IOException(context.getString(R.string.media_no_lan))
                val http = ensureServer()
                val source = sourceFor(item, partnerItem, settingsSnapshot, version)
                http.register(source)
                val mediaUrl = http.mediaUrl(localIp, source)
                val viewerUrl = http.viewerUrl(localIp, source)

                val castError = tryCast(host, mediaUrl, source, item, launch = !auto || !receiverStarted)
                if (castError == null) {
                    failures = 0
                    _state.update {
                        it.copy(
                            transport = CastTransport.CAST,
                            isLoading = false,
                            error = null,
                        )
                    }
                    startPollingAndSlideshow(item)
                    startClockRefreshIfNeeded(item)
                    schedulePreloadNext(index, partnerIndex)
                    return@launch
                }

                if (castError is ReceiverClosedException) {
                    endedOnTv()
                    return@launch
                }
                // Cast działa, tylko ten plik mu nie pasuje. Inny odtwarzacz zamknąłby odbiornik i cały pokaz.
                if (receiverStarted && _state.value.slideshow) throw castError

                val adbLink = graph.link.link
                if (adbLink != null) {
                    val adbTransport = tryAdb(adbLink.connection, mediaUrl, viewerUrl, source.mimeType)
                    if (adbTransport != null) {
                        failures = 0
                        receiverStarted = false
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
                        schedulePreloadNext(index, partnerIndex)
                        return@launch
                    }
                    throw IOException(context.getString(R.string.media_no_receiver))
                }
                throw IOException(context.getString(R.string.media_cast_failed))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (skipFailed(e)) return@launch
                _state.update {
                    it.copy(
                        isLoading = false,
                        transport = CastTransport.NONE,
                        playerState = CastPlayerState.IDLE,
                        slideStartedAtNanos = 0L,
                        error = e.message?.takeIf(String::isNotBlank) ?: context.getString(R.string.media_cast_failed),
                    )
                }
            }
        }
    }

    /** Pokaz omija plik, którego nie udało się pokazać. Zwraca false, gdy to nie pokaz albo nie ma już sensu próbować. */
    private fun skipFailed(cause: Exception): Boolean {
        val s = _state.value
        if (!s.slideshow || s.slideshowPaused || !s.hasNext) return false
        if (++failures >= minOf(s.queue.size, MAX_FAILURES)) return false
        _state.update {
            it.copy(
                isLoading = true,
                transport = CastTransport.NONE,
                playerState = CastPlayerState.BUFFERING,
                slideStartedAtNanos = 0L,
                error = cause.message?.takeIf(String::isNotBlank) ?: context.getString(R.string.media_cast_failed),
            )
        }
        slideshowJob?.cancel()
        slideshowJob = graph.scope.launch {
            delay(failures * SKIP_DELAY_MS)
            advance()
        }
        return true
    }

    /** Ktoś wyszedł z odtwarzacza na TV. Nie wracamy tam sami. */
    private fun endedOnTv() {
        stop(touchTv = false)
        graph.message(R.string.media_ended_on_tv)
    }

    fun retry() {
        val idx = _state.value.currentIndex.takeIf { it >= 0 } ?: if (_state.value.queue.isNotEmpty()) 0 else return
        playIndex(idx)
    }

    fun next() {
        failures = 0
        advance(auto = false)
    }

    private fun advance(auto: Boolean = true) {
        val s = _state.value
        val order = currentPlayOrder(s.queue.size)
        val skipVideos = s.slideshow && !s.settings.playVideos
        val nextIdx = findStepIndex(
            queue = s.queue,
            playOrder = order,
            currentIndex = s.currentIndex,
            delta = 1,
            loop = s.settings.loop,
            skipVideos = skipVideos,
            skipIndex = s.diptychPartnerIndex,
        )
        if (nextIdx != null) {
            play(nextIdx, auto)
        } else if (s.slideshow) {
            // Koniec pokazu bez zapętlania: wyłączamy timer, pozostawiając ostatnie zdjęcie na TV.
            slideshowJob?.cancel()
            _state.update { it.copy(slideshow = false, slideshowPaused = false, slideStartedAtNanos = 0L) }
        }
    }

    fun previous() {
        val s = _state.value
        val order = currentPlayOrder(s.queue.size)
        val skipVideos = s.slideshow && !s.settings.playVideos
        val prevIdx = findStepIndex(
            queue = s.queue,
            playOrder = order,
            currentIndex = s.currentIndex,
            delta = -1,
            loop = s.settings.loop,
            skipVideos = skipVideos,
            skipIndex = null,
        )
        if (prevIdx != null) playIndex(prevIdx)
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
                        positionSec = it.estimatedPositionSec(),
                        updatedAtNanos = System.nanoTime(),
                    )
                }
                if (s.current?.kind == CastMediaKind.VIDEO) startSlideshowIfNeeded(s.current!!)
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
            CastTransport.ADB, CastTransport.BROWSER -> {
                graph.input.click(if (deltaSec >= 0) Keys.FAST_FORWARD else Keys.REWIND)
                _state.update { it.copy(positionSec = (it.estimatedPositionSec() + deltaSec).coerceAtLeast(0.0), updatedAtNanos = System.nanoTime()) }
                if (s.current?.kind == CastMediaKind.VIDEO) startSlideshowIfNeeded(s.current!!)
            }
            CastTransport.NONE -> Unit
        }
    }

    /** Włącza albo wyłącza pokaz slajdów (bez zamykania bieżącego zdjęcia na TV). */
    fun toggleSlideshow() {
        val s = _state.value
        val enabled = !s.slideshow
        slideshowJob?.cancel()
        val order = currentPlayOrder(s.queue.size)
        val partner = if (s.currentIndex in s.queue.indices) {
            findDiptychPartner(s.queue, order, s.currentIndex, s.settings, enabled && !s.settings.playVideos)
        } else null
        val (hasPrev, hasNext) = computeNavFlags(s.queue, order, s.currentIndex, s.settings, enabled, partner)
        _state.update {
            it.copy(
                slideshow = enabled,
                slideshowPaused = false,
                slideStartedAtNanos = 0L,
                diptychPartnerIndex = partner,
                navHasPrevious = hasPrev,
                navHasNext = hasNext,
            )
        }
        val current = _state.value.current
        if (!enabled) {
            if (current != null && _state.value.isActive) startClockRefreshIfNeeded(current)
            return
        }
        if (!_state.value.isActive && _state.value.queue.isNotEmpty()) {
            playIndex(_state.value.currentIndex.coerceAtLeast(0))
        } else if (current != null) {
            if (_state.value.settings.sleepTimerMin > 0 && _state.value.sleepEndsAtMillis == null) {
                scheduleSleepTimer(_state.value.settings.sleepTimerMin)
            }
            startSlideshowIfNeeded(current)
        }
    }

    /** Wstrzymuje lub wznawia odliczanie w aktywnym pokazie bez resetowania kolejki. */
    fun toggleSlideshowPause() {
        val s = _state.value
        if (!s.slideshow) return
        val paused = !s.slideshowPaused
        slideshowJob?.cancel()
        _state.update {
            it.copy(
                slideshowPaused = paused,
                slideStartedAtNanos = 0L,
            )
        }
        val current = _state.value.current ?: return
        if (!paused && _state.value.isActive) {
            startSlideshowIfNeeded(current)
        } else if (paused && _state.value.isActive) {
            startClockRefreshIfNeeded(current)
        }
    }

    /** Obraca bieżące zdjęcie o wielokrotność 90° i natychmiast odświeża obraz na TV. */
    fun rotateCurrent(deltaDeg: Int) {
        val s = _state.value
        val idx = s.currentIndex
        val item = s.queue.getOrNull(idx) ?: return
        if (item.kind != CastMediaKind.PHOTO || item.isAnimatedGif) return
        val newDeg = ((item.rotationDeg + deltaDeg) % 360 + 360) % 360
        val updatedItem = item.copy(rotationDeg = newDeg)
        val updatedQueue = s.queue.toMutableList().apply { set(idx, updatedItem) }
        evictPhotoCacheFor(item.id)
        val order = currentPlayOrder(updatedQueue.size)
        val partner = findDiptychPartner(updatedQueue, order, idx, s.settings, s.slideshow && !s.settings.playVideos)
        val (hasPrev, hasNext) = computeNavFlags(updatedQueue, order, idx, s.settings, s.slideshow, partner)
        _state.update {
            it.copy(
                queue = updatedQueue,
                diptychPartnerIndex = partner,
                navHasPrevious = hasPrev,
                navHasNext = hasNext,
                renderVersion = it.renderVersion + 1,
            )
        }
        if (s.isActive) playIndex(idx)
    }

    /** Sortuje kolejkę chronologicznie według daty wykonania EXIF (zachowując aktualnie wybrane zdjęcie). */
    fun sortByExifDate() {
        val s = _state.value
        if (s.queue.size < 2) return
        val currentId = s.current?.id
        val sorted = sortQueueChronologically(s.queue)
        val newIdx = currentId?.let { id -> sorted.indexOfFirst { it.id == id } }?.takeIf { it >= 0 } ?: s.currentIndex
        val updatedSettings = if (s.settings.shuffle) s.settings.copy(shuffle = false) else s.settings
        synchronized(orderLock) {
            playOrder = sorted.indices.toList()
        }
        val partner = if (newIdx in sorted.indices) {
            findDiptychPartner(sorted, sorted.indices.toList(), newIdx, updatedSettings, s.slideshow && !updatedSettings.playVideos)
        } else null
        val (hasPrev, hasNext) = computeNavFlags(sorted, sorted.indices.toList(), newIdx, updatedSettings, s.slideshow, partner)
        _state.update {
            it.copy(
                queue = sorted,
                currentIndex = newIdx,
                settings = updatedSettings,
                diptychPartnerIndex = partner,
                navHasPrevious = hasPrev,
                navHasNext = hasNext,
            )
        }
        if (updatedSettings != s.settings) saveSettings()
        syncServerSources(_state.value)
        graph.message(R.string.media_sorted_by_date)
    }

    fun removeAt(index: Int) {
        val s = _state.value
        if (index !in s.queue.indices) return
        val removed = s.queue[index]
        val nextQueue = s.queue.toMutableList().apply { removeAt(index) }
        synchronized(serverLock) { server?.unregister(removed.id) }
        evictPhotoCacheFor(removed.id)
        if (nextQueue.none { it.uri == removed.uri }) graph.files.release(removed.uri)
        synchronized(orderLock) {
            playOrder = playOrder
                .filter { it != index }
                .map { if (it > index) it - 1 else it }
                .takeIf { it.size == nextQueue.size }
                ?: nextQueue.indices.toList()
        }

        when {
            nextQueue.isEmpty() -> {
                _state.update {
                    it.copy(
                        queue = emptyList(),
                        currentIndex = -1,
                        slideshow = false,
                        slideshowPaused = false,
                        slideStartedAtNanos = 0L,
                        diptychPartnerIndex = null,
                        navHasPrevious = false,
                        navHasNext = false,
                    )
                }
                stop()
            }
            index < s.currentIndex -> {
                val nextIdx = s.currentIndex - 1
                val order = currentPlayOrder(nextQueue.size)
                val partner = findDiptychPartner(nextQueue, order, nextIdx, s.settings, s.slideshow && !s.settings.playVideos)
                val (hasPrev, hasNext) = computeNavFlags(nextQueue, order, nextIdx, s.settings, s.slideshow, partner)
                _state.update {
                    it.copy(
                        queue = nextQueue,
                        currentIndex = nextIdx,
                        diptychPartnerIndex = partner,
                        navHasPrevious = hasPrev,
                        navHasNext = hasNext,
                    )
                }
            }
            index == s.currentIndex -> {
                val targetIdx = index.coerceAtMost(nextQueue.lastIndex)
                val order = currentPlayOrder(nextQueue.size)
                val partner = findDiptychPartner(nextQueue, order, targetIdx, s.settings, s.slideshow && !s.settings.playVideos)
                val (hasPrev, hasNext) = computeNavFlags(nextQueue, order, targetIdx, s.settings, s.slideshow, partner)
                _state.update {
                    it.copy(
                        queue = nextQueue,
                        currentIndex = targetIdx,
                        diptychPartnerIndex = partner,
                        navHasPrevious = hasPrev,
                        navHasNext = hasNext,
                    )
                }
                if (s.isActive) playIndex(targetIdx)
            }
            else -> {
                val order = currentPlayOrder(nextQueue.size)
                val partner = if (s.currentIndex in nextQueue.indices) {
                    findDiptychPartner(nextQueue, order, s.currentIndex, s.settings, s.slideshow && !s.settings.playVideos)
                } else null
                val (hasPrev, hasNext) = computeNavFlags(nextQueue, order, s.currentIndex, s.settings, s.slideshow, partner)
                val partnerWasRemoved = s.diptychPartnerIndex == index
                _state.update {
                    it.copy(
                        queue = nextQueue,
                        diptychPartnerIndex = partner,
                        navHasPrevious = hasPrev,
                        navHasNext = hasNext,
                        renderVersion = if (partnerWasRemoved) it.renderVersion + 1 else it.renderVersion,
                    )
                }
                if (partnerWasRemoved && s.isActive && s.currentIndex in nextQueue.indices) {
                    playIndex(s.currentIndex)
                }
            }
        }
    }

    fun clearQueue() {
        stop()
        val cleared = _state.value.queue.map { it.uri }
        synchronized(orderLock) { playOrder = emptyList() }
        _state.update {
            it.copy(
                queue = emptyList(),
                currentIndex = -1,
                diptychPartnerIndex = null,
                navHasPrevious = false,
                navHasNext = false,
                error = null,
            )
        }
        releaseUnused(cleared)
    }

    /** Zatrzymuje odtwarzanie na TV, zamyka lokalny serwer HTTP i połączenie Cast. */
    fun stop() = stop(touchTv = true)

    /** @param touchTv false, gdy na TV działa już coś innego i nie wolno w tym naciskać klawiszy */
    private fun stop(touchTv: Boolean) {
        val prevTransport = _state.value.transport
        val prevItem = _state.value.current
        loadJob?.cancel()
        statusJob?.cancel()
        pollJob?.cancel()
        slideshowJob?.cancel()
        preloadJob?.cancel()
        sleepJob?.cancel()
        clockJob?.cancel()
        closedJob?.cancel()
        receiverStarted = false
        failures = 0
        synchronized(photoLock) { photoCache.clear() }
        _state.update {
            it.copy(
                transport = CastTransport.NONE,
                isLoading = false,
                playerState = CastPlayerState.IDLE,
                positionSec = 0.0,
                durationSec = null,
                slideshow = false,
                slideshowPaused = false,
                slideStartedAtNanos = 0L,
                sleepEndsAtMillis = null,
                error = null,
            )
        }
        synchronized(serverLock) {
            runCatching { server?.close() }.let {}
            server = null
        }
        if (touchTv && (prevTransport == CastTransport.ADB || prevTransport == CastTransport.BROWSER)) {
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

    private suspend fun tryCast(host: String, mediaUrl: String, source: MediaSource, item: CastMediaItem, launch: Boolean): Exception? = try {
        val client = castMutex.withLock {
            val existing = castClient
            if (existing != null && !existing.isClosed && castHost == host && !existing.receiverClosed.isCompleted) {
                existing
            } else {
                runCatching { existing?.close() }.let {}
                CastClient.connect(host, graph.lan::newSocket, castPort).also {
                    castClient = it
                    castHost = host
                }
            }
        }
        val initial = client.load(mediaUrl, source.mimeType, item.name, isImage = item.kind == CastMediaKind.PHOTO, launch = launch)
        receiverStarted = true
        _state.update {
            it.copy(
                playerState = initial.playerState,
                positionSec = initial.currentTimeSec,
                durationSec = initial.durationSec,
                updatedAtNanos = initial.updatedAtNanos,
            )
        }
        observeCastStatus(client, item, initial.mediaSessionId)
        closedJob?.cancel()
        closedJob = graph.scope.launch {
            client.receiverClosed.await()
            endedOnTv()
        }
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
                if (item.kind == CastMediaKind.VIDEO && cs.playerState == CastPlayerState.IDLE) {
                    if (sawActivePlayback && cs.idleReason == "FINISHED" && _state.value.hasNext) {
                        failures = 0
                        advance()
                    } else if (cs.idleReason == "ERROR") {
                        skipFailed(IOException(context.getString(R.string.media_video_failed)))
                    }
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

    /**
     * Odlicza czas do następnego slajdu. Koniec filmu na Cast zgłasza sam odbiornik. Odtwarzacz uruchomiony przez ADB
     * nic nie mówi, więc wtedy liczymy długość filmu z pliku.
     */
    private fun startSlideshowIfNeeded(item: CastMediaItem) {
        slideshowJob?.cancel()
        val s = _state.value
        val running = s.slideshow && !s.slideshowPaused && s.hasNext
        if (item.kind == CastMediaKind.VIDEO && running && (s.transport == CastTransport.ADB || s.transport == CastTransport.BROWSER)) {
            if (s.playerState != CastPlayerState.PAUSED) slideshowJob = graph.scope.launch {
                val length = runInterruptible(Dispatchers.IO) { videoLengthMs(item.uri) }
                waitThenAdvance(
                    if (length == null) s.settings.intervalMs
                    else (length - (_state.value.estimatedPositionSec() * 1000).toLong()).coerceAtLeast(0) + VIDEO_MARGIN_MS,
                )
            }
            return
        }
        if (item.kind != CastMediaKind.PHOTO || !s.slideshow || s.slideshowPaused || !s.hasNext) {
            _state.update { it.copy(slideStartedAtNanos = 0L) }
            return
        }
        val intervalMs = s.settings.intervalMs
        val startedAt = System.nanoTime()
        _state.update { it.copy(slideStartedAtNanos = startedAt) }
        slideshowJob = graph.scope.launch { waitThenAdvance(intervalMs) }
    }

    private suspend fun waitThenAdvance(waitMs: Long) {
        // Przez ADB nikt nie zgłosi wyjścia z odtwarzacza, więc sprawdzamy, czy na TV jest nadal ta sama aplikacja.
        val check = _state.value.transport.let { it == CastTransport.ADB || it == CastTransport.BROWSER }
        val settle = if (check) minOf(APP_START_MS, waitMs / 2) else 0L
        delay(settle)
        val player = if (check) foregroundApp() else null
        delay(waitMs - settle)
        if (player != null && !player.startsWith("com.android.intentresolver") && player != "android") {
            val now = foregroundApp()
            if (now != null && now != player) return endedOnTv()
        }
        val current = _state.value
        if (current.isActive && current.slideshow && !current.slideshowPaused) advance()
    }

    private suspend fun foregroundApp(): String? = try {
        graph.link.link?.connection?.shell(MacroRecorder.FOREGROUND)?.stdout?.let(MacroRecorder::parseForeground)
    } catch (_: IOException) {
        null
    }

    private fun videoLengthMs(uri: Uri): Long? {
        val reader = MediaMetadataRetriever()
        return try {
            reader.setDataSource(context, uri)
            reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()?.takeIf { it > 0 }
        } catch (_: RuntimeException) {
            null
        } finally {
            reader.release()
        }
    }

    private fun scheduleSleepTimer(minutes: Int) {
        sleepJob?.cancel()
        if (minutes <= 0) {
            _state.update { it.copy(sleepEndsAtMillis = null) }
            return
        }
        val durationMs = minutes * 60_000L
        _state.update { it.copy(sleepEndsAtMillis = System.currentTimeMillis() + durationMs) }
        sleepJob = graph.scope.launch {
            delay(durationMs)
            if (_state.value.isActive) {
                stop()
                graph.message(R.string.media_sleep_stopped)
            }
        }
    }

    private fun cancelSleepTimer() {
        sleepJob?.cancel()
        sleepJob = null
        _state.update { it.copy(sleepEndsAtMillis = null) }
    }

    /** Odświeża zegar co pełną minutę, gdy na TV stoi statyczne zdjęcie z włączoną nakładką zegara (tryb ramki). */
    private fun startClockRefreshIfNeeded(item: CastMediaItem) {
        clockJob?.cancel()
        val s = _state.value
        if (!s.isActive || s.transport != CastTransport.CAST || !s.settings.showClock) return
        if (item.kind != CastMediaKind.PHOTO || item.isAnimatedGif) return
        if (s.slideshow && !s.slideshowPaused && s.hasNext && s.settings.intervalSec <= 60) return

        clockJob = graph.scope.launch {
            while (isActive) {
                val now = System.currentTimeMillis()
                val waitMs = (60_000L - (now % 60_000L)) + 250L
                delay(waitMs)
                val snap = _state.value
                val active = snap.current
                if (!snap.isActive || snap.transport != CastTransport.CAST || !snap.settings.showClock || active == null || active.id != item.id) {
                    break
                }
                if (snap.slideshow && !snap.slideshowPaused && snap.hasNext && snap.settings.intervalSec <= 60) {
                    break
                }
                val host = castHost ?: break
                val localIp = runCatching { runInterruptible(Dispatchers.IO) { graph.lan.localIpv4(host) } }.getOrNull() ?: break
                val nextVersion = snap.renderVersion + 1
                _state.update { it.copy(renderVersion = nextVersion) }
                val http = synchronized(serverLock) { server?.takeUnless { it.isClosed } } ?: break
                val source = sourceFor(active, snap.diptychPartner, snap.settings, nextVersion)
                http.register(source)
                val url = http.mediaUrl(localIp, source)
                try {
                    castMutex.withLock { castClient }?.load(url, source.mimeType, active.name, isImage = true, launch = false)
                } catch (_: ReceiverClosedException) {
                    break
                } catch (_: IOException) {
                    // Następna próba za minutę.
                }
            }
        }
    }

    /** Wstępnie renderuje kolejny slajd w tle, aby przejście w pokazie było natychmiastowe bez zacięcia. */
    private fun schedulePreloadNext(currentIndex: Int, partnerIndex: Int?) {
        preloadJob?.cancel()
        val s = _state.value
        val order = currentPlayOrder(s.queue.size)
        val skipVideos = s.slideshow && !s.settings.playVideos
        val nextIdx = findStepIndex(
            queue = s.queue,
            playOrder = order,
            currentIndex = currentIndex,
            delta = 1,
            loop = s.settings.loop,
            skipVideos = skipVideos,
            skipIndex = partnerIndex,
        ) ?: return
        val nextItem = s.queue.getOrNull(nextIdx) ?: return
        if (nextItem.kind != CastMediaKind.PHOTO || nextItem.isAnimatedGif) return
        val nextPartner = findDiptychPartner(s.queue, order, nextIdx, s.settings, skipVideos)?.let(s.queue::getOrNull)
        val settingsSnapshot = s.settings
        preloadJob = graph.scope.launch(Dispatchers.IO) {
            runCatching { getOrRenderPhoto(nextItem, nextPartner, settingsSnapshot) }.let {}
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

    private fun syncServerSources(stateSnapshot: MediaCastState) {
        val http = synchronized(serverLock) { server?.takeUnless { it.isClosed } } ?: return
        http.replaceAll(
            stateSnapshot.queue.mapIndexed { idx, item ->
                val partner = if (idx == stateSnapshot.currentIndex) stateSnapshot.diptychPartner else null
                sourceFor(item, partner, stateSnapshot.settings, stateSnapshot.renderVersion)
            },
        )
    }

    private fun sourceFor(
        item: CastMediaItem,
        partner: CastMediaItem?,
        settings: SlideshowSettings,
        renderVersion: Int,
    ): MediaSource =
        if (item.kind == CastMediaKind.PHOTO && !item.isAnimatedGif) {
            NormalizedPhotoSource(
                resolver = context.contentResolver,
                item = item,
                partner = partner,
                settings = settings,
                renderVersion = renderVersion,
                render = ::getOrRenderPhoto,
            )
        } else {
            DirectContentSource(context.contentResolver, item)
        }

    /**
     * Renderuje kompozycję slajdu 16:9 przez [SlideRenderer] i trzyma 3 ostatnie wyniki w pamięci LRU
     * (bieżący, kolejny z preloadu i poprzedni), aby przełączanie zdjęć było natychmiastowe.
     */
    private fun getOrRenderPhoto(
        item: CastMediaItem,
        partner: CastMediaItem?,
        settings: SlideshowSettings,
    ): ByteArray? {
        val clockBucket = if (settings.showClock) System.currentTimeMillis() / 60_000L else 0L
        val key = buildCacheKey(item, partner, settings, clockBucket)
        synchronized(photoLock) {
            photoCache[key]?.let { return it }
        }
        val rendered = SlideRenderer.render(
            resolver = context.contentResolver,
            primary = item,
            companion = partner,
            settings = settings,
        ) ?: return null
        synchronized(photoLock) {
            photoCache[key] = rendered
        }
        return rendered
    }

    private fun evictPhotoCacheFor(itemId: String) = synchronized(photoLock) {
        val it = photoCache.entries.iterator()
        while (it.hasNext()) {
            val key = it.next().key
            if (key.startsWith("$itemId:") || key.contains("+$itemId:")) it.remove()
        }
    }

    private fun currentPlayOrder(queueSize: Int): List<Int> = synchronized(orderLock) {
        if (playOrder.size == queueSize) playOrder else (0 until queueSize).toList().also { playOrder = it }
    }

    private class NormalizedPhotoSource(
        private val resolver: ContentResolver,
        private val item: CastMediaItem,
        private val partner: CastMediaItem?,
        private val settings: SlideshowSettings,
        private val renderVersion: Int,
        private val render: (CastMediaItem, CastMediaItem?, SlideshowSettings) -> ByteArray?,
    ) : MediaSource {
        override val id: String get() = item.id
        override val fileName: String get() = "${item.name.substringBeforeLast('.')}_v$renderVersion.jpg"
        override val mimeType: String get() = "image/jpeg"

        override fun open(offset: Long): OpenedMedia {
            val rendered = render(item, partner, settings)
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
        private const val MAX_PHOTO_CACHE = 3
        private const val STATUS_POLL_MS = 5_000L
        private const val MAX_FAILURES = 5
        private const val SKIP_DELAY_MS = 2_000L
        private const val APP_START_MS = 2_500L

        /** Zapas na uruchomienie odtwarzacza na TV. */
        private const val VIDEO_MARGIN_MS = 3_000L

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

        internal fun buildCacheKey(
            item: CastMediaItem,
            partner: CastMediaItem?,
            settings: SlideshowSettings,
            clockBucket: Long,
        ): String = buildString {
            append(item.id).append(':').append(item.rotationDeg)
            if (partner != null) append('+').append(partner.id).append(':').append(partner.rotationDeg)
            append('|').append(settings.fitMode.ordinal)
            append('|').append(if (settings.showExif) 1 else 0)
            append(if (settings.showMap) 1 else 0)
            append(if (settings.showClock) 1 else 0)
            append('|').append(settings.quality.ordinal)
            if (clockBucket != 0L) append('|').append(clockBucket)
        }

        /** Tworzy kolejność odtwarzania; przy losowaniu kotwiczy bieżący indeks na pozycji 0, by nie skakać po ekranie. */
        internal fun buildPlayOrder(
            size: Int,
            currentIndex: Int,
            shuffle: Boolean,
            random: Random = Random.Default,
        ): List<Int> {
            if (size <= 0) return emptyList()
            if (!shuffle) return (0 until size).toList()
            val rest = (0 until size).filter { it != currentIndex }.shuffled(random)
            return if (currentIndex in 0 until size) listOf(currentIndex) + rest else rest
        }

        /** Wyznacza indeks kolejnego (`delta > 0`) lub poprzedniego (`delta < 0`) elementu z uwzględnieniem losowania, pętli, dyptyku i pomijania filmów. */
        internal fun findStepIndex(
            queue: List<CastMediaItem>,
            playOrder: List<Int>,
            currentIndex: Int,
            delta: Int,
            loop: Boolean,
            skipVideos: Boolean,
            skipIndex: Int? = null,
        ): Int? {
            if (queue.size <= 1 || currentIndex !in queue.indices || delta == 0) return null
            val order = if (playOrder.size == queue.size) playOrder else queue.indices.toList()
            val pos = order.indexOf(currentIndex)
            if (pos < 0) return null
            val step = if (delta > 0) 1 else -1
            for (k in 1 until order.size) {
                val rawPos = pos + k * step
                if (!loop && rawPos !in order.indices) return null
                val wrapped = ((rawPos % order.size) + order.size) % order.size
                val candidate = order[wrapped]
                if (candidate == currentIndex) continue
                if (delta > 0 && candidate == skipIndex) continue
                if (skipVideos && queue[candidate].kind == CastMediaKind.VIDEO) continue
                return candidate
            }
            return null
        }

        /** W trybie Dyptyk 2× dobiera drugie pionowe zdjęcie z kolejki obok bieżącego pionowego zdjęcia. */
        internal fun findDiptychPartner(
            queue: List<CastMediaItem>,
            playOrder: List<Int>,
            currentIndex: Int,
            settings: SlideshowSettings,
            skipVideos: Boolean,
        ): Int? {
            if (settings.fitMode != SlideFitMode.DIPTYCH) return null
            val current = queue.getOrNull(currentIndex) ?: return null
            if (current.kind != CastMediaKind.PHOTO || current.isAnimatedGif || !current.effectivePortrait) return null
            val nextIdx = findStepIndex(
                queue = queue,
                playOrder = playOrder,
                currentIndex = currentIndex,
                delta = 1,
                loop = settings.loop,
                skipVideos = skipVideos,
                skipIndex = null,
            ) ?: return null
            val partner = queue.getOrNull(nextIdx) ?: return null
            if (partner.kind != CastMediaKind.PHOTO || partner.isAnimatedGif || !partner.effectivePortrait) return null
            return nextIdx
        }

        internal fun sortQueueChronologically(queue: List<CastMediaItem>): List<CastMediaItem> =
            queue.sortedWith(
                compareBy<CastMediaItem> { it.exif?.takenAtEpochMs == null }
                    .thenBy { it.exif?.takenAtEpochMs ?: Long.MAX_VALUE }
                    .thenBy { it.name.lowercase(Locale.ROOT) },
            )

        private fun computeNavFlags(
            queue: List<CastMediaItem>,
            playOrder: List<Int>,
            currentIndex: Int,
            settings: SlideshowSettings,
            slideshow: Boolean,
            diptychPartnerIndex: Int?,
        ): Pair<Boolean, Boolean> {
            val skipVideos = slideshow && !settings.playVideos
            val hasPrev = findStepIndex(queue, playOrder, currentIndex, -1, settings.loop, skipVideos, null) != null
            val hasNext = findStepIndex(queue, playOrder, currentIndex, 1, settings.loop, skipVideos, diptychPartnerIndex) != null
            return hasPrev to hasNext
        }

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

        fun describeMedia(resolver: ContentResolver, uri: Uri, includeExif: Boolean = false): CastMediaItem? {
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
            val exif = if (includeExif && kind == CastMediaKind.PHOTO && !resolvedMime.equals("image/gif", ignoreCase = true)) {
                PhotoMetadata.read(resolver, uri)
            } else null
            return CastMediaItem(
                id = UUID.randomUUID().toString().replace("-", "").take(12),
                uri = uri,
                name = safeName,
                mimeType = resolvedMime,
                size = size,
                kind = kind,
                exif = exif,
            )
        }
    }
}
