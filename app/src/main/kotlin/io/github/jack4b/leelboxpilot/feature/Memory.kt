package io.github.jack4b.leelboxpilot.feature

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.jack4b.leelboxpilot.AppGraph
import io.github.jack4b.leelboxpilot.R
import io.github.jack4b.leelboxpilot.data.TvLink
import io.github.jack4b.leelboxpilot.design.*
import io.github.jack4b.leelboxpilot.tools.AppCatalog
import io.github.jack4b.leelboxpilot.tools.AppCommands
import io.github.jack4b.leelboxpilot.tools.BootloopGuard
import io.github.jack4b.leelboxpilot.tools.LoadRank
import io.github.jack4b.leelboxpilot.tools.MemoryInfo
import io.github.jack4b.leelboxpilot.tools.ProcessRow
import io.github.jack4b.leelboxpilot.tools.Processes
import io.github.jack4b.leelboxpilot.tools.batch
import io.github.jack4b.leelboxpilot.ui.*
import kotlinx.coroutines.flow.MutableStateFlow
import io.github.jack4b.leelboxpilot.design.R as Icons

data class MemoryState(
    val ranks: List<LoadRank> = emptyList(),
    val memory: MemoryInfo? = null,
    val wakeups: Map<String, Int> = emptyMap(),
    val jobs: Map<String, Int> = emptyMap(),
    val standby: Map<String, Int> = emptyMap(),
    val guard: BootloopGuard = BootloopGuard(),
)

class MemoryViewModel(graph: AppGraph) : PilotViewModel(graph) {
    val state = MutableStateFlow<MemoryState?>(null)
    val isLoading = MutableStateFlow(false)
    val background = MutableStateFlow<Map<String, Boolean>>(emptyMap())
    private var previous: List<ProcessRow> = emptyList()

    init {
        onLink { link -> if (link != null) load(link) }
    }

    private suspend fun load(link: TvLink) {
        isLoading.value = true
        try {
            val (list, exits, memory, jobs, standby) = link.connection.batch(Processes.LIST, Processes.EXIT_INFO, "cat /proc/meminfo", Processes.JOBS, Processes.STANDBY, timeoutMs = 60_000)
            val processes = Processes.parseList(list)
            val parsedExits = Processes.parseExits(exits)
            val restarts = Processes.restarts(previous, processes)
            val quick = MemoryState(
                Processes.rank(processes, emptyList(), parsedExits, restarts), MemoryInfo.parse(memory), emptyMap(), Processes.parseJobs(jobs), Processes.parseStandby(standby), BootloopGuard.detect(link.connection),
            )
            state.value = quick
            // Dokładny pomiar trwa kilka sekund, więc ranking pokazujemy od razu, a potem go poprawiamy.
            val (pss, alarms) = link.connection.batch(Processes.MEMINFO, Processes.ALARMS, timeoutMs = 90_000)
            state.value = quick.copy(ranks = Processes.rank(processes, Processes.parsePss(pss), parsedExits, restarts), wakeups = Processes.parseAlarms(alarms))
            previous = processes
        } finally {
            isLoading.value = false
        }
    }

    fun refresh() = act { load(graph.requireLink()) }

    fun loadBackground(packageName: String) = act {
        val ops = AppCatalog.parseAppOps(graph.shell(AppCommands.appOps(packageName)).stdout)
        background.value += packageName to (ops["RUN_ANY_IN_BACKGROUND"] in setOf("ignore", "deny"))
    }

    fun run(command: String) = act {
        graph.run(command)
        graph.message(R.string.changed)
        load(graph.requireLink())
    }

    fun restrictBackground(packageName: String, restricted: Boolean) = act {
        graph.run(AppCommands.restrictBackground(packageName, restricted))
        loadBackground(packageName).join()
    }
}

/** Najważniejsza obserwacja o aplikacji jednym zdaniem; null, gdy nic się nie wyróżnia. */
@Composable
private fun LoadRank.verdict(totalKb: Long): String? = when {
    lowMemoryKills > 0 -> plural(R.plurals.verdict_lmk, lowMemoryKills)
    problems > 0 -> plural(R.plurals.verdict_problems, problems)
    restarts > 0 -> t(R.string.verdict_restarts)
    totalKb > 0 && memoryKb * 100 / totalKb >= 10 -> t(R.string.verdict_memory, (memoryKb * 100 / totalKb).toInt())
    cpuPercent >= 25 -> t(R.string.verdict_cpu, cpuPercent.toInt())
    else -> null
}

@Composable
fun MemoryScreen(navigator: Navigator) {
    val graph = LocalGraph.current
    val model = pilotViewModel { MemoryViewModel(it) }
    val state by model.state.collectAsStateWithLifecycle()
    val loading by model.isLoading.collectAsStateWithLifecycle()
    val names by graph.labels.names.collectAsStateWithLifecycle()
    val link = rememberLink()
    var opened by remember { mutableStateOf<LoadRank?>(null) }
    Column(Modifier.fillMaxSize()) {
        ScreenHeader(t(R.string.tool_memory), onBack = navigator::back, backLabel = t(R.string.key_back)) {
            IconAction(Icons.drawable.ic_refresh, t(R.string.refresh), { model.refresh() }, enabled = link != null && !loading)
        }
        ScreenList(spacing = 3.dp) {
            if (link == null) item { OfflineBanner({ navigator.open(Route.Connect) }) }
            val s = state
            if (s == null) {
                item { SkeletonRows(8) }
                return@ScreenList
            }
            s.memory?.let { memory ->
                item {
                    PilotCard(Modifier.padding(bottom = 9.dp)) {
                        Text(t(R.string.memory_free, bytes(memory.available), bytes(memory.total)), style = MaterialTheme.typography.titleLarge)
                        Meter(memory.used.toFloat() / memory.total.coerceAtLeast(1), PilotColors.primary, Modifier.fillMaxWidth().padding(vertical = 12.dp))
                        Text(t(R.string.memory_explained), style = MaterialTheme.typography.bodyMedium, color = PilotColors.onSurfaceVariant)
                    }
                }
            }
            if (loading) item { Text(t(R.string.measuring_exact), Modifier.padding(8.dp), style = MaterialTheme.typography.bodySmall, color = PilotColors.onSurfaceVariant) }
            itemsIndexed(s.ranks, { _, rank -> rank.packageName }) { index, rank ->
                val verdict = rank.verdict((s.memory?.total ?: 0) / 1024)
                ListRow(
                    graph.labels.name(rank.packageName, names), Modifier.animateItem(), subtitle = verdict ?: rank.packageName, shape = groupShape(index, s.ranks.size), onClick = { opened = rank; model.loadBackground(rank.packageName) },
                    leading = { IconTile(if (rank.problems > 0) Icons.drawable.ic_warning else Icons.drawable.ic_android, tint = if (rank.problems > 0) PilotColors.accent else PilotColors.primary) },
                    trailing = { Text(if (rank.memoryKb == 0L) "–" else bytes(rank.memoryKb * 1024), style = MaterialTheme.typography.labelLarge) },
                )
            }
        }
    }
    val s = state
    opened?.let { rank -> if (s != null) LoadSheet(rank, s, model, navigator) { opened = null } }
}

@Composable
private fun LoadSheet(rank: LoadRank, s: MemoryState, model: MemoryViewModel, navigator: Navigator, onDismiss: () -> Unit) {
    val graph = LocalGraph.current
    val background by model.background.collectAsStateWithLifecycle()
    val p = rank.packageName
    val protected = s.guard.isProtected(p)
    PilotSheet(onDismiss, graph.labels.name(p)) {
        Text(p, style = Mono, color = PilotColors.onSurfaceVariant)
        if (rank.lowMemoryKills > 0) Banner(t(R.string.lmk_title), text = t(R.string.lmk_text), tone = Tone.WARNING, icon = Icons.drawable.ic_memory)
        PilotCard {
            TableRow(t(R.string.memory), if (rank.memoryKb == 0L) t(R.string.not_running) else bytes(rank.memoryKb * 1024), "")
            TableRow(t(R.string.processor), "${rank.cpuPercent.toInt()}%", "")
            TableRow(t(R.string.wakeups), (s.wakeups[p] ?: 0).toString(), "")
            TableRow(t(R.string.background_jobs), (s.jobs[p] ?: 0).toString(), "")
            TableRow(t(R.string.standby), t(standbyText(s.standby[p])), "")
        }
        if (protected) Banner(t(R.string.app_protected), icon = Icons.drawable.ic_lock) else {
            Text(t(R.string.load_advice), style = MaterialTheme.typography.bodyMedium)
            SwitchRow(t(R.string.restrict_background), background[p] == true, { model.restrictBackground(p, it) }, subtitle = t(R.string.restrict_background_text), enabled = p in background, shape = groupShape(0, 2))
            SwitchRow(t(R.string.restrict_standby), (s.standby[p] ?: 0) >= 45, { model.run(AppCommands.setStandby(p, it)) }, subtitle = t(R.string.restrict_standby_text), enabled = (s.standby[p] ?: 0) != 5, shape = groupShape(1, 2))
            PillButton(t(R.string.stop_now), { model.run(AppCommands.stop(p)); onDismiss() }, Modifier.fillMaxWidth(), Icons.drawable.ic_stop, primary = true)
        }
        if (rank.problems > 0) PillButton(t(R.string.open_logcat), { onDismiss(); navigator.open(Route.Qa(p)) }, Modifier.fillMaxWidth(), Icons.drawable.ic_bug_report)
    }
}

private fun standbyText(bucket: Int?) = when (bucket) {
    null -> R.string.not_available
    in 0..5 -> R.string.standby_exempt
    in 6..10 -> R.string.standby_active
    in 11..20 -> R.string.standby_working
    in 21..30 -> R.string.standby_frequent
    in 31..40 -> R.string.standby_rare
    else -> R.string.standby_restricted
}
