package io.github.jack4b.leelboxpilot.tools

import kotlin.math.roundToLong

/** Stan aktywnej sesji multimedialnej na Android TV (odczytany z `dumpsys media_session`). */
enum class TvPlaybackState {
    PLAYING,
    PAUSED,
    BUFFERING,
    STOPPED,
    OTHER,
}

/**
 * Informacja „Teraz odtwarzane” dla aktualnie grającego programu/filmu/utworu na TV
 * (TiviMate Pro 6+, YouTube, SmartTube, Spotify, Plex, VLC, Kodi, Netflix itd.).
 */
data class TvNowPlaying(
    val packageName: String,
    val title: String,
    val subtitle: String = "",
    val state: TvPlaybackState = TvPlaybackState.PLAYING,
    val active: Boolean = true,
    /** Pozycja odtwarzania w milisekundach; -1 gdy player jej nie podaje. */
    val positionMs: Long = -1L,
    /** Czas trwania programu/utworu w milisekundach; <= 0 dla kanału live bez znanego końca. */
    val durationMs: Long = -1L,
    val speed: Float = 1f,
    val capturedAtNanos: Long = System.nanoTime(),
    val capturedAtWallMs: Long = System.currentTimeMillis(),
) {
    val isPlaying: Boolean get() = state == TvPlaybackState.PLAYING
    val isPaused: Boolean get() = state == TvPlaybackState.PAUSED
    val isBuffering: Boolean get() = state == TvPlaybackState.BUFFERING
    val hasTimeline: Boolean get() = durationMs > 0L && positionMs >= 0L

    /** Szacowana bieżąca pozycja w milisekundach (płynnie odliczana między odczytami z TV). */
    fun estimatedPositionMs(nowNanos: Long = System.nanoTime()): Long {
        if (positionMs < 0L) return -1L
        val elapsedMs = if (state == TvPlaybackState.PLAYING && speed > 0f) {
            (((nowNanos - capturedAtNanos).coerceAtLeast(0L) / 1_000_000.0) * speed.toDouble()).roundToLong()
        } else 0L
        val estimate = (positionMs + elapsedMs).coerceAtLeast(0L)
        return if (durationMs > 0L) estimate.coerceAtMost(durationMs) else estimate
    }

    /** Pozostały czas do końca w milisekundach, lub `null` gdy player nie podał czasu trwania. */
    fun remainingMs(nowNanos: Long = System.nanoTime()): Long? {
        if (!hasTimeline) return null
        val pos = estimatedPositionMs(nowNanos)
        if (pos < 0L) return null
        return (durationMs - pos).coerceAtLeast(0L)
    }

    /** Postęp odtwarzania w zakresie [0f..1f], lub `null` dla strumienia bez czasu trwania. */
    fun progress(nowNanos: Long = System.nanoTime()): Float? {
        if (!hasTimeline) return null
        val pos = estimatedPositionMs(nowNanos)
        if (pos < 0L) return null
        return (pos.toDouble() / durationMs.toDouble()).toFloat().coerceIn(0f, 1f)
    }

    /** Szacowana godzina zakończenia (epoch ms) do wyświetlenia np. „koniec 22:45”. */
    fun estimatedEndWallMs(nowNanos: Long = System.nanoTime()): Long? {
        val rem = remainingMs(nowNanos) ?: return null
        val elapsedWallMs = (nowNanos - capturedAtNanos).coerceAtLeast(0L) / 1_000_000L
        return capturedAtWallMs + elapsedWallMs + rem
    }
}

/**
 * Parser wyjścia `dumpsys media_session` z Android TV / Google TV (Android 9–16).
 * Obsługuje zarówno format `PlaybackState {state=3, position=...}` jak i nowszy `state=PLAYING(3)`,
 * a także wyciąga metadane z pola `description=...` oraz opcjonalny czas trwania (`DURATION`).
 */
object MediaSessions {
    const val COMMAND = "dumpsys media_session"

    private val PACKAGE_RE = Regex("""\bpackage=([A-Za-z0-9._]+)""")
    private val ACTIVE_RE = Regex("""\bactive=(true|false)""")
    private val STATE_BLOCK_RE = Regex("""state=PlaybackState\s*\{([^}]+)\}""")
    private val STATE_NUM_RE = Regex("""\bstate=(?:([A-Z_]+)\((\d+)\)|(\d+)|([A-Z_]+))""")
    private val POSITION_RE = Regex("""\bposition=(-?\d+)""")
    private val SPEED_RE = Regex("""\bspeed=(-?\d+(?:\.\d+)?)""")
    private val DURATION_RE = Regex("""(?:android\.media\.metadata\.DURATION|METADATA_KEY_DURATION|\bduration)\s*[=:]\s*(\d+)""", RegexOption.IGNORE_CASE)
    private val DESCRIPTION_RE = Regex("""description=(.+)$""")
    private val SESSION_START_RE = Regex("""^\s{2,6}\S+\s+\S+/\S+\s+\(userId=\d+\)\s*$""")

    fun parse(
        output: String,
        nowNanos: Long = System.nanoTime(),
        nowWallMs: Long = System.currentTimeMillis(),
    ): List<TvNowPlaying> {
        if (output.isBlank()) return emptyList()
        val blocks = splitSessionBlocks(output)
        return blocks.mapNotNull { block -> parseBlock(block, nowNanos, nowWallMs) }
    }

    /** Wybiera najbardziej istotną aktywną sesję (najpierw PLAYING/BUFFERING, potem PAUSED; preferuje [preferredPackage]). */
    fun parseActive(
        output: String,
        preferredPackage: String = "",
        nowNanos: Long = System.nanoTime(),
        nowWallMs: Long = System.currentTimeMillis(),
    ): TvNowPlaying? {
        val candidates = parse(output, nowNanos, nowWallMs).filter { session ->
            session.active && (session.state == TvPlaybackState.PLAYING ||
                session.state == TvPlaybackState.BUFFERING ||
                session.state == TvPlaybackState.PAUSED)
        }
        if (candidates.isEmpty()) return null

        fun score(s: TvNowPlaying): Int {
            var pts = 0
            pts += when (s.state) {
                TvPlaybackState.PLAYING -> 100
                TvPlaybackState.BUFFERING -> 80
                TvPlaybackState.PAUSED -> 40
                else -> 0
            }
            if (preferredPackage.isNotBlank() && s.packageName == preferredPackage) pts += 35
            if (s.title.isNotBlank()) pts += 20
            if (s.hasTimeline) pts += 10
            return pts
        }
        return candidates.maxByOrNull(::score)
    }

    /** Tworzy zwięzły, czytelny podgląd diagnostyczny aktywnych sesji z `dumpsys media_session`. */
    fun diagnosticSummary(output: String): String {
        val sessions = parse(output)
        if (sessions.isEmpty()) return ""
        return sessions.take(6).joinToString("\n\n") { s ->
            buildString {
                append("package=").append(s.packageName)
                append("\nactive=").append(s.active)
                append("\nstate=").append(s.state.name)
                if (s.title.isNotBlank()) append("\ntitle=").append(s.title)
                if (s.subtitle.isNotBlank()) append("\nsubtitle=").append(s.subtitle)
                if (s.positionMs >= 0L) append("\nposition=").append(s.positionMs).append(" ms")
                if (s.durationMs > 0L) append("\nduration=").append(s.durationMs).append(" ms")
            }
        }
    }

    private fun splitSessionBlocks(output: String): List<List<String>> {
        val result = mutableListOf<MutableList<String>>()
        var current: MutableList<String>? = null
        for (rawLine in output.lineSequence()) {
            val trimmed = rawLine.trim()
            val startsNewHeader = SESSION_START_RE.matches(rawLine)
            val isPackageLine = PACKAGE_RE.containsMatchIn(trimmed)
            if (startsNewHeader) {
                current = mutableListOf(rawLine)
                result += current
            } else if (isPackageLine) {
                // Jeśli bieżący blok nie ma jeszcze `package=`, dopisujemy; inaczej zaczynamy nową sesję.
                if (current == null || current.any { PACKAGE_RE.containsMatchIn(it) }) {
                    current = mutableListOf(rawLine)
                    result += current
                } else {
                    current.add(rawLine)
                }
            } else if (current != null) {
                // Nowa główna sekcja dumpsys (bez wcięcia, bez znaku '=', np. "Audio player states:") zamyka listę sesji.
                val isTopSection = rawLine.isNotEmpty() && !rawLine[0].isWhitespace() && '=' !in trimmed && !trimmed.startsWith("Sessions Stack")
                if (isTopSection) {
                    current = null
                } else {
                    current.add(rawLine)
                }
            }
        }
        return result
    }

    private fun parseBlock(lines: List<String>, nowNanos: Long, nowWallMs: Long): TvNowPlaying? {
        var pkg = ""
        var active = false
        var state = TvPlaybackState.OTHER
        var positionMs = -1L
        var durationMs = -1L
        var speed = 1f
        var title = ""
        var subtitle = ""

        for (line in lines) {
            val trimmed = line.trim()
            if (pkg.isEmpty()) {
                PACKAGE_RE.find(trimmed)?.let { pkg = it.groupValues[1] }
            }
            ACTIVE_RE.find(trimmed)?.let { active = it.groupValues[1] == "true" }

            STATE_BLOCK_RE.find(trimmed)?.let { m ->
                val inside = m.groupValues[1]
                STATE_NUM_RE.find(inside)?.let { st -> state = decodeState(st) }
                POSITION_RE.find(inside)?.let { pos -> positionMs = pos.groupValues[1].toLongOrNull() ?: positionMs }
                SPEED_RE.find(inside)?.let { sp -> speed = sp.groupValues[1].toFloatOrNull() ?: speed }
            } ?: run {
                if (trimmed.startsWith("state=")) {
                    STATE_NUM_RE.find(trimmed)?.let { st -> state = decodeState(st) }
                    POSITION_RE.find(trimmed)?.let { pos -> positionMs = pos.groupValues[1].toLongOrNull() ?: positionMs }
                    SPEED_RE.find(trimmed)?.let { sp -> speed = sp.groupValues[1].toFloatOrNull() ?: speed }
                }
            }

            DURATION_RE.find(trimmed)?.let { d ->
                val parsed = d.groupValues[1].toLongOrNull() ?: -1L
                if (parsed > 0L) durationMs = parsed
            }

            DESCRIPTION_RE.find(trimmed)?.let { m ->
                val (parsedTitle, parsedSubtitle) = parseDescription(m.groupValues[1])
                if (parsedTitle.isNotEmpty()) title = parsedTitle
                if (parsedSubtitle.isNotEmpty()) subtitle = parsedSubtitle
            }
        }

        if (pkg.isEmpty()) return null
        return TvNowPlaying(
            packageName = pkg,
            title = title,
            subtitle = subtitle,
            state = state,
            active = active,
            positionMs = positionMs,
            durationMs = durationMs,
            speed = speed,
            capturedAtNanos = nowNanos,
            capturedAtWallMs = nowWallMs,
        )
    }

    /**
     * `MediaDescription.toString()` w Androidzie zwraca `"title, subtitle, description"`, gdzie brakujące pola to `null`.
     * Rozdzielamy je ostrożnie, usuwając puste wpisy i dosłowne `"null"`.
     */
    internal fun parseDescription(raw: String): Pair<String, String> {
        val parts = raw.split(", ")
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.equals("null", ignoreCase = true) }
        if (parts.isEmpty()) return "" to ""
        val first = parts.first()
        val rest = parts.drop(1).distinct().joinToString(" · ")
        return first to rest
    }

    private fun decodeState(match: MatchResult): TvPlaybackState {
        val name = match.groupValues[1].ifEmpty { match.groupValues[4] }.uppercase()
        val code = match.groupValues[2].ifEmpty { match.groupValues[3] }.toIntOrNull()
        return when {
            code == 3 || name == "PLAYING" -> TvPlaybackState.PLAYING
            code == 2 || name == "PAUSED" -> TvPlaybackState.PAUSED
            code == 6 || code == 8 || name == "BUFFERING" || name == "CONNECTING" -> TvPlaybackState.BUFFERING
            code == 0 || code == 1 || name == "NONE" || name == "STOPPED" -> TvPlaybackState.STOPPED
            else -> TvPlaybackState.OTHER
        }
    }
}
