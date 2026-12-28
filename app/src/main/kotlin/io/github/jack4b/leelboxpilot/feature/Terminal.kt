package io.github.jack4b.leelboxpilot.feature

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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import io.github.jack4b.leelboxpilot.AppGraph
import io.github.jack4b.leelboxpilot.PhoneProcess
import io.github.jack4b.leelboxpilot.R
import io.github.jack4b.leelboxpilot.adb.ShellSession
import io.github.jack4b.leelboxpilot.adb.openShell
import io.github.jack4b.leelboxpilot.data.ShellHistory
import io.github.jack4b.leelboxpilot.data.Snippet
import io.github.jack4b.leelboxpilot.design.*
import io.github.jack4b.leelboxpilot.tools.Shell
import io.github.jack4b.leelboxpilot.ui.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import java.io.IOException
import io.github.jack4b.leelboxpilot.design.R as Icons

/**
 * Wynik terminala jako wiersze. Obsługuje powrót karetki, cofanie i usuwa sekwencje sterujące,
 * czyli tyle, ile trzeba do zwykłych poleceń; edytory pełnoekranowe nie są celem.
 */
class TerminalBuffer(private val limit: Int = 5_000) {
    private val lines = ArrayDeque(listOf(""))
    private var column = 0
    private var pending = ""
    private val decoder = io.github.jack4b.leelboxpilot.Utf8Stream()

    fun append(data: ByteArray) {
        val text = pending + decoder.decode(data)
        pending = ""
        var i = 0
        while (i < text.length) {
            when (val c = text[i]) {
                '\u001b' -> {
                    val match = ESCAPE.matchAt(text, i)
                    if (match == null) {
                        // Sekwencja może być ucięta na granicy pakietu; dokończymy ją z następnym.
                        if (text.length - i < 64) { pending = text.substring(i); return }
                    } else {
                        when (match.value.last()) {
                            'K' -> lines[lines.lastIndex] = lines.last().take(column)
                            'J' -> if (match.value.contains('2')) { lines.clear(); lines.add(""); column = 0 }
                        }
                        i = match.range.last
                    }
                }
                '\r' -> column = 0
                '\n' -> { lines.addLast(""); column = 0; while (lines.size > limit) lines.removeFirst() }
                '\b' -> if (column > 0) column--
                '\t' -> repeat(8 - column % 8) { put(' ') }
                else -> if (c >= ' ') put(c)
            }
            i++
        }
    }

    private fun put(c: Char) {
        val line = lines.last()
        lines[lines.lastIndex] = if (column >= line.length) line.padEnd(column) + c else line.substring(0, column) + c + line.substring(column + 1)
        column++
    }

    fun snapshot(): List<String> = lines.toList()
    fun clear() { lines.clear(); lines.add(""); column = 0 }

    private companion object {
        val ESCAPE = Regex("\u001b(\\[[0-9;?]*[ -/]*[@-~]|][^\u0007\u001b]*(\u0007|\u001b\\\\)|[()][A-Z0-9]|[=>78DEHM])")
    }
}

data class TerminalState(val lines: List<String> = emptyList(), val isRunning: Boolean = false)

class TerminalViewModel(graph: AppGraph, private val directory: String?, private val onPhone: Boolean = false) : PilotViewModel(graph) {
    val state = MutableStateFlow(TerminalState())
    val history = graph.database.tools().history().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val snippets = graph.database.tools().snippets().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    private val buffer = TerminalBuffer()
    @Volatile private var session: ShellSession? = null
    @Volatile private var phone: PhoneProcess? = null

    init {
        if (onPhone) act { runOnPhone() } else onLink { link ->
            if (link == null) {
                state.value = state.value.copy(isRunning = false)
                return@onLink
            }
            while (true) {
                val shell = runInterruptible(Dispatchers.IO) { link.connection.openShell("", pty = true) }
                session = shell
                state.value = state.value.copy(isRunning = true)
                try {
                    withContext(Dispatchers.IO) {
                        runInterruptible { shell.resize(40, 100) }
                        if (directory != null) shell.write("cd ${Shell.path(directory)}\n".encodeToByteArray())
                    }
                    kotlinx.coroutines.coroutineScope {
                        val refresh = launch { publish() }
                        while (true) {
                            val event = runInterruptible(Dispatchers.IO) { shell.next() } ?: break
                            if (event is ShellSession.Event.Output) synchronized(buffer) { buffer.append(event.data) } else break
                        }
                        refresh.cancel()
                    }
                } finally {
                    session = null
                    shell.close()
                    state.value = TerminalState(synchronized(buffer) { buffer.snapshot() }, false)
                }
                // Po `exit` zaczynamy nową sesję, chyba że zniknęło połączenie.
                delay(300)
            }
        }
    }

    /** Powłoka telefonu przez Shizuku. Nie ma pseudoterminala, więc polecenia pokazujemy sami, a Ctrl+C zaczyna nową sesję. */
    private suspend fun runOnPhone() {
        var failed = false
        while (true) {
            val shell = try {
                graph.elevated.open("sh")
            } catch (e: IOException) {
                // O problemie mówimy raz, a potem czekamy, aż Shizuku ruszy.
                if (!failed) graph.report(e)
                failed = true
                delay(3_000)
                continue
            }
            failed = false
            phone = shell
            state.value = state.value.copy(isRunning = true)
            try {
                kotlinx.coroutines.coroutineScope {
                    val refresh = launch { publish() }
                    val chunk = ByteArray(16 * 1024)
                    while (true) {
                        val count = runInterruptible(Dispatchers.IO) { runCatching { shell.output.read(chunk) }.getOrDefault(-1) }
                        if (count < 0) break
                        synchronized(buffer) { buffer.append(chunk.copyOf(count)) }
                    }
                    refresh.cancel()
                }
            } finally {
                phone = null
                shell.close()
                state.value = TerminalState(synchronized(buffer) { buffer.snapshot() }, false)
            }
            delay(300)
        }
    }

    /** Ekran odświeżamy najwyżej 20 razy na sekundę, bo `logcat` potrafi sypać tysiącami wierszy. */
    private suspend fun publish() {
        var last: List<String> = emptyList()
        while (true) {
            val now = synchronized(buffer) { buffer.snapshot() }
            if (now != last) {
                last = now
                state.value = TerminalState(now, true)
            }
            delay(50)
        }
    }

    private fun write(text: String) = if (onPhone) writeOnPhone(text) else act { session?.let { s -> withContext(Dispatchers.IO) { s.write(text.encodeToByteArray()) } } ?: throw IOException(graph.app.getString(R.string.error_no_link)) }

    private fun writeOnPhone(text: String) = act {
        val shell = phone ?: throw IOException(graph.app.getString(R.string.shizuku_not_ready))
        if (text == "\u0003") {
            synchronized(buffer) { buffer.append("^C\n".encodeToByteArray()) }
            shell.close()
        } else {
            synchronized(buffer) { buffer.append("$ $text".encodeToByteArray()) }
            withContext(Dispatchers.IO) { shell.input.write(text.encodeToByteArray()); shell.input.flush() }
        }
    }

    fun send(command: String) {
        write(command + "\n")
        if (command.isNotBlank()) act { graph.database.tools().addHistory(ShellHistory(command.trim(), System.currentTimeMillis())) }
    }

    fun interrupt() = write("\u0003")
    fun tab(text: String) = write(text + "\t")
    fun clear() { synchronized(buffer) { buffer.clear() }; if (!onPhone) write("\n") }
    fun saveSnippet(snippet: Snippet) = act { graph.database.tools().saveSnippet(snippet) }
    fun deleteSnippet(snippet: Snippet) = act { graph.database.tools().deleteSnippet(snippet) }
    fun clearHistory() = act { graph.database.tools().clearHistory() }
    fun share() = graph.files.shareText(state.value.lines.joinToString("\n").trim().takeLast(100_000))

    override fun onCleared() {
        session?.close()
        phone?.close()
    }
}

@Composable
fun TerminalScreen(directory: String?, onBack: () -> Unit) {
    val settings by LocalGraph.current.appSettings.collectAsStateWithLifecycle()
    var phoneChosen by rememberSaveable { mutableStateOf(false) }
    val onPhone = phoneChosen && settings?.shizuku == true
    val model = pilotViewModel(if (onPhone) "terminal-phone" else "terminal") { TerminalViewModel(it, directory, onPhone) }
    val state by model.state.collectAsStateWithLifecycle()
    var command by rememberSaveable { mutableStateOf("") }
    var query by rememberSaveable { mutableStateOf<String?>(null) }
    var showLibrary by remember { mutableStateOf(false) }
    val list = rememberLazyListState()
    val shown = remember(state.lines, query) { query?.takeIf { it.isNotEmpty() }?.let { q -> state.lines.filter { it.contains(q, true) } } ?: state.lines }
    val atEnd = !list.canScrollForward
    LaunchedEffect(shown.size, shown.lastOrNull()) { if (shown.isNotEmpty() && (atEnd || list.firstVisibleItemIndex == 0)) list.scrollToItem(shown.lastIndex) }
    val submit = { model.send(command); command = "" }

    Column(Modifier.fillMaxSize()) {
        ScreenHeader(t(R.string.terminal), onBack = onBack, backLabel = t(R.string.key_back)) {
            IconAction(Icons.drawable.ic_search, t(R.string.search_output), { query = if (query == null) "" else null })
            IconAction(Icons.drawable.ic_share, t(R.string.share), model::share)
            IconAction(Icons.drawable.ic_history, t(R.string.history_and_snippets), { showLibrary = true })
        }
        if (settings?.shizuku == true) Segments(listOf(false to t(R.string.terminal_tv), true to t(R.string.terminal_phone)), onPhone, { phoneChosen = it }, Modifier.padding(horizontal = 16.dp))
        query?.let { Field(it, { q -> query = q }, t(R.string.search_output), Modifier.fillMaxWidth().padding(horizontal = 16.dp)) }
        if (!onPhone && rememberLink() == null) OfflineBanner(onBack, Modifier.padding(horizontal = 16.dp))
        Box(Modifier.weight(1f).fillMaxWidth().padding(16.dp, 8.dp).clip(MaterialTheme.shapes.large).background(Color(0xFF05080A))) {
            SelectionContainer {
                LazyColumn(Modifier.fillMaxSize(), list, PaddingValues(16.dp)) { itemsIndexed(shown) { _, line -> Text(line.ifEmpty { " " }, style = Mono, color = Color(0xFFDFE8E4)) } }
            }
        }
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), Arrangement.spacedBy(8.dp)) {
            PillButton("Ctrl+C", { model.interrupt() }, enabled = state.isRunning)
            if (!onPhone) PillButton("Tab", { model.tab(command); command = "" }, enabled = state.isRunning && command.isNotEmpty())
            listOf("|", "/", "-", "~", ">", "*", "$").forEach { symbol -> PillButton(symbol, { command += symbol }) }
            PillButton(t(R.string.clear), { model.clear() })
        }
        Row(Modifier.padding(16.dp, 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Field(command, { command = it }, t(R.string.command), Modifier.weight(1f), ime = ImeAction.Send, onDone = submit, mono = true, trailing = {
                IconAction(Icons.drawable.ic_send, t(R.string.send), submit, enabled = state.isRunning)
            })
        }
    }
    if (showLibrary) LibrarySheet(model, { command = it; showLibrary = false }) { showLibrary = false }
}

@Composable
private fun LibrarySheet(model: TerminalViewModel, onPick: (String) -> Unit, onDismiss: () -> Unit) = PilotSheet(onDismiss, t(R.string.history_and_snippets)) {
    val history by model.history.collectAsStateWithLifecycle()
    val snippets by model.snippets.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableStateOf(0) }
    var editing by remember { mutableStateOf<Snippet?>(null) }
    Segments(listOf(0 to t(R.string.history), 1 to t(R.string.snippets)), tab, { tab = it })
    if (tab == 0) {
        if (history.isEmpty()) Placeholder(Icons.drawable.ic_history, t(R.string.history_empty)) else {
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                history.forEachIndexed { index, entry ->
                    ListRow(entry.command, shape = groupShape(index, history.size), onClick = { onPick(entry.command) }, trailing = {
                        IconAction(Icons.drawable.ic_star, t(R.string.save_snippet), { editing = Snippet(label = entry.command.take(30), command = entry.command) })
                    })
                }
            }
            PillButton(t(R.string.clear_history), { model.clearHistory() }, Modifier.fillMaxWidth())
        }
    } else {
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            snippets.forEachIndexed { index, snippet ->
                ListRow(snippet.label, subtitle = snippet.command, subtitleMono = true, shape = groupShape(index, snippets.size), onClick = { onPick(snippet.command) }, trailing = {
                    IconAction(Icons.drawable.ic_edit, t(R.string.edit), { editing = snippet })
                })
            }
        }
        PillButton(t(R.string.add_snippet), { editing = Snippet(label = "", command = "") }, Modifier.fillMaxWidth(), Icons.drawable.ic_add)
    }
    editing?.let { snippet ->
        PilotSheet({ editing = null }, t(R.string.snippet)) {
            var label by remember { mutableStateOf(snippet.label) }
            var command by remember { mutableStateOf(snippet.command) }
            Field(label, { label = it }, t(R.string.name), Modifier.fillMaxWidth())
            Field(command, { command = it }, t(R.string.command), Modifier.fillMaxWidth(), mono = true, singleLine = false, ime = ImeAction.Default)
            ButtonRow(Modifier.fillMaxWidth()) {
                if (snippet.id != 0L) PillButton(t(R.string.delete), { model.deleteSnippet(snippet); editing = null }, Modifier.weight(1f), danger = true)
                PillButton(t(R.string.save), { model.saveSnippet(snippet.copy(label = label.ifBlank { command.take(30) }, command = command)); editing = null }, Modifier.weight(1f), primary = true, enabled = command.isNotBlank())
            }
        }
    }
}
