package io.github.jack4b.leelboxpilot

import io.github.jack4b.leelboxpilot.adb.shell
import io.github.jack4b.leelboxpilot.data.HelperState
import io.github.jack4b.leelboxpilot.data.LinkState
import io.github.jack4b.leelboxpilot.data.TvLink
import io.github.jack4b.leelboxpilot.data.WifiState
import io.github.jack4b.leelboxpilot.tools.HelperException
import io.github.jack4b.leelboxpilot.tools.MediaSessions
import io.github.jack4b.leelboxpilot.tools.TvNowPlaying
import io.github.jack4b.leelboxpilot.tools.TvPlaybackState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException

/**
 * Moduł „Teraz odtwarzane”: co gra na TV, ile zostało i co można z tym zrobić.
 * Czyta sesje przez pomocnika na TV, a bez niego z `dumpsys media_session`, gdzie brakuje czasu trwania.
 * Box jest pytany tylko wtedy, gdy moduł jest włączony i widać któryś ekran aplikacji.
 */
class NowPlayingMonitor(private val graph: AppGraph) {
    private val _state = MutableStateFlow<TvNowPlaying?>(null)
    val state: StateFlow<TvNowPlaying?> = _state.asStateFlow()

    private val _sheetOpen = MutableStateFlow(false)
    val sheetOpen: StateFlow<Boolean> = _sheetOpen.asStateFlow()

    @Volatile private var frozenForTest = false
    private val wake = Channel<Long>(Channel.CONFLATED)

    /** Aplikacja widoczna na TV. Zna ją tylko pilot Wi-Fi. */
    private val foreground: String get() = (graph.wifi.state.value as? WifiState.Connected)?.remote?.app?.value.orEmpty()

    @OptIn(ExperimentalCoroutinesApi::class)
    private val foregroundChanges: Flow<String> = graph.wifi.state.flatMapLatest { (it as? WifiState.Connected)?.remote?.app ?: flowOf("") }

    init {
        graph.scope.launch {
            val enabled = graph.settings.settings.map { it.nowPlaying.enabled }.distinctUntilChanged()
            val link = graph.link.state.map { (it as? LinkState.Connected)?.link }.distinctUntilChanged()
            combine(enabled, link) { on, current -> if (on) current else null }.distinctUntilChanged().collectLatest { current ->
                if (frozenForTest) return@collectLatest
                if (current == null) clear() else graph.visible.collectLatest { visible -> if (visible) poll(current) }
            }
        }
        graph.scope.launch { foregroundChanges.distinctUntilChanged().collect { refreshSoon(APP_SETTLE_MS) } }
    }

    private suspend fun poll(link: TvLink) {
        var failures = 0
        while (!link.connection.isClosed) {
            try {
                val next = choose(read(link))
                failures = 0
                if (!frozenForTest) _state.value = next
            } catch (_: IOException) {
                // Pojedynczy nieudany odczyt nie znaczy, że nic nie gra.
                if (++failures >= MAX_FAILURES && !frozenForTest) _state.value = null
            }
            val pause = if (_state.value != null) ACTIVE_POLL_MS else IDLE_POLL_MS
            // Klawisz naciśnięty na telefonie skraca czekanie. Kolejny odsuwa odczyt, aż TV zdąży zareagować.
            var wait = withTimeoutOrNull(pause) { wake.receive() }
            while (wait != null) wait = withTimeoutOrNull(wait) { wake.receive() }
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
    fun refreshSoon(delayMs: Long = KEY_SETTLE_MS) {
        wake.trySend(delayMs)
    }

    /** Jednorazowa diagnostyka na żądanie w Ustawieniach (działa nawet zanim moduł zostanie włączony). */
    suspend fun diagnose(): Pair<TvNowPlaying?, String> {
        val sessions = read(graph.requireLink())
        return choose(sessions) to MediaSessions.diagnosticSummary(sessions)
    }

    /** Dla testów UI: ustawia stan podglądu bez uruchamiania pollingu ADB. */
    internal fun setStateForTest(value: TvNowPlaying?) {
        frozenForTest = true
        _state.value = value
    }

    private suspend fun read(link: TvLink): List<TvNowPlaying> {
        val helper = (graph.link.helper.value as? HelperState.Ready)?.helper
        if (helper != null) {
            try {
                return helper.media()
            } catch (_: HelperException) {
                // Przed Androidem 12 powłoka nie ma dostępu do sesji.
            }
        }
        return MediaSessions.parse(link.connection.shell(MediaSessions.COMMAND, timeoutMs = 6_000).stdout)
    }

    private fun choose(sessions: List<TvNowPlaying>): TvNowPlaying? = chooseSession(sessions, foreground)

    companion object {
        private const val ACTIVE_POLL_MS = 4_000L
        private const val IDLE_POLL_MS = 6_000L
        private const val KEY_SETTLE_MS = 450L
        private const val APP_SETTLE_MS = 1_000L
        private const val MAX_FAILURES = 3

        /**
         * Nie każda wersja TiviMate i innych odtwarzaczy IPTV zgłasza sesję. Gdy taka aplikacja jest na ekranie,
         * a nic innego nie gra, i tak pokazujemy ją z klawiszami kanałów.
         */
        internal fun chooseSession(sessions: List<TvNowPlaying>, foreground: String): TvNowPlaying? {
            val best = MediaSessions.pick(sessions, foreground)
            val liveTv = TvPlayers.recognize(foreground)?.kind == TvPlayerKind.LIVE_TV
            return if (liveTv && best?.packageName != foreground && best?.isPlaying != true && best?.isBuffering != true) {
                TvNowPlaying(foreground, title = "", state = TvPlaybackState.OTHER)
            } else best
        }
    }
}
