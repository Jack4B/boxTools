package io.github.jack4b.leelboxpilot

import io.github.jack4b.leelboxpilot.adb.shell
import io.github.jack4b.leelboxpilot.data.LinkState
import io.github.jack4b.leelboxpilot.data.WifiState
import io.github.jack4b.leelboxpilot.tools.MediaSessions
import io.github.jack4b.leelboxpilot.tools.TvNowPlaying
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.IOException

/**
 * Moduł dodatkowy „Teraz odtwarzane”: gdy włączony w Ustawieniach, okresowo odczytuje aktywną sesję
 * multimedialną z boxa przez ADB (`dumpsys media_session` — TiviMate Pro 6+, YouTube, SmartTube,
 * Spotify, Plex, VLC, Kodi, Netflix) i udostępnia ją paskom wariantu A/C oraz arkuszowi szczegółów.
 */
class NowPlayingMonitor(private val graph: AppGraph) {
    private val _state = MutableStateFlow<TvNowPlaying?>(null)
    val state: StateFlow<TvNowPlaying?> = _state.asStateFlow()

    private val _sheetOpen = MutableStateFlow(false)
    val sheetOpen: StateFlow<Boolean> = _sheetOpen.asStateFlow()

    @Volatile private var frozenForTest = false
    private var refreshJob: Job? = null

    init {
        graph.scope.launch {
            val enabledFlow = graph.settings.settings.map { it.nowPlaying.enabled }.distinctUntilChanged()
            val linkFlow = graph.link.state.map { (it as? LinkState.Connected)?.link }.distinctUntilChanged()
            combine(enabledFlow, linkFlow) { enabled, link -> if (enabled) link else null }
                .distinctUntilChanged()
                .collectLatest { link ->
                    if (frozenForTest) return@collectLatest
                    if (link == null) {
                        _state.value = null
                        _sheetOpen.value = false
                        return@collectLatest
                    }
                    while (isActive && !link.connection.isClosed) {
                        val next = try {
                            readOnce(link.connection)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: IOException) {
                            null
                        }
                        if (!frozenForTest) _state.value = next
                        delay(if (next != null) ACTIVE_POLL_MS else IDLE_POLL_MS)
                    }
                }
        }
    }

    fun openSheet() {
        if (_state.value != null) _sheetOpen.value = true
    }

    fun closeSheet() {
        _sheetOpen.value = false
    }

    fun clear() {
        if (!frozenForTest) _state.value = null
        _sheetOpen.value = false
    }

    /** Wywołuje szybkie odświeżenie po naciśnięciu Play/Pauza, ±10s lub CH± w pasku/arkuszu. */
    fun refreshSoon(delayMs: Long = 450L) {
        if (frozenForTest) return
        val link = graph.link.link ?: return
        if (graph.appSettings.value?.nowPlaying?.enabled != true) return
        refreshJob?.cancel()
        refreshJob = graph.scope.launch {
            delay(delayMs)
            val parsed = runCatching { readOnce(link.connection) }.getOrNull()
            if (!frozenForTest) _state.value = parsed
        }
    }

    /** Jednorazowa diagnostyka na żądanie w Ustawieniach (działa nawet zanim moduł zostanie włączony). */
    suspend fun diagnose(): Pair<TvNowPlaying?, String> {
        val connection = graph.requireLink().connection
        val raw = connection.shell(MediaSessions.COMMAND, timeoutMs = 8_000).stdout
        val preferred = (graph.wifi.state.value as? WifiState.Connected)?.remote?.app?.value.orEmpty()
        val active = MediaSessions.parseActive(raw, preferredPackage = preferred)
        return active to MediaSessions.diagnosticSummary(raw)
    }

    /** Dla testów UI: ustawia stan podglądu bez uruchamiania pollingu ADB. */
    internal fun setStateForTest(value: TvNowPlaying?) {
        frozenForTest = true
        _state.value = value
    }

    private suspend fun readOnce(connection: io.github.jack4b.leelboxpilot.adb.AdbConnection): TvNowPlaying? {
        val raw = connection.shell(MediaSessions.COMMAND, timeoutMs = 6_000).stdout
        val preferred = (graph.wifi.state.value as? WifiState.Connected)?.remote?.app?.value.orEmpty()
        return MediaSessions.parseActive(raw, preferredPackage = preferred)
    }

    companion object {
        private const val ACTIVE_POLL_MS = 4_000L
        private const val IDLE_POLL_MS = 6_000L
    }
}
