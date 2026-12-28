package io.github.jack4b.leelboxpilot

import io.github.jack4b.leelboxpilot.data.DebloatSession
import io.github.jack4b.leelboxpilot.data.SnapshotRecord
import io.github.jack4b.leelboxpilot.data.TvLink
import io.github.jack4b.leelboxpilot.tools.AppCatalog
import io.github.jack4b.leelboxpilot.tools.DebloatPlan
import io.github.jack4b.leelboxpilot.tools.PlannedCommand
import io.github.jack4b.leelboxpilot.tools.Snapshot
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.IOException

data class CommandOutcome(val command: PlannedCommand, val error: String?)

/** Migawki stanu przystawki i jedyna droga, którą debloater zmienia pakiety. */
class Snapshots(private val graph: AppGraph) {
    private val dao get() = graph.database.snapshots()

    suspend fun base(link: TvLink): SnapshotRecord? = dao.base(link.specs.identity)

    /** Tworzy migawkę; pierwsza dla danej przystawki zostaje bazową. */
    suspend fun take(link: TvLink = graph.requireLink()): SnapshotRecord {
        val now = System.currentTimeMillis()
        val snapshot = Snapshot.take(link.connection, link.specs, now)
        // Pusta lista oznacza błąd odczytu, a kopia bez pakietów dawałaby fałszywe poczucie bezpieczeństwa.
        if (snapshot.packages.size < 10) throw IOException(graph.app.getString(R.string.error_snapshot_empty))
        val record = SnapshotRecord(
            device = link.specs.identity, time = now, isBase = dao.base(link.specs.identity) == null,
            packageCount = snapshot.packages.size, json = snapshot.encode(),
        )
        val id = dao.add(record)
        graph.event(EventKind.SNAPSHOT, snapshot.packages.size.toString())
        return record.copy(id = id)
    }

    suspend fun load(id: Long): Snapshot = Snapshot.decode((dao.get(id) ?: throw IOException(graph.app.getString(R.string.error_snapshot_missing))).json)

    /** Wykonuje plan. Bez migawki bazowej nic się nie zmieni, niezależnie od tego, co pokazuje ekran. */
    suspend fun apply(plan: DebloatPlan, onProgress: (Int) -> Unit = {}): List<CommandOutcome> {
        val link = graph.requireLink()
        if (base(link) == null) throw IOException(graph.app.getString(R.string.error_snapshot_missing))
        val outcomes = mutableListOf<CommandOutcome>()
        try {
            execute(plan.commands, outcomes, onProgress)
        } finally {
            // Także po przerwaniu: historia ma pokazać to, co naprawdę się zmieniło.
            val changed = outcomes.filter { it.error == null }.map { it.command.packageName }
            if (outcomes.isNotEmpty()) kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
                dao.addSession(DebloatSession(device = link.specs.identity, time = System.currentTimeMillis(), packages = changed.joinToString("\n"), failures = outcomes.count { it.error != null }))
                graph.event(EventKind.DEBLOAT, changed.size.toString())
            }
        }
        return outcomes
    }

    /** Polecenia potrzebne, by wrócić do migawki; do pokazania przed wykonaniem. */
    suspend fun restorePlan(snapshot: Snapshot): List<PlannedCommand> = snapshot.restorePlan(AppCatalog.list(graph.requireLink().connection))

    suspend fun restore(commands: List<PlannedCommand>, onProgress: (Int) -> Unit = {}): List<CommandOutcome> {
        val link = graph.requireLink()
        val outcomes = mutableListOf<CommandOutcome>()
        execute(commands, outcomes, onProgress)
        if (outcomes.none { it.error != null }) dao.markReverted(link.specs.identity)
        graph.event(EventKind.ROLLBACK, outcomes.count { it.error == null }.toString())
        return outcomes
    }

    private suspend fun execute(commands: List<PlannedCommand>, outcomes: MutableList<CommandOutcome>, onProgress: (Int) -> Unit) {
        commands.forEachIndexed { index, command ->
            currentCoroutineContext().ensureActive()
            onProgress(index)
            val error = try {
                graph.run(command.command, 120_000)
                null
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                e.message.orEmpty()
            }
            outcomes += CommandOutcome(command, error)
            if (graph.link.link == null) throw IOException(graph.app.getString(R.string.error_link_lost))
        }
        onProgress(commands.size)
    }
}
