package io.github.jack4b.leelboxpilot.tools

/**
 * Zamienia używanie TV na kroki makra: klawisze z telefonu i aplikacje, które się w tym czasie otworzyły.
 *
 * Droga przez ekran główny do aplikacji znika, a zostaje samo uruchomienie. Dzięki temu makro działa też wtedy,
 * gdy ekran główny ułoży kafelki inaczej. Czasy są w milisekundach, z dowolnego, ale jednego zegara.
 */
class MacroRecorder(private val homePackage: String) {
    private class Entry(val step: MacroStep, val at: Long)

    private val entries = mutableListOf<Entry>()
    private var current: String? = null
    private var checkedAt = 0L
    private var homeSince = 0L

    val stepCount get() = synchronized(entries) { entries.size }

    /** Ostatni klawisz mógł właśnie otwierać aplikację, której jeszcze nie widać. */
    fun isOpening(now: Long) = synchronized(entries) { current == homePackage && entries.lastOrNull()?.let { it.step.opens && now - it.at < OPENING_MS } == true }

    fun key(code: Int, hold: Boolean, at: Long) {
        synchronized(entries) { entries += Entry(MacroStep.Key(code, hold), at) }
    }

    /** Aplikacja widoczna na TV. [askedAt] to chwila tuż przed zapytaniem, bo odpowiedź potrafi iść ponad sekundę. */
    fun app(packageName: String, askedAt: Long): Unit = synchronized(entries) {
        val before = current
        val previous = checkedAt
        current = packageName
        checkedAt = askedAt
        if (packageName == before) return
        if (packageName == homePackage) {
            homeSince = askedAt
            return
        }
        if (before == null) return
        val keys = entries.withIndex().filter { it.value.step is MacroStep.Key }
        if (before == homePackage) {
            val start = homeStart()
            // Klawisze naciśnięte już w nowej aplikacji zostają. Otworzył ją pierwszy OK po poprzednim sprawdzeniu albo ostatni przed nim.
            val opening = keys.filter { it.index >= start && it.value.step.opens }
            val trigger = opening.firstOrNull { it.value.at >= previous } ?: opening.lastOrNull()
            val launch = Entry(MacroStep.Launch(packageName), trigger?.value?.at ?: askedAt)
            entries.subList(start, trigger?.index?.plus(1) ?: entries.size).clear()
            entries.add(start, launch)
        } else if (keys.none { it.value.at >= previous - OPENING_MS }) {
            // Otwarta skrótem z telefonu albo pilotem od boxa, więc nie wynika z nagranych klawiszy.
            entries += Entry(MacroStep.Launch(packageName), askedAt)
        }
    }

    /** Miejsce, od którego klawisze dotyczyły już ekranu głównego. */
    private fun homeStart(): Int {
        val base = entries.indexOfLast { it.step is MacroStep.Launch } + 1
        val home = (base until entries.size).firstOrNull { (entries[it].step as? MacroStep.Key)?.code == Keys.HOME }
        if (home != null) return home
        // Wyjście przyciskiem Wstecz należy jeszcze do poprzedniej aplikacji.
        val back = (base until entries.size).lastOrNull { (entries[it].step as? MacroStep.Key)?.code == Keys.BACK && entries[it].at <= homeSince }
        return back?.plus(1) ?: base
    }

    /** Kroki z przerwami takimi jak przy nagrywaniu. Pusta lista, gdy poza ekranem głównym nic się nie działo. */
    fun steps(): List<MacroStep> = synchronized(entries) {
        if (entries.all { (it.step as? MacroStep.Key)?.code == Keys.HOME }) return emptyList()
        buildList {
            entries.forEachIndexed { index, entry ->
                entries.getOrNull(index - 1)?.let { last ->
                    // Aplikacja uruchomiona z makra bywa zimna i wstaje wolniej niż przy nagrywaniu.
                    val pause = (entry.at - last.at).coerceIn(if (last.step is MacroStep.Launch) LAUNCH_MS else 0, MAX_PAUSE_MS)
                    if (pause >= MIN_PAUSE_MS) add(MacroStep.Wait((pause + 250) / 500 * 500))
                }
                add(entry.step)
            }
        }
    }

    companion object {
        /** Widoczna aplikacja. Android 9–16 nazywa to pole różnie, ale zawsze kończy je tym słowem. */
        const val FOREGROUND = "dumpsys activity activities | grep -E 'ResumedActivity[:=]' | head -n 1"
        private val ACTIVITY = Regex(" u\\d+ ([A-Za-z][\\w.]*)/")

        fun parseForeground(output: String): String? = ACTIVITY.find(output)?.groupValues?.get(1)

        private val MacroStep.opens get() = this is MacroStep.Key && (code == Keys.OK || code == Keys.ENTER)
        private const val OPENING_MS = 5_000L
        private const val MIN_PAUSE_MS = 1_000L
        private const val LAUNCH_MS = 3_000L
        private const val MAX_PAUSE_MS = 10_000L
    }
}
