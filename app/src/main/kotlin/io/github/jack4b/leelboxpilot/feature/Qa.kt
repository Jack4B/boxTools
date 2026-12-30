package io.github.jack4b.leelboxpilot.feature

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import io.github.jack4b.leelboxpilot.AppGraph
import io.github.jack4b.leelboxpilot.EventKind
import io.github.jack4b.leelboxpilot.PackageSource
import io.github.jack4b.leelboxpilot.R
import io.github.jack4b.leelboxpilot.Utf8Stream
import io.github.jack4b.leelboxpilot.adb.ShellSession
import io.github.jack4b.leelboxpilot.adb.openShell
import io.github.jack4b.leelboxpilot.adb.sync
import io.github.jack4b.leelboxpilot.data.TvLink
import io.github.jack4b.leelboxpilot.design.*
import io.github.jack4b.leelboxpilot.redeploy
import io.github.jack4b.leelboxpilot.tools.AppCatalog
import io.github.jack4b.leelboxpilot.tools.BugReport
import io.github.jack4b.leelboxpilot.tools.LogEntry
import io.github.jack4b.leelboxpilot.tools.LogFilter
import io.github.jack4b.leelboxpilot.tools.LogLevel
import io.github.jack4b.leelboxpilot.tools.Logcat
import io.github.jack4b.leelboxpilot.tools.Media
import io.github.jack4b.leelboxpilot.tools.ProcessExit
import io.github.jack4b.leelboxpilot.tools.Processes
import io.github.jack4b.leelboxpilot.tools.Redactor
import io.github.jack4b.leelboxpilot.tools.ReportArchive
import io.github.jack4b.leelboxpilot.tools.Shell
import io.github.jack4b.leelboxpilot.ui.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import io.github.jack4b.leelboxpilot.design.R as Icons

/** Składa wiersze z porcji bajtów i pamięta ostatnie [limit] wpisów. Dostęp z dwóch wątków. */
class LogBuffer(private val limit: Int = 20_000) {
    private val entries = ArrayDeque<LogEntry>()
    private val decoder = Utf8Stream()
    private var rest = ""

    @Synchronized fun append(data: ByteArray) {
        val lines = (rest + decoder.decode(data)).split('\n')
        rest = lines.last()
        for (line in lines.dropLast(1)) Logcat.parse(line.trimEnd('\r'))?.let(entries::addLast)
        while (entries.size > limit) entries.removeFirst()
    }

    @Synchronized fun snapshot(): List<LogEntry> = entries.toList()
    @Synchronized fun clear() { entries.clear() }
}

data class QaState(val packageName: String? = null, val level: LogLevel = LogLevel.VERBOSE, val tag: String = "", val query: String = "", val isRegex: Boolean = false, val isPaused: Boolean = false)

class QaViewModel(graph: AppGraph, initialPackage: String?) : PilotViewModel(graph) {
    val state = MutableStateFlow(QaState(packageName = initialPackage))
    val exits = MutableStateFlow<List<ProcessExit>?>(null)
    val installs = graph.database.tools().installs().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    private val buffer = LogBuffer()
    private val log = MutableStateFlow<List<LogEntry>>(emptyList())

    /** Numery procesów aplikacji. Stare zostają, bo najciekawsze wpisy pochodzą zwykle z procesu, który już padł. */
    private val pids = MutableStateFlow<Set<Int>>(emptySet())

    val filter = combine(state, pids) { s, pids -> LogFilter(s.level, s.tag, s.query, s.isRegex, if (s.packageName == null) null else pids) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, LogFilter())
    val shown = combine(log, filter) { entries, filter -> entries.filter(filter::matches) }.flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val crash = shown.let { flow -> combine(flow, state) { entries, _ -> Logcat.crashSummary(entries) } }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    init {
        onLink { link -> if (link != null) stream(link) }
        onLink { link -> if (link != null) watchPids() }
        onLink { link -> if (link != null) loadExits() }
        act {
            while (true) {
                delay(120)
                if (!state.value.isPaused) buffer.snapshot().let { now -> if (now.size != log.value.size || now.lastOrNull() !== log.value.lastOrNull()) log.value = now }
            }
        }
    }

    private suspend fun stream(link: TvLink) {
        val session = runInterruptible(Dispatchers.IO) { link.connection.openShell(Logcat.STREAM, pty = false) }
        try {
            while (true) {
                when (val event = runInterruptible(Dispatchers.IO) { session.next() } ?: return) {
                    is ShellSession.Event.Output -> if (!event.isError) buffer.append(event.data)
                    is ShellSession.Event.Exit -> return
                }
            }
        } finally {
            session.close()
        }
    }

    private suspend fun watchPids(): Unit = state.collectLatest { s ->
        val name = s.packageName ?: return@collectLatest
        while (true) {
            val found = graph.shell(Logcat.pidsOf(name)).stdout.split(Regex("\\s+")).mapNotNull(String::toIntOrNull)
            if (!pids.value.containsAll(found)) pids.value += found
            delay(2_000)
        }
    }

    private suspend fun loadExits() { exits.value = Processes.parseExits(graph.shell(Processes.EXIT_INFO, 60_000).stdout) }
    fun refreshExits() = act { loadExits() }

    fun edit(change: (QaState) -> QaState) { state.value = change(state.value) }
    fun choose(packageName: String?) {
        pids.value = emptySet()
        edit { it.copy(packageName = packageName) }
    }

    fun clear() = act {
        graph.run(Logcat.CLEAR)
        buffer.clear()
        log.value = emptyList()
    }

    fun save(uri: android.net.Uri) = act {
        val text = shown.value.joinToString("\n", postfix = "\n", transform = Logcat::format)
        withContext(Dispatchers.IO) { graph.files.write(uri).use { it.write(text.encodeToByteArray()) } }
        graph.message(R.string.log_saved)
    }

    fun redeploy(grantPermissions: Boolean) = act {
        clear().join()
        choose(graph.redeploy(grantPermissions))
    }

    /** Paczka .zip z raportem w Markdown i surowymi danymi. Wszystko przechodzi przez [Redactor]. */
    fun report() = graph.operations.start(graph.app.getString(R.string.op_report)) {
        val link = graph.requireLink()
        val name = state.value.packageName
        val details = name?.let { AppCatalog.details(link.connection, it) }
        val exits = Processes.parseExits(graph.shell(if (name == null) Processes.EXIT_INFO else "${Processes.EXIT_INFO} ${Shell.pkg(name)}", 60_000).stdout)
        val entries = buffer.snapshot().filter { name == null || it.pid in pids.value || it.tag == "ActivityManager" && name in it.message }
        val report = BugReport(link.specs, name ?: "system", details, exits, entries, dateTime(System.currentTimeMillis()))
        val files = mapOf(
            "raport.md" to report.markdown(),
            "logcat.txt" to entries.joinToString("\n", transform = Logcat::format),
            "meminfo.txt" to graph.shell(Processes.MEMINFO + (name?.let { " ${Shell.pkg(it)}" } ?: ""), 60_000).stdout,
            "display.txt" to graph.shell(Media.DISPLAY).stdout,
            "getprop.txt" to graph.shell("getprop").stdout,
        )
        val redactor = Redactor(listOf(link.specs.serial, link.profile.host, link.profile.name))
        val file = File(graph.files.shared, "raport-${name ?: "system"}-${stamp()}.zip")
        withContext(Dispatchers.IO) { file.outputStream().use { ReportArchive.write(it, files, redactor) } }
        graph.event(EventKind.REPORT, name.orEmpty())
        graph.files.share(file, "application/zip")
    }

    fun systemReport() = graph.operations.start(graph.app.getString(R.string.op_bugreport)) { progress ->
        val output = graph.run("bugreportz", 900_000)
        val path = output.lines().firstOrNull { it.startsWith("OK:") }?.removePrefix("OK:")?.trim() ?: throw IOException(output.trim())
        val file = File(graph.files.shared, "bugreport-${stamp()}.zip")
        graph.transfers.download(graph.requireLink().connection, path, file, progress)
        graph.shell("rm -f ${Shell.path(path)}")
        graph.files.share(file, "application/zip")
    }
}

@Composable
fun QaScreen(packageName: String?, navigator: Navigator) {
    val graph = LocalGraph.current
    val model = pilotViewModel("qa-$packageName") { QaViewModel(it, packageName) }
    val state by model.state.collectAsStateWithLifecycle()
    val link = rememberLink()
    val names by graph.labels.names.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableStateOf(0) }
    var picking by remember { mutableStateOf(false) }
    var reporting by remember { mutableStateOf(false) }
    var deploying by remember { mutableStateOf(false) }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri -> uri?.let { model.save(it) } }

    Column(Modifier.fillMaxSize()) {
        ScreenHeader(t(R.string.tool_qa), onBack = navigator::back, backLabel = t(R.string.key_back)) {
            if (tab == 0) {
                IconAction(if (state.isPaused) Icons.drawable.ic_play_arrow else Icons.drawable.ic_pause, t(if (state.isPaused) R.string.resume else R.string.pause), { model.edit { it.copy(isPaused = !it.isPaused) } })
                IconAction(Icons.drawable.ic_save, t(R.string.save_log), { save.launch("logcat-${stamp()}.txt") })
            } else if (tab == 1) IconAction(Icons.drawable.ic_refresh, t(R.string.refresh), { model.refreshExits() }, enabled = link != null)
        }
        Segments(listOf(0 to t(R.string.logcat), 1 to t(R.string.exits), 2 to t(R.string.installs)), tab, { tab = it }, Modifier.padding(horizontal = 16.dp))
        if (link == null) OfflineBanner({ navigator.open(Route.Connect) }, Modifier.padding(16.dp, 8.dp))
        when (tab) {
            0 -> LogPanel(model, state, state.packageName?.let { graph.labels.name(it, names) }, Modifier.weight(1f)) { picking = true }
            1 -> ExitsPanel(model, names, Modifier.weight(1f)) { model.choose(it); tab = 0 }
            else -> InstallsPanel(model, Modifier.weight(1f))
        }
        val crash by model.crash.collectAsStateWithLifecycle()
        val current = crash
        if (tab == 0 && current != null) Banner(t(R.string.crash_title), Modifier.padding(16.dp, 4.dp), current, Tone.ERROR)
        ButtonRow(Modifier.fillMaxWidth().padding(16.dp, 8.dp, 16.dp, 12.dp)) {
            PillButton(t(R.string.redeploy), { deploying = true }, Modifier.weight(1f), Icons.drawable.ic_replay, enabled = link != null)
            PillButton(t(R.string.report), { reporting = true }, Modifier.weight(1f), Icons.drawable.ic_share, enabled = link != null, primary = true)
        }
    }
    if (picking) AppPicker({ picking = false }, includeSystem = true) { model.choose(it) }
    if (deploying) RedeploySheet({ deploying = false }) { model.redeploy(it) }
    if (reporting) PilotSheet({ reporting = false }, t(R.string.report)) {
        Text(if (state.packageName == null) t(R.string.report_system_text) else t(R.string.report_text, graph.labels.name(state.packageName!!, names)), style = MaterialTheme.typography.bodyLarge)
        Bullet(Icons.drawable.ic_shield, t(R.string.report_anonymous))
        PillButton(t(R.string.report_create), { model.report(); reporting = false }, Modifier.fillMaxWidth(), Icons.drawable.ic_share, primary = true)
        SectionTitle(t(R.string.bugreport))
        Text(t(R.string.bugreport_text), style = MaterialTheme.typography.bodyMedium, color = PilotColors.onSurfaceVariant)
        PillButton(t(R.string.bugreport_create), { model.systemReport(); reporting = false }, Modifier.fillMaxWidth())
    }
}

/** Ponowne wgranie ostatniej paczki albo wybór nowej. */
@Composable
private fun RedeploySheet(onDismiss: () -> Unit, onRedeploy: (Boolean) -> Unit) = PilotSheet(onDismiss, t(R.string.redeploy)) {
    val graph = LocalGraph.current
    val settings by graph.appSettings.collectAsStateWithLifecycle()
    var grant by rememberSaveable { mutableStateOf(true) }
    var name by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(settings?.lastApkUri) { name = graph.installer.lastSource()?.name }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) graph.launch {
            val file = graph.files.describe(uri)
            if (!io.github.jack4b.leelboxpilot.Installer.isPackage(file.name)) graph.message(R.string.share_rejected, 1)
            else {
                graph.installer.remember(PackageSource.Document(uri, file.name, file.size))
                name = file.name
            }
        }
    }
    Text(t(R.string.redeploy_text), style = MaterialTheme.typography.bodyLarge)
    ListRow(name ?: t(R.string.redeploy_choose), subtitle = if (name == null) null else t(R.string.redeploy_change), leading = { IconTile(Icons.drawable.ic_android) }, onClick = { pick.launch(arrayOf("*/*")) })
    SwitchRow(t(R.string.option_grant), grant, { grant = it }, subtitle = t(R.string.option_grant_text))
    PillButton(t(R.string.redeploy_start), { onRedeploy(grant); onDismiss() }, Modifier.fillMaxWidth(), Icons.drawable.ic_rocket_launch, enabled = name != null, primary = true)
}

private val LOG_BACKGROUND = Color(0xFF05080A)

/** Kolory na stałym czarnym tle, więc nie zależą od motywu. */
private fun color(level: LogLevel) = when (level) {
    LogLevel.VERBOSE, LogLevel.DEBUG -> Color(0xFFDFE8E4)
    LogLevel.INFO -> Color(0xFF80DEC7)
    LogLevel.WARNING -> Color(0xFFF5C36B)
    LogLevel.ERROR, LogLevel.FATAL -> Color(0xFFFFB4AB)
}

@Composable
private fun LogPanel(model: QaViewModel, state: QaState, label: String?, modifier: Modifier, onPick: () -> Unit) = Column(modifier) {
    val entries by model.shown.collectAsStateWithLifecycle()
    val filter by model.filter.collectAsStateWithLifecycle()
    var levels by remember { mutableStateOf(false) }
    var searching by rememberSaveable { mutableStateOf(false) }
    val list = rememberLazyListState()
    var follow by remember { mutableStateOf(true) }
    // Przewinięcie w górę zatrzymuje podążanie za logiem, a powrót na dół je wznawia.
    LaunchedEffect(list.isScrollInProgress) { if (list.isScrollInProgress) follow = false else if (!list.canScrollForward) follow = true }
    LaunchedEffect(entries.size, entries.lastOrNull(), follow) { if (follow && entries.isNotEmpty()) list.scrollToItem(entries.lastIndex) }

    Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 4.dp), Arrangement.spacedBy(8.dp)) {
        FilterChip(state.packageName != null, onPick, { Text(label ?: t(R.string.any_app)) }, trailingIcon = if (state.packageName == null) null else ({ IconAction(Icons.drawable.ic_close, t(R.string.any_app), { model.choose(null) }) }))
        Box {
            FilterChip(state.level != LogLevel.VERBOSE, { levels = true }, { Text(t(R.string.level, state.level.letter.toString())) })
            DropdownMenu(levels, { levels = false }) {
                LogLevel.entries.forEach { level -> DropdownMenuItem({ Text("${level.letter}  ${t(levelName(level))}") }, { model.edit { it.copy(level = level) }; levels = false }) }
            }
        }
        FilterChip(state.query.isNotEmpty() || state.tag.isNotEmpty(), { searching = !searching }, { Text(t(R.string.filter)) }, leadingIcon = { PilotIcon(Icons.drawable.ic_filter_list, null) })
        FilterChip(false, { model.clear() }, { Text(t(R.string.clear)) })
    }
    if (searching) Column(Modifier.padding(horizontal = 16.dp), Arrangement.spacedBy(4.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Field(state.tag, { v -> model.edit { it.copy(tag = v) } }, t(R.string.tag), Modifier.weight(1f), mono = true)
            Field(state.query, { v -> model.edit { it.copy(query = v) } }, t(R.string.text), Modifier.weight(1.4f), mono = true, error = if (filter.isValid) null else t(R.string.regex_invalid))
        }
        FilterChip(state.isRegex, { model.edit { it.copy(isRegex = !it.isRegex) } }, { Text("Regex") })
    }
    Box(Modifier.weight(1f).fillMaxWidth().padding(16.dp, 6.dp).clip(MaterialTheme.shapes.large).background(LOG_BACKGROUND)) {
        if (entries.isEmpty()) Text(t(R.string.log_empty), Modifier.padding(20.dp), color = Color(0xFF9AA8A2))
        SelectionContainer {
            LazyColumn(Modifier.fillMaxSize(), list, PaddingValues(16.dp, 14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(entries.size) { i ->
                    val e = entries[i]
                    Row {
                        Text(e.level.letter.toString(), Modifier.width(26.dp), style = Mono, fontWeight = FontWeight.Bold, color = color(e.level))
                        Column {
                            Text("${e.tag}  ${e.time.substringAfter(' ')}", style = Mono, color = Color(0xFF9AA8A2))
                            Text(e.message, style = Mono, color = if (e.level >= LogLevel.WARNING) color(e.level) else Color(0xFFDFE8E4))
                        }
                    }
                }
            }
        }
    }
}

private fun levelName(level: LogLevel) = when (level) {
    LogLevel.VERBOSE -> R.string.level_verbose
    LogLevel.DEBUG -> R.string.level_debug
    LogLevel.INFO -> R.string.level_info
    LogLevel.WARNING -> R.string.level_warning
    LogLevel.ERROR -> R.string.level_error
    LogLevel.FATAL -> R.string.level_fatal
}

@Composable
private fun ExitsPanel(model: QaViewModel, names: Map<String, String>, modifier: Modifier, onLog: (String) -> Unit) {
    val graph = LocalGraph.current
    val exits by model.exits.collectAsStateWithLifecycle()
    val state by model.state.collectAsStateWithLifecycle()
    var onlyProblems by rememberSaveable { mutableStateOf(true) }
    ScreenList(modifier.padding(top = 8.dp), spacing = 3.dp) {
        val shown = exits?.filter { (!onlyProblems || it.reason.isProblem) && (state.packageName == null || it.packageName == state.packageName) }
        item { FilterChip(onlyProblems, { onlyProblems = !onlyProblems }, { Text(t(R.string.only_problems)) }) }
        if (shown == null) item { SkeletonRows(6) }
        else if (shown.isEmpty()) item { Placeholder(Icons.drawable.ic_check, t(R.string.no_exits), text = t(R.string.no_exits_text)) }
        else itemsIndexed(shown) { index, exit ->
            ListRow(
                graph.labels.name(exit.packageName, names), subtitle = listOf("${t(exit.reason.text)} · ${exit.time}", exit.description).filter { it.isNotBlank() }.joinToString("\n"), subtitleLines = 4,
                shape = groupShape(index, shown.size), onClick = { onLog(exit.packageName) },
                leading = { PilotIcon(if (exit.reason.isProblem) Icons.drawable.ic_warning else Icons.drawable.ic_info, null, tint = if (exit.reason.isProblem) PilotColors.accent else PilotColors.onSurfaceVariant) },
            )
        }
    }
}

@Composable
private fun InstallsPanel(model: QaViewModel, modifier: Modifier) {
    val installs by model.installs.collectAsStateWithLifecycle()
    ScreenList(modifier.padding(top = 8.dp), spacing = 3.dp) {
        if (installs.isEmpty()) item { Placeholder(Icons.drawable.ic_history, t(R.string.installs_empty)) }
        itemsIndexed(installs, { _, it -> it.id }) { index, record ->
            ListRow(
                record.fileName, subtitle = listOf("${record.packageName} ${record.version}".trim(), "${dateTime(record.time)} · Guard: ${t(verdictText(record.verdict))}", record.message).filter { it.isNotBlank() }.joinToString("\n"), subtitleLines = 5,
                shape = groupShape(index, installs.size),
                leading = { PilotIcon(if (record.success) Icons.drawable.ic_check else Icons.drawable.ic_error, null, tint = if (record.success) PilotColors.primary else PilotColors.error) },
            )
        }
    }
}

private fun verdictText(name: String) = when (name) { "OK" -> R.string.verdict_ok; "WARNING" -> R.string.verdict_warning; else -> R.string.verdict_blocked }
