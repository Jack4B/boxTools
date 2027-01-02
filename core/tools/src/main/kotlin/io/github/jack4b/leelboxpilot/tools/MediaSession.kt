package io.github.jack4b.leelboxpilot.tools

import kotlin.math.roundToLong

/** Stan aktywnej sesji multimedialnej na Android TV. */
enum class TvPlaybackState {
    PLAYING,
    PAUSED,
    BUFFERING,
    STOPPED,

    /** Odtwarzacz jest na ekranie, ale nie mówi, co robi. */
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
 * Odczyt odtwarzaczy z pomocnika na TV ([parseHelper]) albo, gdy go nie ma, z `dumpsys media_session` (Android 9–16).
 * Dumpsys nigdy nie podaje czasu trwania, a pozycję podaje z chwili `updated=`, liczonej zegarem TV.
 * Dlatego [COMMAND] zaczyna od `/proc/uptime`.
 */
object MediaSessions {
    const val COMMAND = "cat /proc/uptime; dumpsys media_session"

    private val PACKAGE_RE = Regex("""\bpackage=([A-Za-z0-9._]+)""")
    private val ACTIVE_RE = Regex("""\bactive=(true|false)""")
    private val STATE_BLOCK_RE = Regex("""state=PlaybackState\s*\{([^}]+)\}""")
    private val STATE_NUM_RE = Regex("""\bstate=(?:([A-Z_]+)\((\d+)\)|(\d+)|([A-Z_]+))""")
    private val POSITION_RE = Regex("""\bposition=(-?\d+)""")
    private val SPEED_RE = Regex("""\bspeed=(-?\d+(?:\.\d+)?)""")
    private val UPDATED_RE = Regex("""\bupdated=(\d+)""")
    private val UPTIME_RE = Regex("""^(\d+)\.(\d\d) \d+\.\d\d\s*$""")
    private val DESCRIPTION_RE = Regex("""description=(.+)$""")
    private val SESSION_START_RE = Regex("""^\s{2,6}\S+\s+\S+/\S+\s+\(userId=\d+\)\s*$""")

    fun parse(
        output: String,
        nowNanos: Long = System.nanoTime(),
        nowWallMs: Long = System.currentTimeMillis(),
    ): List<TvNowPlaying> {
        if (output.isBlank()) return emptyList()
        val uptimeMs = UPTIME_RE.find(output.lineSequence().first())?.let { (it.groupValues[1] + it.groupValues[2]).toLong() * 10 } ?: -1L
        return splitSessionBlocks(output).mapNotNull { block -> parseBlock(block, uptimeMs, nowNanos, nowWallMs) }
    }

    /** Odpowiedź pomocnika: pakiet, stan, pozycja, prędkość, czas trwania, tytuł i podtytuł w jednym wierszu. */
    fun parseHelper(
        output: String,
        nowNanos: Long = System.nanoTime(),
        nowWallMs: Long = System.currentTimeMillis(),
    ): List<TvNowPlaying> = output.lineSequence().mapNotNull { line ->
        val parts = line.split('\t')
        if (parts.size < 7 || !Shell.isPackageName(parts[0])) return@mapNotNull null
        TvNowPlaying(
            packageName = parts[0],
            title = parts[5],
            subtitle = parts[6].takeIf { it != parts[5] }.orEmpty(),
            state = decodeState(parts[1].toIntOrNull(), ""),
            positionMs = parts[2].toLongOrNull() ?: -1L,
            durationMs = parts[4].toLongOrNull() ?: -1L,
            speed = parts[3].toFloatOrNull() ?: 1f,
            capturedAtNanos = nowNanos,
            capturedAtWallMs = nowWallMs,
        )
    }.toList()

    /** Wybiera najbardziej istotną aktywną sesję (najpierw PLAYING/BUFFERING, potem PAUSED; preferuje [preferredPackage]). */
    fun parseActive(
        output: String,
        preferredPackage: String = "",
        nowNanos: Long = System.nanoTime(),
        nowWallMs: Long = System.currentTimeMillis(),
    ): TvNowPlaying? = pick(parse(output, nowNanos, nowWallMs), preferredPackage)

    fun pick(sessions: List<TvNowPlaying>, preferredPackage: String = ""): TvNowPlaying? {
        val candidates = sessions.filter { session ->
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

    /** Zwięzły podgląd odczytanych sesji do diagnostyki. */
    fun diagnosticSummary(sessions: List<TvNowPlaying>): String {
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

    private fun parseBlock(lines: List<String>, uptimeMs: Long, nowNanos: Long, nowWallMs: Long): TvNowPlaying? {
        var pkg = ""
        var active = false
        var state = TvPlaybackState.OTHER
        var positionMs = -1L
        var updatedMs = -1L
        var speed = 1f
        var title = ""
        var subtitle = ""

        for (line in lines) {
            val trimmed = line.trim()
            if (pkg.isEmpty()) {
                PACKAGE_RE.find(trimmed)?.let { pkg = it.groupValues[1] }
            }
            ACTIVE_RE.find(trimmed)?.let { active = it.groupValues[1] == "true" }

            val playback = STATE_BLOCK_RE.find(trimmed)?.groupValues?.get(1) ?: trimmed.takeIf { it.startsWith("state=") }
            if (playback != null) {
                STATE_NUM_RE.find(playback)?.let { st -> state = decodeState(st) }
                POSITION_RE.find(playback)?.let { pos -> positionMs = pos.groupValues[1].toLongOrNull() ?: positionMs }
                SPEED_RE.find(playback)?.let { sp -> speed = sp.groupValues[1].toFloatOrNull() ?: speed }
                UPDATED_RE.find(playback)?.let { updatedMs = it.groupValues[1].toLongOrNull() ?: updatedMs }
            }

            DESCRIPTION_RE.find(trimmed)?.let { m ->
                val (parsedTitle, parsedSubtitle) = parseDescription(m.groupValues[1])
                if (parsedTitle.isNotEmpty()) title = parsedTitle
                if (parsedSubtitle.isNotEmpty()) subtitle = parsedSubtitle
            }
        }

        if (pkg.isEmpty()) return null
        if (state == TvPlaybackState.PLAYING && positionMs >= 0 && updatedMs in 1..uptimeMs) {
            positionMs += ((uptimeMs - updatedMs) * speed.toDouble()).roundToLong()
        }
        return TvNowPlaying(
            packageName = pkg,
            title = title,
            subtitle = subtitle,
            state = state,
            active = active,
            positionMs = positionMs,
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

    private fun decodeState(match: MatchResult) = decodeState(
        match.groupValues[2].ifEmpty { match.groupValues[3] }.toIntOrNull(),
        match.groupValues[1].ifEmpty { match.groupValues[4] }.uppercase(),
    )

    private fun decodeState(code: Int?, name: String) = when {
        code == 3 || name == "PLAYING" -> TvPlaybackState.PLAYING
        code == 2 || name == "PAUSED" -> TvPlaybackState.PAUSED
        code == 6 || code == 8 || name == "BUFFERING" || name == "CONNECTING" -> TvPlaybackState.BUFFERING
        code == 0 || code == 1 || name == "NONE" || name == "STOPPED" -> TvPlaybackState.STOPPED
        else -> TvPlaybackState.OTHER
    }
}
