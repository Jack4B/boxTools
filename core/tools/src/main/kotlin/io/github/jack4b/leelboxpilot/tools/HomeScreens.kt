package io.github.jack4b.leelboxpilot.tools

import io.github.jack4b.leelboxpilot.adb.AdbConnection
import io.github.jack4b.leelboxpilot.adb.shell
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import java.io.IOException

/** Ekran główny zainstalowany na TV. [rank] nadaje mu system: im wyższy, tym ważniejszy. */
data class HomeScreen(val component: String, val rank: Int = 0, val isEnabled: Boolean = true) {
    val packageName get() = component.substringBefore('/')
}

/**
 * Wybór ekranu głównego. Android pyta o wybór użytkownika tylko wtedy, gdy najważniejsze ekrany mają równy priorytet.
 * Google TV daje swojemu wyższy, więc każdy inny zadziała dopiero po wyłączeniu tamtego.
 */
data class HomeScreens(val all: List<HomeScreen>, val current: String) {
    val currentPackage get() = current.substringBefore('/')

    /** Bez kreatora konfiguracji: zgłasza się jako ekran główny na wypadek awarii, ale wybrany zostawiłby TV w kreatorze. */
    val choices get() = all.filter { it.packageName !in SETUP || it.packageName == currentPackage }

    /** Co trzeba wyłączyć, żeby zadziałał [target]. */
    fun blockers(target: HomeScreen) = all.filter { it.isEnabled && it.packageName != target.packageName && it.rank > target.rank }

    sealed interface Result {
        data object Done : Result
        /** Nic nie zostało zmienione. Potrzebna jest zgoda na wyłączenie [blockers]. */
        data class Blocked(val blockers: List<HomeScreen>) : Result
        data object Refused : Result
    }

    companion object {
        private val SETUP = setOf("com.google.android.tungsten.setupwraith", "com.android.tv.provision", "com.android.provision")
        private const val QUERY = "-a android.intent.action.MAIN -c android.intent.category.HOME"
        const val LIST = "cmd package query-activities --brief --user 0 $QUERY"

        /** 512 to MATCH_DISABLED_COMPONENTS: bez tego wyłączony ekran zniknąłby z listy i nie byłoby jak do niego wrócić. */
        const val LIST_WITH_DISABLED = "cmd package query-activities --brief --query-flags 512 --user 0 $QUERY"
        const val DISABLED_PACKAGES = "pm list packages -d --user 0"

        /** Wypisuje te z [packages], które ktoś wyłączył poleceniem `pm disable-user` (stan 3), a nie system. */
        fun disabledByUser(packages: List<String>) =
            packages.joinToString(" ", "for p in ", "; do dumpsys package \$p | grep -q 'User 0:.* enabled=3 ' && echo \$p; done; true") { Shell.pkg(it) }

        suspend fun read(c: AdbConnection): HomeScreens {
            val (list, current, disabled, withDisabled) = c.batch(LIST, SystemCommands.CURRENT_HOME, DISABLED_PACKAGES, LIST_WITH_DISABLED)
            val off = disabled.lines().map { it.trim().removePrefix("package:") }.filter(Shell::isPackageName).toSet()
            val hidden = when {
                off.isEmpty() -> emptyList()
                "priority=" in withDisabled -> parse(withDisabled).filter { it.packageName in off }
                // Starsze systemy nie znają tej flagi.
                else -> parseDump(
                    c.shell(off.joinToString(" ", "for p in ", "; do dumpsys package \$p | grep -E ' filter |category.HOME|mPriority='; done") { Shell.pkg(it) }, 90_000).stdout,
                ).filter { it.packageName in off }
            }
            // Składniki uśpione przez sam system, np. blokada urządzenia na raty w Androidzie 16, też zgłaszają się jako ekran główny.
            val byUser = if (hidden.isEmpty()) emptySet() else c.shell(disabledByUser(hidden.map { it.packageName }.distinct())).stdout.lines().map(String::trim).toSet()
            return HomeScreens(
                (parse(list).distinctBy { it.packageName } + hidden.filter { it.packageName in byUser }.distinctBy { it.packageName }.map { it.copy(isEnabled = false) }).sortedByDescending { it.rank },
                SystemCommands.parseComponents(current).firstOrNull().orEmpty(),
            )
        }

        /** Każdy ekran to dwie linie: `priority=… isDefault=…`, a pod nią komponent. */
        fun parse(text: String): List<HomeScreen> {
            var rank = 0
            return text.lines().mapNotNull { line ->
                Regex("priority=(-?\\d+) .*isDefault=(\\w+)").find(line)?.let { rank = rank(it.groupValues[1].toInt(), it.groupValues[2] == "true") }
                SystemCommands.parseComponents(line).firstOrNull()?.let { HomeScreen(it, rank) }
            }
        }

        fun parseDump(text: String): List<HomeScreen> = buildList {
            var component: String? = null
            var isHome = false
            var priority = 0
            fun flush() { component?.takeIf { isHome }?.let { add(HomeScreen(it, rank(priority, true))) } }
            for (line in text.lines()) {
                val start = Regex("^\\s*[0-9a-f]+ (\\S+/\\S+) filter ").find(line)
                if (start != null) {
                    flush()
                    component = SystemCommands.parseComponents(start.groupValues[1]).firstOrNull(); isHome = false; priority = 0
                }
                if ("\"android.intent.category.HOME\"" in line) isHome = true
                Regex("mPriority=(-?\\d+)").find(line)?.let { priority = it.groupValues[1].toInt() }
            }
            flush()
        }

        /** Przy równym priorytecie wygrywa ekran oznaczony jako domyślny (`category.DEFAULT`). */
        private fun rank(priority: Int, isDefault: Boolean) = priority * 2 + if (isDefault) 1 else 0

        /** Zwykła aplikacja nie dostanie priorytetu powyżej zera, więc taki ekran należy do systemu. */
        private val HomeScreen.isSystem get() = rank > 1

        /**
         * Ustawia ekran z pakietu [packageName] i sprawdza, czy naprawdę działa. Jeśli nie, przywraca poprzedni stan,
         * żeby TV nigdy nie zostało bez ekranu głównego.
         */
        suspend fun choose(c: AdbConnection, packageName: String, disableBlockers: Boolean): Result {
            val before = read(c)
            val target = before.all.first { it.packageName == packageName }
            val blockers = before.blockers(target)
            if (blockers.isNotEmpty() && !disableBlockers) return Result.Blocked(blockers)

            // Powrót do ekranu systemu włącza też jego mniej ważne części, które wyłączyliśmy razem z nim.
            val enabled = before.all.filter { !it.isEnabled && (it == target || it.isSystem && it.rank <= target.rank) }
            // Ekran w użyciu na końcu: inaczej na chwilę wyskoczyłby następny w kolejce.
            val disabled = blockers.sortedBy { it.rank }
            var done = false
            try {
                // Najpierw włączamy, dopiero potem wyłączamy.
                enabled.sortedByDescending { it == target }.forEach { c.run(AppCommands.enable(it.packageName)) }
                select(c, packageName)
                disabled.forEach { c.run(AppCommands.disable(it.packageName)) }
                if (disabled.isNotEmpty()) select(c, packageName)
                done = read(c).currentPackage == packageName
            } finally {
                if (!done) withContext(NonCancellable) {
                    disabled.forEach { c.shell(AppCommands.enable(it.packageName)) }
                    if (before.current.isNotEmpty()) select(c, before.currentPackage)
                    enabled.forEach { c.shell(AppCommands.disable(it.packageName)) }
                }
            }
            return if (done) Result.Done else Result.Refused
        }

        private suspend fun select(c: AdbConnection, packageName: String) {
            val component = parse(c.shell(LIST).stdout).firstOrNull { it.packageName == packageName }?.component ?: return
            c.shell(SystemCommands.setHome(component))
        }

        private suspend fun AdbConnection.run(command: String) {
            val result = shell(command)
            if (!result.isSuccess) throw IOException(result.message)
        }
    }
}
