package io.github.jack4b.leelboxpilot.tools

enum class LogLevel(val letter: Char) {
    VERBOSE('V'), DEBUG('D'), INFO('I'), WARNING('W'), ERROR('E'), FATAL('F');

    companion object {
        fun of(letter: Char) = entries.firstOrNull { it.letter == letter }
    }
}

data class LogEntry(val time: String, val pid: Int, val tid: Int, val level: LogLevel, val tag: String, val message: String)

/** Filtr działa po stronie telefonu, więc zmiana nie wymaga ponownego uruchamiania logcata. */
data class LogFilter(
    val minLevel: LogLevel = LogLevel.VERBOSE,
    val tag: String = "",
    val query: String = "",
    val isRegex: Boolean = false,
    val pids: Set<Int>? = null,
) {
    private val regex: Regex? = if (isRegex && query.isNotEmpty()) runCatching { Regex(query, RegexOption.IGNORE_CASE) }.getOrNull() else null

    /** false, gdy użytkownik wpisał niepoprawne wyrażenie; filtr tekstowy jest wtedy pomijany. */
    val isValid get() = !isRegex || query.isEmpty() || regex != null

    fun matches(entry: LogEntry): Boolean =
        entry.level >= minLevel &&
            (pids == null || entry.pid in pids) &&
            (tag.isEmpty() || entry.tag.contains(tag, ignoreCase = true)) &&
            when {
                query.isEmpty() || !isValid -> true
                regex != null -> regex.containsMatchIn(entry.message) || regex.containsMatchIn(entry.tag)
                else -> entry.message.contains(query, ignoreCase = true) || entry.tag.contains(query, ignoreCase = true)
            }
}

object Logcat {
    const val STREAM = "logcat -v threadtime -T 200"
    const val DUMP = "logcat -d -v threadtime"
    const val CLEAR = "logcat -c"

    private val LINE = Regex("^(\\d\\d-\\d\\d \\d\\d:\\d\\d:\\d\\d\\.\\d+)\\s+(\\d+)\\s+(\\d+) ([VDIWEFA]) (.*?)\\s*: ?(.*)$")

    /** null dla nagłówków typu `--------- beginning of main`. */
    fun parse(line: String): LogEntry? {
        val (time, pid, tid, level, tag, message) = LINE.matchEntire(line)?.destructured ?: return null
        return LogEntry(time, pid.toInt(), tid.toInt(), LogLevel.of(level[0]) ?: LogLevel.FATAL, tag, message)
    }

    fun format(e: LogEntry) = "${e.time} ${e.pid} ${e.tid} ${e.level.letter} ${e.tag}: ${e.message}"

    fun pidsOf(p: String) = "pidof ${Shell.pkg(p)}; ps -A -o PID,NAME | grep -F ' ${Shell.pkg(p)}:' | awk '{print \$1}'"

    /** Pierwszy wyjątek z logu: nagłówek i miejsce w kodzie aplikacji. */
    fun crashSummary(entries: List<LogEntry>): String? {
        val start = entries.indexOfFirst { it.tag == "AndroidRuntime" && it.message.startsWith("FATAL EXCEPTION") }
        if (start < 0) return null
        return entries.drop(start).filter { it.tag == "AndroidRuntime" }.map { it.message }
            .firstOrNull { ("Exception" in it || "Error" in it) && !it.startsWith("FATAL EXCEPTION") }
    }
}
