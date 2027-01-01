package io.github.jack4b.leelboxpilot.feature

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Checkbox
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
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.jack4b.leelboxpilot.AppGraph
import io.github.jack4b.leelboxpilot.Installer
import io.github.jack4b.leelboxpilot.PackageSource
import io.github.jack4b.leelboxpilot.R
import io.github.jack4b.leelboxpilot.adb.RemoteFile
import io.github.jack4b.leelboxpilot.adb.sync
import io.github.jack4b.leelboxpilot.data.TvLink
import io.github.jack4b.leelboxpilot.design.*
import io.github.jack4b.leelboxpilot.tools.FileCommands
import io.github.jack4b.leelboxpilot.ui.*
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.File
import java.io.IOException
import java.util.Locale
import io.github.jack4b.leelboxpilot.design.R as Icons

data class FileRow(val path: String, val name: String, val isDirectory: Boolean, val size: Long, val modified: Long)

data class FilesState(
    val path: String = HOME,
    val rows: List<FileRow>? = null,
    val error: String? = null,
    val selected: Set<String> = emptySet(),
    val clipboard: List<String> = emptyList(),
    val isMove: Boolean = false,
    val volumes: List<String> = emptyList(),
    val searchResults: Boolean = false,
) {
    companion object {
        const val HOME = "/sdcard"
    }
}

class FilesViewModel(graph: AppGraph) : PilotViewModel(graph) {
    val state = MutableStateFlow(FilesState())
    private var loading: Job? = null

    init {
        onLink { link ->
            if (link != null) {
                state.value = state.value.copy(volumes = listOf(FilesState.HOME) + usbVolumes())
                load(link, state.value.path)
            }
        }
    }

    /** Dyski USB i karty mają w /storage nazwę będącą identyfikatorem woluminu. */
    private suspend fun usbVolumes() = graph.shell(FileCommands.VOLUMES).stdout.lines().map(String::trim).filter { Regex("[0-9A-Fa-f]{4}-[0-9A-Fa-f]{4}|[0-9A-F]{8,}").matches(it) }.map { "/storage/$it" }

    private suspend fun load(link: TvLink, path: String) {
        state.value = state.value.copy(path = path, rows = null, error = null, selected = emptySet(), searchResults = false)
        try {
            // Ukośnik na końcu otwiera cel dowiązania; samo /sdcard jest dowiązaniem.
            val list = link.connection.sync { it.list("$path/") }.filter { it.name != "." && it.name != ".." }
            if (list.isEmpty()) {
                val check = graph.shell("ls -d ${io.github.jack4b.leelboxpilot.tools.Shell.path("$path/")} && ls ${io.github.jack4b.leelboxpilot.tools.Shell.path("$path/")} >/dev/null")
                if (!check.isSuccess) throw IOException(graph.app.getString(R.string.no_access))
            }
            state.value = state.value.copy(rows = list.map { row(path, it) }.sortedWith(ORDER))
        } catch (e: IOException) {
            state.value = state.value.copy(rows = emptyList(), error = e.message)
        }
    }

    private fun row(path: String, f: RemoteFile) = FileRow("${path.trimEnd('/')}/${f.name}", f.name, f.isDirectory || f.isLink, f.size, f.modifiedSeconds * 1000)

    fun open(path: String) {
        loading?.cancel()
        loading = act { load(graph.requireLink(), path) }
    }

    fun refresh() = open(state.value.path)
    fun up(): Boolean {
        val s = state.value
        if (s.searchResults) { refresh(); return true }
        if (s.path == "/" || s.path in s.volumes) return false
        open(s.path.substringBeforeLast('/').ifEmpty { "/" })
        return true
    }

    fun toggle(path: String) { state.value = state.value.let { it.copy(selected = if (path in it.selected) it.selected - path else it.selected + path) } }
    fun clearSelection() { state.value = state.value.copy(selected = emptySet()) }
    fun selectAll() { state.value = state.value.let { s -> s.copy(selected = s.rows.orEmpty().map { it.path }.toSet()) } }
    fun cut(paths: Set<String>, move: Boolean) { state.value = state.value.copy(clipboard = paths.toList(), isMove = move, selected = emptySet()) }
    fun cancelPaste() { state.value = state.value.copy(clipboard = emptyList()) }

    fun search(query: String) = act {
        val root = state.value.path
        state.value = state.value.copy(rows = null, error = null, selected = emptySet(), searchResults = true)
        val paths = graph.shell(FileCommands.find("$root/", query), 60_000).stdout.lines().filter { it.isNotBlank() }
        val rows = graph.requireLink().connection.sync { s -> paths.map { p -> s.stat(p).let { FileRow(p.replace("//", "/"), p.substringAfterLast('/'), it.isDirectory, it.size, it.modifiedSeconds * 1000) } } }
        state.value = state.value.copy(rows = rows.sortedWith(ORDER))
    }

    private fun change(command: String) = act {
        graph.run(command, 600_000)
        load(graph.requireLink(), state.value.path)
    }

    fun createFolder(name: String) = change(FileCommands.makeDirectory("${state.value.path}/$name"))
    fun rename(row: FileRow, name: String) = change("[ ! -e ${io.github.jack4b.leelboxpilot.tools.Shell.path(row.path.substringBeforeLast('/') + "/" + name)} ] && " + FileCommands.move(listOf(row.path), "${row.path.substringBeforeLast('/')}/$name"))
    fun delete(paths: Set<String>) = change(FileCommands.delete(paths.toList()))
    fun unzip(row: FileRow) = operation(R.string.op_unpacking, row.name) { graph.run(FileCommands.unzip(row.path, row.path.substringBeforeLast('.')), 3_600_000) }

    fun paste() {
        val s = state.value
        val command = if (s.isMove) FileCommands.move(s.clipboard, s.path) else FileCommands.copy(s.clipboard, s.path)
        state.value = s.copy(clipboard = emptyList())
        operation(if (s.isMove) R.string.op_moving else R.string.op_copying, s.path.substringAfterLast('/')) { graph.run(command, 3_600_000) }
    }

    private fun operation(title: Int, name: String, block: suspend (io.github.jack4b.leelboxpilot.ProgressReporter) -> Unit) =
        graph.operations.start(graph.app.getString(title, name)) { progress ->
            val directory = state.value.path
            block(progress)
            if (state.value.path == directory) refresh()
        }

    fun upload(uris: List<Uri>) = operation(R.string.op_uploading, state.value.path.substringAfterLast('/')) { progress ->
        val sources = uris.map { graph.files.describe(it) }
        graph.transfers.upload(graph.requireLink().connection, sources, state.value.path, progress)
    }

    fun download(paths: Set<String>, tree: Uri) = operation(R.string.op_downloading, if (paths.size == 1) paths.first().substringAfterLast('/') else graph.app.getString(R.string.files_count, paths.size)) { progress ->
        graph.transfers.download(graph.requireLink().connection, paths.toList(), tree, progress)
        graph.message(R.string.downloaded)
    }

    fun share(row: FileRow) = operation(R.string.op_downloading, row.name) { progress ->
        val file = File(graph.files.shared, io.github.jack4b.leelboxpilot.PhoneFiles.safeName(row.name))
        graph.transfers.download(graph.requireLink().connection, row.path, file, progress)
        val mime = android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(file.extension.lowercase()) ?: "application/octet-stream"
        graph.files.share(file, mime)
    }

    fun zip(paths: Set<String>, name: String) = operation(R.string.op_packing, name) { progress ->
        graph.transfers.zip(graph.requireLink().connection, paths.toList(), "${state.value.path}/${name.removeSuffix(".zip")}.zip", File(graph.app.cacheDir, "zip"), progress)
    }

    suspend fun checksum(path: String, algorithm: String): String = graph.run(FileCommands.checksum(path, algorithm), 600_000).substringBefore(' ').trim()
    suspend fun folderSize(path: String): Long = graph.run(FileCommands.size(path), 120_000).trim().substringBefore('\t').toLong() * 1024

    private companion object {
        val ORDER = compareBy<FileRow>({ !it.isDirectory }, { it.name.lowercase(Locale.getDefault()) })
    }
}

fun fileIcon(row: FileRow): Int = if (row.isDirectory) Icons.drawable.ic_folder_fill else when (row.name.substringAfterLast('.', "").lowercase()) {
    "apk", "xapk", "apks", "apkm" -> Icons.drawable.ic_android
    "mp4", "mkv", "avi", "mov", "webm", "ts", "m4v" -> Icons.drawable.ic_movie
    "mp3", "flac", "wav", "ogg", "m4a", "aac" -> Icons.drawable.ic_music_note
    "png", "jpg", "jpeg", "webp", "gif", "heic" -> Icons.drawable.ic_image
    "zip", "7z", "rar", "tar", "gz" -> Icons.drawable.ic_archive
    else -> Icons.drawable.ic_description
}

private val TEXT_TYPES = setOf("txt", "log", "json", "xml", "conf", "cfg", "ini", "md", "sh", "m3u", "m3u8", "srt", "sub", "csv", "yml", "yaml", "properties", "nfo")

@Composable
fun FilesScreen(navigator: Navigator, onInstall: () -> Unit) {
    val graph = LocalGraph.current
    val model = pilotViewModel { FilesViewModel(it) }
    val state by model.state.collectAsStateWithLifecycle()
    val link = rememberLink()
    var opened by remember { mutableStateOf<FileRow?>(null) }
    var prompt by remember { mutableStateOf<Prompt?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }
    val selecting = state.selected.isNotEmpty()
    val upload = rememberLauncherForActivityResult(ActivityResultContracts.GetMultipleContents()) { if (it.isNotEmpty()) model.upload(it) }
    val download = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { tree -> tree?.let { model.download(state.selected, it); model.clearSelection() } }
    BackHandler(selecting || state.searchResults || state.path !in state.volumes && state.path != "/" && state.volumes.isNotEmpty()) { if (selecting) model.clearSelection() else model.up() }

    Column(Modifier.fillMaxSize()) {
        if (selecting) ScreenHeader(plural(R.plurals.selected, state.selected.size), onBack = model::clearSelection, backLabel = t(R.string.cancel)) {
            IconAction(Icons.drawable.ic_select_all, t(R.string.select_all), model::selectAll)
        } else ScreenHeader(t(R.string.tab_files)) {
            IconAction(Icons.drawable.ic_cast, t(R.string.media_title), { navigator.open(Route.MediaCast) })
            IconAction(Icons.drawable.ic_search, t(R.string.search), { prompt = Prompt.Search }, enabled = link != null)
            IconAction(Icons.drawable.ic_refresh, t(R.string.refresh), { model.refresh() }, enabled = link != null)
            IconAction(Icons.drawable.ic_terminal, t(R.string.terminal), { navigator.open(Route.Terminal(state.path)) }, enabled = link != null)
        }
        if (state.volumes.size > 1) Segments(state.volumes.mapIndexed { i, v -> v to if (i == 0) t(R.string.internal_storage) else "USB ${v.substringAfterLast('/')}" }, state.volumes.lastOrNull { state.path.startsWith(it) } ?: "", { model.open(it) }, Modifier.padding(horizontal = 16.dp))
        if (state.searchResults) Text(t(R.string.search_results), Modifier.padding(horizontal = 24.dp, vertical = 14.dp), style = MaterialTheme.typography.titleSmall) else Breadcrumbs(state.path, model::open)
        ScreenList(Modifier.weight(1f), spacing = 3.dp) {
            val rows = state.rows
            when {
                link == null -> item { OfflineBanner({ navigator.open(Route.Connect) }) }
                rows == null -> item { SkeletonRows(8) }
                state.error != null -> item { Placeholder(Icons.drawable.ic_lock, t(R.string.folder_error), text = state.error, action = t(R.string.retry) to model::refresh) }
                rows.isEmpty() -> item { Placeholder(Icons.drawable.ic_folder, t(if (state.searchResults) R.string.nothing_found else R.string.folder_empty), action = if (state.searchResults) null else t(R.string.send_from_phone) to { upload.launch("*/*") }) }
                else -> itemsIndexed(rows, { _, row -> row.path }) { index, row ->
                    val selected = row.path in state.selected
                    ListRow(
                        row.name, Modifier.animateItem(), shape = groupShape(index, rows.size), selected = selected,
                        subtitle = if (state.searchResults) row.path.substringBeforeLast('/') else if (row.isDirectory) dateTime(row.modified) else "${bytes(row.size)} · ${dateTime(row.modified)}",
                        onClick = { if (selecting) model.toggle(row.path) else if (row.isDirectory) model.open(row.path) else opened = row },
                        onLongClick = { model.toggle(row.path) },
                        leading = { if (selecting) Box(Modifier.size(44.dp), Alignment.Center) { Checkbox(selected, null) } else IconTile(fileIcon(row)) },
                        trailing = {
                            if (!selecting && Installer.isPackage(row.name) && !row.isDirectory) PillButton(t(R.string.install), { graph.installer.add(listOf(PackageSource.TvFile(row.path))); onInstall() })
                            else if (!selecting) IconAction(Icons.drawable.ic_more_vert, t(R.string.actions_for, row.name), { opened = row })
                        },
                    )
                }
            }
        }
        if (link != null) Row(Modifier.horizontalScroll(rememberScrollState()).padding(16.dp, 8.dp), Arrangement.spacedBy(8.dp)) {
            when {
                selecting -> {
                    PillButton(t(R.string.download), { download.launch(null) }, icon = Icons.drawable.ic_download, primary = true)
                    PillButton(t(R.string.copy), { model.cut(state.selected, false) }, icon = Icons.drawable.ic_content_copy)
                    PillButton(t(R.string.move), { model.cut(state.selected, true) }, icon = Icons.drawable.ic_drive_file_move)
                    PillButton("ZIP", { prompt = Prompt.Zip(state.selected) }, icon = Icons.drawable.ic_archive)
                    PillButton(t(R.string.delete), { confirmDelete = true }, icon = Icons.drawable.ic_delete, danger = true)
                }
                state.clipboard.isNotEmpty() -> {
                    PillButton(plural(if (state.isMove) R.plurals.move_here else R.plurals.copy_here, state.clipboard.size), model::paste, icon = Icons.drawable.ic_content_paste, primary = true)
                    PillButton(t(R.string.cancel), model::cancelPaste)
                }
                else -> {
                    PillButton(t(R.string.send_from_phone), { upload.launch("*/*") }, icon = Icons.drawable.ic_upload, primary = true)
                    PillButton(t(R.string.new_folder), { prompt = Prompt.Folder }, icon = Icons.drawable.ic_create_new_folder)
                }
            }
        }
    }

    opened?.let { row -> FileSheet(row, model, navigator, onInstall, { prompt = it }) { opened = null } }
    prompt?.let { p -> PromptDialog(p, model) { prompt = null } }
    if (confirmDelete) ConfirmDialog(plural(R.plurals.delete_files, state.selected.size), state.selected.joinToString("\n") { it.substringAfterLast('/') }, t(R.string.delete), t(R.string.cancel), { model.delete(state.selected) }, { confirmDelete = false }, danger = true)
}

@Composable
private fun Breadcrumbs(path: String, onOpen: (String) -> Unit) {
    val scroll = rememberScrollState()
    LaunchedEffect(path) { scroll.animateScrollTo(scroll.maxValue) }
    Row(Modifier.horizontalScroll(scroll).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        val parts = path.trim('/').split('/').filter { it.isNotEmpty() }
        parts.forEachIndexed { index, part ->
            if (index > 0) PilotIcon(Icons.drawable.ic_chevron_right, null, Modifier.size(18.dp), PilotColors.onSurfaceVariant)
            Box(Modifier.heightIn(min = 48.dp).clickable { onOpen("/" + parts.take(index + 1).joinToString("/")) }.padding(horizontal = 8.dp), Alignment.Center) {
                Text(part, style = Mono, color = if (index == parts.lastIndex) PilotColors.onSurface else PilotColors.onSurfaceVariant)
            }
        }
    }
}

private sealed interface Prompt {
    data object Folder : Prompt
    data object Search : Prompt
    data class Rename(val row: FileRow) : Prompt
    data class Zip(val paths: Set<String>) : Prompt
}

@Composable
private fun PromptDialog(prompt: Prompt, model: FilesViewModel, onDismiss: () -> Unit) {
    val (title, initial, action) = when (prompt) {
        Prompt.Folder -> Triple(R.string.new_folder, "", R.string.create)
        Prompt.Search -> Triple(R.string.search_here, "", R.string.search)
        is Prompt.Rename -> Triple(R.string.rename, prompt.row.name, R.string.save)
        is Prompt.Zip -> Triple(R.string.pack_zip, prompt.paths.first().substringAfterLast('/').substringBeforeLast('.'), R.string.create)
    }
    var value by rememberSaveable { mutableStateOf(initial) }
    val valid = value.isNotBlank() && (prompt == Prompt.Search || '/' !in value && value != "." && value != "..")
    val submit = {
        if (valid) {
            when (prompt) {
                Prompt.Folder -> model.createFolder(value.trim())
                Prompt.Search -> model.search(value.trim())
                is Prompt.Rename -> model.rename(prompt.row, value.trim())
                is Prompt.Zip -> { model.zip(prompt.paths, value.trim()); model.clearSelection() }
            }
            onDismiss()
        }
    }
    PilotSheet(onDismiss, t(title)) {
        Field(value, { value = it }, t(if (prompt == Prompt.Search) R.string.name_contains else R.string.name), Modifier.fillMaxWidth(), onDone = submit)
        PillButton(t(action), submit, Modifier.fillMaxWidth(), primary = true, enabled = valid)
    }
}

@Composable
private fun FileSheet(row: FileRow, model: FilesViewModel, navigator: Navigator, onInstall: () -> Unit, onPrompt: (Prompt) -> Unit, onDismiss: () -> Unit) = PilotSheet(onDismiss, row.name) {
    val graph = LocalGraph.current
    var sums by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var size by remember { mutableStateOf<Long?>(null) }
    var confirm by remember { mutableStateOf(false) }
    val download = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { tree -> tree?.let { model.download(setOf(row.path), it); onDismiss() } }
    val extension = row.name.substringAfterLast('.', "").lowercase()
    Text(listOf(row.path, if (row.isDirectory) size?.let { bytes(it) } else "${bytes(row.size)} (${"%,d".format(row.size)} B)", dateTime(row.modified)).filterNotNull().joinToString("\n"), Modifier.padding(horizontal = 8.dp), style = MaterialTheme.typography.bodyMedium, color = PilotColors.onSurfaceVariant)
    val actions = buildList {
        if (Installer.isPackage(row.name) && !row.isDirectory) add(Quick(Icons.drawable.ic_android, t(R.string.install)) { graph.installer.add(listOf(PackageSource.TvFile(row.path))); onDismiss(); onInstall() })
        if (!row.isDirectory && (extension in TEXT_TYPES || extension.isEmpty()) && row.size < EditorViewModel.MAX_SIZE) add(Quick(Icons.drawable.ic_edit, t(R.string.edit)) { onDismiss(); navigator.open(Route.Editor(row.path)) })
        if (extension == "zip") add(Quick(Icons.drawable.ic_unarchive, t(R.string.unpack)) { model.unzip(row); onDismiss() })
        add(Quick(Icons.drawable.ic_download, t(R.string.download)) { download.launch(null) })
        if (!row.isDirectory) add(Quick(Icons.drawable.ic_share, t(R.string.share)) { model.share(row); onDismiss() })
        add(Quick(Icons.drawable.ic_content_copy, t(R.string.copy)) { model.cut(setOf(row.path), false); onDismiss() })
        add(Quick(Icons.drawable.ic_drive_file_move, t(R.string.move)) { model.cut(setOf(row.path), true); onDismiss() })
        add(Quick(Icons.drawable.ic_edit, t(R.string.rename)) { onDismiss(); onPrompt(Prompt.Rename(row)) })
        add(Quick(Icons.drawable.ic_archive, t(R.string.pack_zip)) { onDismiss(); onPrompt(Prompt.Zip(setOf(row.path))) })
        if (row.isDirectory) add(Quick(Icons.drawable.ic_info, t(R.string.measure_size)) { graph.launch { size = model.folderSize(row.path) } })
        else add(Quick(Icons.drawable.ic_tag, t(R.string.checksums)) { graph.launch { listOf("md5", "sha1", "sha256").forEach { sums = sums + (it to model.checksum(row.path, it)) } } })
        add(Quick(Icons.drawable.ic_delete, t(R.string.delete)) { confirm = true })
    }
    QuickGrid(actions, true)
    if (sums.isNotEmpty()) PilotCard(padding = PaddingValues(16.dp)) {
        sums.forEach { (name, value) ->
            Text(name.uppercase(), style = MaterialTheme.typography.labelMedium, color = PilotColors.onSurfaceVariant)
            androidx.compose.foundation.text.selection.SelectionContainer { Text(value, Modifier.padding(bottom = 8.dp), style = Mono) }
        }
    }
    if (confirm) ConfirmDialog(plural(R.plurals.delete_files, 1), row.name, t(R.string.delete), t(R.string.cancel), { model.delete(setOf(row.path)); onDismiss() }, { confirm = false }, danger = true)
}
