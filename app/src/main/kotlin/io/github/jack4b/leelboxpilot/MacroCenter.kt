package io.github.jack4b.leelboxpilot

import io.github.jack4b.leelboxpilot.adb.InstallOptions
import io.github.jack4b.leelboxpilot.adb.ShellResult
import io.github.jack4b.leelboxpilot.adb.shell
import io.github.jack4b.leelboxpilot.data.MacroRecord
import io.github.jack4b.leelboxpilot.data.TvLink
import io.github.jack4b.leelboxpilot.tools.LinkType
import io.github.jack4b.leelboxpilot.tools.Macro
import io.github.jack4b.leelboxpilot.tools.MacroEvent
import io.github.jack4b.leelboxpilot.tools.MacroHost
import io.github.jack4b.leelboxpilot.tools.MacroRunner
import io.github.jack4b.leelboxpilot.tools.MacroStep
import io.github.jack4b.leelboxpilot.tools.NetworkReport
import io.github.jack4b.leelboxpilot.tools.SystemCommands
import io.github.jack4b.leelboxpilot.tools.batch
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import java.io.IOException

data class SavedMacro(val id: Long, val macro: Macro, val onDashboard: Boolean)

data class MacroRun(val macro: Macro, val results: List<MacroEvent> = emptyList(), val isRunning: Boolean = true) {
    val failure get() = results.lastOrNull() as? MacroEvent.Failed
    fun result(step: Int): MacroEvent? = results.lastOrNull { it.index == step }
}

class MacroCenter(private val graph: AppGraph) {
    private val dao get() = graph.database.tools()

    val macros: Flow<List<SavedMacro>> = graph.database.tools().macros().map { all ->
        all.mapNotNull { r -> runCatching { SavedMacro(r.id, Macro.decode(r.json), r.onDashboard) }.getOrNull() }
    }

    private val _run = MutableStateFlow<MacroRun?>(null)
    val run: StateFlow<MacroRun?> = _run.asStateFlow()
    private var job: Job? = null

    /** Wbudowane makra trafiają do bazy raz; potem użytkownik może je zmienić albo usunąć. */
    suspend fun installBuiltIn() {
        if (dao.macroCount() > 0) return
        fun name(id: Int) = graph.app.getString(id)
        listOf(
            Macro(
                name(R.string.macro_cinema),
                listOf(MacroStep.ClearCache, MacroStep.Run(SystemCommands.setScreenTimeout(30)), MacroStep.Launch(CINEMA_DEFAULT)), "theaters",
            ),
            Macro(name(R.string.macro_network), listOf(MacroStep.NetworkCheck), "lan"),
            Macro(name(R.string.macro_qa), listOf(MacroStep.ClearLog, MacroStep.Redeploy(grantPermissions = true)), "bug_report"),
        ).forEach { dao.saveMacro(MacroRecord(json = it.encode())) }
    }

    suspend fun save(macro: SavedMacro) = dao.saveMacro(MacroRecord(macro.id, macro.macro.encode(), macro.onDashboard))
    suspend fun delete(macro: SavedMacro) = dao.deleteMacro(MacroRecord(macro.id, "", macro.onDashboard))

    fun start(macro: Macro) {
        job?.cancel()
        _run.value = MacroRun(macro)
        job = graph.launch {
            try {
                MacroRunner.run(macro, host).collect { event -> _run.value = _run.value?.let { it.copy(results = it.results + event) } }
                graph.event(EventKind.MACRO, macro.name)
            } finally {
                _run.value = _run.value?.copy(isRunning = false)
            }
        }
    }

    fun stop() {
        job?.cancel()
    }

    fun dismiss() {
        stop()
        _run.value = null
    }

    private val host = object : MacroHost {
        override suspend fun shell(command: String): ShellResult = graph.shell(command, 60_000)
        override suspend fun wait(millis: Long) = delay(millis)
        override suspend fun redeploy(grantPermissions: Boolean): String = graph.redeploy(grantPermissions)
        override suspend fun networkReport(): String = describe(readNetwork(graph.requireLink()))
    }

    private fun describe(r: NetworkReport): String {
        val app = graph.app
        return buildList {
            val link = when (r.active) {
                LinkType.ETHERNET -> app.getString(R.string.net_ethernet_speed, r.ethernetMbps ?: 0)
                LinkType.WIFI -> r.wifi?.let { app.getString(R.string.net_wifi_speed, it.generation, it.txMbps, it.rssi) } ?: "Wi-Fi"
                LinkType.OTHER -> r.interfaceName
            }
            add(link)
            r.ping?.let { add(app.getString(R.string.net_ping_result, it.averageMs, it.lossPercent)) }
        }.joinToString("\n")
    }

    companion object {
        const val CINEMA_DEFAULT = "com.google.android.youtube.tv"

        suspend fun readNetwork(link: TvLink): NetworkReport {
            val (route, speed, wifi) = link.connection.batch(NetworkReport.ROUTE, NetworkReport.ETHERNET_SPEED, NetworkReport.WIFI)
            val first = NetworkReport.parse(route, speed, wifi, "")
            if (first.gateway.isEmpty()) return first
            return NetworkReport.parse(route, speed, wifi, link.connection.shell(NetworkReport.ping(first.gateway)).stdout)
        }
    }
}

/** Ostatni plik z telefonu: Guard, instalacja, uruchomienie. Zwraca nazwę pakietu. */
suspend fun AppGraph.redeploy(grantPermissions: Boolean): String {
    val source = installer.lastSource() ?: throw IOException(app.getString(R.string.error_no_last_apk))
    var installed: String? = null
    val job = operations.start(app.getString(R.string.op_installing, source.name)) { progress ->
        installed = installer.installNow(source, InstallOptions(grantPermissions = grantPermissions), progress)
    }
    job.join()
    val packageName = installed ?: throw IOException(app.getString(R.string.error_install_failed))
    installer.launch(packageName)
    return packageName
}
