package io.github.jack4b.leelboxpilot.feature

import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import io.github.jack4b.leelboxpilot.AppGraph
import io.github.jack4b.leelboxpilot.EventKind
import io.github.jack4b.leelboxpilot.R
import io.github.jack4b.leelboxpilot.adb.shell
import io.github.jack4b.leelboxpilot.data.TvLink
import io.github.jack4b.leelboxpilot.design.*
import io.github.jack4b.leelboxpilot.tools.AppCatalog
import io.github.jack4b.leelboxpilot.tools.AppCommands
import io.github.jack4b.leelboxpilot.tools.AppDetails
import io.github.jack4b.leelboxpilot.tools.AppPermission
import io.github.jack4b.leelboxpilot.tools.AppSize
import io.github.jack4b.leelboxpilot.tools.BootloopGuard
import io.github.jack4b.leelboxpilot.tools.InstalledApp
import io.github.jack4b.leelboxpilot.tools.ProcessExit
import io.github.jack4b.leelboxpilot.tools.Processes
import io.github.jack4b.leelboxpilot.tools.Shell
import io.github.jack4b.leelboxpilot.ui.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.withContext
import java.io.IOException
import io.github.jack4b.leelboxpilot.design.R as Icons

enum class AppFilter(val label: Int) { USER(R.string.filter_user), SYSTEM(R.string.filter_system), DISABLED(R.string.filter_disabled), ALL(R.string.filter_all) }
enum class AppSort(val label: Int) { NAME(R.string.sort_name), PACKAGE(R.string.sort_package), SIZE(R.string.sort_size) }

data class AppRow(val app: InstalledApp, val name: String, val isProtected: Boolean, val size: AppSize? = null)

data class AppsState(
    val rows: List<AppRow>? = null,
    val filter: AppFilter = AppFilter.USER,
    val sort: AppSort = AppSort.NAME,
    val query: String = "",
    val selected: Set<String> = emptySet(),
    val counts: Map<AppFilter, Int> = emptyMap(),
)

class AppsViewModel(graph: AppGraph) : PilotViewModel(graph) {
    private val apps = MutableStateFlow<List<InstalledApp>?>(null)
    private val guard = MutableStateFlow(BootloopGuard())
    private val view = MutableStateFlow(AppsState())

    private val sizes = MutableStateFlow<Map<String, AppSize>>(emptyMap())

    val state = combine(apps, view, graph.labels.names, guard, sizes, ::build)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AppsState())

    init {
        onLink { link -> if (link == null) apps.value = null else load(link) }
        // Nowa aplikacja z instalatora ma się pojawić bez ręcznego odświeżania.
        act { graph.labels.names.collect { graph.link.link?.let { link -> if (apps.value != null) load(link) } } }
    }

    private suspend fun load(link: TvLink) {
        apps.value = AppCatalog.list(link.connection)
        guard.value = BootloopGuard.detect(link.connection)
        sizes.value = AppCatalog.parseSizes(link.connection.shell(AppCatalog.DISK_STATS).stdout)
    }

    private fun build(apps: List<InstalledApp>?, view: AppsState, names: Map<String, String>, guard: BootloopGuard, sizes: Map<String, AppSize>): AppsState {
        if (apps == null) return view.copy(rows = null)
        fun AppFilter.accepts(app: InstalledApp) = when (this) {
            AppFilter.USER -> !app.isSystem
            AppFilter.SYSTEM -> app.isSystem && app.isInstalled
            AppFilter.DISABLED -> !app.isEnabled || !app.isInstalled
            AppFilter.ALL -> true
        }
        val rows = apps.filter { view.filter.accepts(it) }.map { AppRow(it, graph.labels.name(it.packageName, names), guard.isProtected(it.packageName), sizes[it.packageName]) }
            .filter { view.query.isBlank() || it.name.contains(view.query, true) || it.app.packageName.contains(view.query, true) }
        val sorted = when (view.sort) {
            AppSort.NAME -> rows.sortedBy { it.name.lowercase() }
            AppSort.PACKAGE -> rows.sortedBy { it.app.packageName }
            AppSort.SIZE -> rows.sortedByDescending { it.size?.total ?: 0 }
        }
        return view.copy(rows = sorted, counts = AppFilter.entries.associateWith { f -> apps.count { f.accepts(it) } }, selected = view.selected.filter { p -> apps.any { it.packageName == p } }.toSet())
    }

    fun filter(value: AppFilter) { view.value = view.value.copy(filter = value, selected = emptySet()) }
    fun sort(value: AppSort) { view.value = view.value.copy(sort = value) }
    fun search(value: String) { view.value = view.value.copy(query = value) }
    fun clearSelection() { view.value = view.value.copy(selected = emptySet()) }
    fun toggle(packageName: String) { view.value = view.value.let { it.copy(selected = if (packageName in it.selected) it.selected - packageName else it.selected + packageName) } }

    fun refresh() = act { load(graph.requireLink()) }

    /** Wykonuje polecenie na każdej aplikacji i mówi, ile się udało. Chronionych pakietów nie rusza. */
    fun bulk(rows: List<AppRow>, command: (InstalledApp) -> String) = act {
        val allowed = rows.filterNot { it.isProtected }
        var failures = 0
        allowed.forEach { row ->
            try {
                graph.run(command(row.app), 120_000)
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                failures++
                if (allowed.size == 1) throw e
            }
        }
        clearSelection()
        load(graph.requireLink())
        if (failures == 0) graph.message(R.string.bulk_done) else graph.message(R.string.bulk_partial, allowed.size - failures, allowed.size)
    }

    fun launch(app: InstalledApp) = act { graph.run(AppCommands.launch(app.packageName)) }

    fun saveApk(row: AppRow, target: Uri) = graph.operations.start(graph.app.getString(R.string.op_saving_apk, row.name)) { progress ->
        val connection = graph.requireLink().connection
        val paths = AppCatalog.apkPaths(connection, row.app.packageName)
        if (paths.isEmpty()) throw IOException(graph.app.getString(R.string.error_no_apk))
        graph.files.write(target).use { graph.transfers.saveApks(connection, paths, it, progress) }
        graph.message(R.string.apk_saved)
    }

    fun saveMany(rows: List<AppRow>, tree: Uri) = graph.operations.start(graph.app.getString(R.string.op_saving_apks)) { progress ->
        saveApks(graph, rows.map { it.app to it.name }, tree, progress)
        graph.message(R.string.apk_saved)
    }
}

/** Każda aplikacja jako osobny plik: jeden `.apk` albo `.apks` ze wszystkimi częściami. */
suspend fun saveApks(graph: AppGraph, apps: List<Pair<InstalledApp, String>>, tree: Uri, progress: io.github.jack4b.leelboxpilot.ProgressReporter) {
    val connection = graph.requireLink().connection
    apps.forEach { (app, _) ->
        val paths = AppCatalog.apkPaths(connection, app.packageName)
        if (paths.isEmpty()) return@forEach
        val name = "${app.packageName}-${app.versionCode}.${if (paths.size == 1) "apk" else "apks"}"
        graph.files.write(graph.files.createIn(tree, graph.files.rootOf(tree), name)).use { graph.transfers.saveApks(connection, paths, it, progress) }
    }
}

@Composable
fun AppsScreen(navigator: Navigator, onInstall: () -> Unit) {
    val model = pilotViewModel { AppsViewModel(it) }
    val state by model.state.collectAsStateWithLifecycle()
    val link = rememberLink()
    var searching by rememberSaveable { mutableStateOf(false) }
    var sorting by remember { mutableStateOf(false) }
    var opened by remember { mutableStateOf<String?>(null) }
    var picking by remember { mutableStateOf(false) }
    val selecting = state.selected.isNotEmpty()
    BackHandler(selecting) { model.clearSelection() }

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            if (selecting) ScreenHeader(plural(R.plurals.selected, state.selected.size), onBack = { model.clearSelection() }, backLabel = t(R.string.cancel))
            else ScreenHeader(t(R.string.tab_apps)) {
                IconAction(Icons.drawable.ic_search, t(R.string.search), { searching = !searching; if (!searching) model.search("") })
                Box {
                    IconAction(Icons.drawable.ic_sort, t(R.string.sort), { sorting = true })
                    DropdownMenu(sorting, { sorting = false }) {
                        AppSort.entries.forEach { s ->
                            DropdownMenuItem({ Text(t(s.label)) }, { model.sort(s); sorting = false }, trailingIcon = { if (s == state.sort) PilotIcon(Icons.drawable.ic_check, null) })
                        }
                    }
                }
                IconAction(Icons.drawable.ic_refresh, t(R.string.refresh), { model.refresh() }, enabled = link != null)
            }
            if (searching) Field(state.query, model::search, t(R.string.search), Modifier.fillMaxWidth().padding(horizontal = 16.dp))
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp), Arrangement.spacedBy(8.dp)) {
                AppFilter.entries.forEach { f ->
                    val count = state.counts[f]
                    FilterChip(state.filter == f, { model.filter(f) }, { Text(if (count == null) t(f.label) else "${t(f.label)} $count") }, leadingIcon = if (state.filter == f) ({ PilotIcon(Icons.drawable.ic_check, null, Modifier.size(18.dp)) }) else null)
                }
            }
            ScreenList(Modifier.weight(1f), spacing = 3.dp, bottom = 104.dp) {
                val rows = state.rows
                when {
                    link == null -> item { OfflineBanner({ navigator.open(Route.Connect) }) }
                    rows == null -> item { SkeletonRows(8) }
                    rows.isEmpty() -> item { Placeholder(Icons.drawable.ic_apps, t(R.string.no_apps_in_filter)) }
                    else -> itemsIndexed(rows, { _, row -> row.app.packageName }) { index, row ->
                        val selected = row.app.packageName in state.selected
                        ListRow(
                            row.name, Modifier.animateItem(), shape = groupShape(index, rows.size), selected = selected,
                            subtitle = when {
                                !row.app.isInstalled -> t(R.string.app_removed)
                                !row.app.isEnabled -> t(R.string.app_disabled)
                                else -> listOfNotNull(row.size?.let { bytes(it.total) }, row.app.packageName).joinToString(" · ")
                            }, subtitleLines = 1,
                            onClick = { if (selecting) model.toggle(row.app.packageName) else opened = row.app.packageName },
                            onLongClick = { model.toggle(row.app.packageName) },
                            leading = { if (selecting) Box(Modifier.size(44.dp), Alignment.Center) { Checkbox(selected, null) } else AppIcon(row.app) },
                            trailing = {
                                if (!selecting && row.app.isEnabled && row.app.isInstalled) IconAction(Icons.drawable.ic_play_arrow, t(R.string.launch_app, row.name), { model.launch(row.app) })
                                if (!selecting) PilotIcon(Icons.drawable.ic_chevron_right, null, Modifier.padding(end = 8.dp), PilotColors.onSurfaceVariant)
                            },
                        )
                    }
                }
            }
        }
        if (selecting) BulkBar(model, state, Modifier.align(Alignment.BottomCenter))
        else if (link != null) ExtendedFloatingActionButton(
            { Text(t(R.string.install)) }, { PilotIcon(Icons.drawable.ic_add, null) }, { picking = true }, Modifier.align(Alignment.BottomEnd).padding(16.dp),
            containerColor = PilotColors.primary, contentColor = PilotColors.onPrimary,
        )
    }

    val row = state.rows?.firstOrNull { it.app.packageName == opened }
    if (row != null) AppSheet(row, model, navigator) { opened = null }
    if (picking) InstallSourceSheet({ picking = false }) { picking = false; onInstall() }
}

@Composable
private fun BulkBar(model: AppsViewModel, state: AppsState, modifier: Modifier) {
    val rows = state.rows.orEmpty().filter { it.app.packageName in state.selected }
    var confirm by remember { mutableStateOf(false) }
    val folder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { tree -> tree?.let { model.saveMany(rows, it); model.clearSelection() } }
    PilotCard(modifier.padding(16.dp), PilotColors.surfaceContainerHigh, padding = androidx.compose.foundation.layout.PaddingValues(8.dp)) {
        if (rows.any { it.isProtected }) Text(t(R.string.protected_skipped), Modifier.padding(8.dp), style = MaterialTheme.typography.bodySmall)
        Row(Modifier.horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
            PillButton(t(R.string.disable), { model.bulk(rows) { AppCommands.disable(it.packageName) } }, icon = Icons.drawable.ic_block)
            PillButton(t(R.string.enable), { model.bulk(rows) { if (it.isInstalled) AppCommands.enable(it.packageName) else AppCommands.restore(it.packageName) } }, icon = Icons.drawable.ic_check)
            PillButton(t(R.string.force_stop), { model.bulk(rows) { AppCommands.stop(it.packageName) } }, icon = Icons.drawable.ic_stop)
            PillButton(t(R.string.save_apk), { folder.launch(null) }, icon = Icons.drawable.ic_download)
            PillButton(t(R.string.uninstall), { confirm = true }, icon = Icons.drawable.ic_delete, danger = true)
        }
    }
    if (confirm) ConfirmDialog(plural(R.plurals.uninstall_many, rows.size), rows.joinToString("\n") { it.name }, t(R.string.uninstall), t(R.string.cancel), { model.bulk(rows) { AppCommands.uninstall(it) } }, { confirm = false }, danger = true)
}

/** Ikona z TV, a gdy jej nie ma, pierwsza litera nazwy. */
@Composable
fun AppIcon(app: InstalledApp, modifier: Modifier = Modifier) {
    val graph = LocalGraph.current
    val helper by graph.link.helper.collectAsStateWithLifecycle()
    val bitmap by produceState<ImageBitmap?>(null, app.packageName, app.versionCode, helper) {
        if (value == null) value = graph.labels.icon(app.packageName, app.versionCode)?.let { file -> withContext(Dispatchers.IO) { BitmapFactory.decodeFile(file.path)?.asImageBitmap() } }
    }
    val image = bitmap
    if (image != null) Image(image, null, modifier.size(44.dp).clip(RoundedCornerShape(12.dp)))
    else IconTile(if (app.isEnabled) Icons.drawable.ic_android else Icons.drawable.ic_block, modifier)
}

class AppDetailsViewModel(graph: AppGraph, private val packageName: String) : PilotViewModel(graph) {
    val details = MutableStateFlow<AppDetails?>(null)
    val exits = MutableStateFlow<List<ProcessExit>>(emptyList())

    init {
        onLink { link ->
            if (link != null) {
                details.value = AppCatalog.details(link.connection, packageName)
                exits.value = Processes.parseExits(graph.shell("${Processes.EXIT_INFO} ${Shell.pkg(packageName)}").stdout)
            }
        }
    }
}

@Composable
private fun AppSheet(row: AppRow, model: AppsViewModel, navigator: Navigator, onDismiss: () -> Unit) = PilotSheet(onDismiss) {
    val app = row.app
    val p = app.packageName
    val info = pilotViewModel("details-$p") { AppDetailsViewModel(it, p) }
    val details by info.details.collectAsStateWithLifecycle()
    val exits by info.exits.collectAsStateWithLifecycle()
    var confirm by remember { mutableStateOf<Pair<Int, () -> Unit>?>(null) }
    val mime = if (details?.splits.orEmpty().size > 1) "apks" else "apk"
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri -> uri?.let { model.saveApk(row, it) } }
    fun run(command: String) { model.bulk(listOf(row)) { command } }

    Row(Modifier.padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        AppIcon(app, Modifier.size(56.dp))
        Spacer(Modifier.width(16.dp))
        Column {
            Text(row.name, style = MaterialTheme.typography.headlineSmall)
            Text(p, style = Mono, color = PilotColors.onSurfaceVariant)
        }
    }
    val d = details
    if (d == null) Box(Modifier.fillMaxWidth().padding(8.dp).size(200.dp, 20.dp).shimmer())
    else Text(
        listOfNotNull(t(R.string.version, d.versionName, d.versionCode), t(R.string.app_sdk, d.minSdk, d.targetSdk), if (d.splits.size > 1) plural(R.plurals.parts, d.splits.size) else null, t(R.string.updated, d.lastUpdate), row.size?.let { t(R.string.app_size, bytes(it.code), bytes(it.data), bytes(it.cache)) }).joinToString("\n"),
        Modifier.padding(horizontal = 8.dp), style = MaterialTheme.typography.bodyMedium,
    )
    if (row.isProtected) Banner(t(R.string.app_protected), icon = Icons.drawable.ic_lock)
    exits.firstOrNull { it.reason.isProblem }?.let { exit ->
        Banner(t(exit.reason.text), text = listOf(exit.time, exit.description).filter { it.isNotBlank() }.joinToString("\n"), tone = Tone.WARNING, actions = {
            PillButton(t(R.string.open_logcat), { onDismiss(); navigator.openOn(Tab.TOOLS, Route.Qa(p)) })
        })
    }

    val actions = buildList {
        if (app.isInstalled && app.isEnabled) {
            add(Quick(Icons.drawable.ic_play_arrow, t(R.string.launch)) { model.launch(app) })
            add(Quick(Icons.drawable.ic_stop, t(R.string.force_stop)) { run(AppCommands.stop(p)) })
        }
        if (!app.isInstalled) add(Quick(Icons.drawable.ic_undo, t(R.string.restore_app)) { run(AppCommands.restore(p)) })
        else if (!app.isEnabled) add(Quick(Icons.drawable.ic_check, t(R.string.enable)) { run(AppCommands.enable(p)) })
        else if (!row.isProtected) add(Quick(Icons.drawable.ic_block, t(R.string.disable)) { run(AppCommands.disable(p)) })
        add(Quick(Icons.drawable.ic_download, t(R.string.save_apk)) { save.launch("$p-${app.versionCode}.$mime") })
        add(Quick(Icons.drawable.ic_info, t(R.string.info_on_tv)) { run(AppCommands.info(p)) })
        add(Quick(Icons.drawable.ic_bug_report, t(R.string.logcat)) { onDismiss(); navigator.openOn(Tab.TOOLS, Route.Qa(p)) })
    }
    QuickGrid(actions, true)
    val links = listOfNotNull(
        Triple(Icons.drawable.ic_shield, t(R.string.permissions)) { onDismiss(); navigator.open(Route.Permissions(p)) },
        if (row.isProtected || !app.isInstalled) null else Triple(Icons.drawable.ic_cleaning_services, t(R.string.clear_data)) { confirm = R.string.clear_data_text to { run(AppCommands.clearData(p)) } },
        if (row.isProtected || !app.isInstalled) null else Triple(Icons.drawable.ic_delete, t(R.string.uninstall)) { confirm = (if (app.isSystem) R.string.uninstall_system_text else R.string.uninstall_text) to { run(AppCommands.uninstall(app)); onDismiss() } },
    )
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        links.forEachIndexed { index, (icon, label, action) -> ListRow(label, shape = groupShape(index, links.size), onClick = action, leading = { IconTile(icon) }, trailing = { PilotIcon(Icons.drawable.ic_chevron_right, null) }) }
    }
    confirm?.let { (text, action) -> ConfirmDialog(row.name, t(text), t(R.string.confirm), t(R.string.cancel), action, { confirm = null }, danger = true) }
}

data class PermissionsState(val permissions: List<AppPermission>? = null, val ops: Map<String, String> = emptyMap())

class PermissionsViewModel(graph: AppGraph, private val packageName: String) : PilotViewModel(graph) {
    val state = MutableStateFlow(PermissionsState())

    init {
        onLink { link -> if (link != null) load(link) }
    }

    private suspend fun load(link: TvLink) {
        state.value = PermissionsState(
            AppCatalog.details(link.connection, packageName)?.permissions.orEmpty().sortedWith(compareBy({ !it.isRuntime }, { it.name })),
            AppCatalog.parseAppOps(graph.shell(AppCommands.appOps(packageName)).stdout),
        )
    }

    fun change(command: String) = act {
        try {
            graph.run(command)
        } finally {
            load(graph.requireLink())
        }
    }
}

@Composable
fun PermissionsScreen(packageName: String, onBack: () -> Unit) {
    val graph = LocalGraph.current
    val model = pilotViewModel("perm-$packageName") { PermissionsViewModel(it, packageName) }
    val state by model.state.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableStateOf(0) }
    Column(Modifier.fillMaxSize()) {
        ScreenHeader(graph.labels.name(packageName), onBack = onBack, backLabel = t(R.string.key_back))
        Segments(listOf(0 to t(R.string.permissions), 1 to t(R.string.app_ops)), tab, { tab = it }, Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
        ScreenList(spacing = 3.dp) {
            val permissions = state.permissions
            if (rememberOffline(graph)) item { OfflineBanner(onBack) }
            else if (permissions == null) item { SkeletonRows(6) }
            else if (tab == 0) {
                val runtime = permissions.filter { it.isRuntime }
                val fixed = permissions.filterNot { it.isRuntime }
                if (runtime.isEmpty()) item { Text(t(R.string.no_runtime_permissions), Modifier.padding(8.dp), color = PilotColors.onSurfaceVariant) }
                itemsIndexed(runtime, { _, it -> it.name }) { index, permission ->
                    SwitchRow(permission.name.substringAfterLast('.'), permission.granted, { on ->
                        model.change(if (on) AppCommands.grant(packageName, permission.name) else AppCommands.revoke(packageName, permission.name))
                    }, subtitle = permission.name, shape = groupShape(index, runtime.size))
                }
                if (fixed.isNotEmpty()) item { SectionTitle(t(R.string.install_permissions)) }
                itemsIndexed(fixed, { _, it -> it.name }) { index, permission -> ListRow(permission.name.substringAfterLast('.'), subtitle = permission.name, subtitleMono = true, shape = groupShape(index, fixed.size)) }
            } else {
                item { Text(t(R.string.app_ops_text), Modifier.padding(8.dp), style = MaterialTheme.typography.bodyMedium, color = PilotColors.onSurfaceVariant) }
                // Praca w tle jest tu zawsze, bo to najczęstszy powód wizyty, a system pokazuje tylko zmienione pozycje.
                val ops = (mapOf("RUN_ANY_IN_BACKGROUND" to "allow") + state.ops).toList()
                itemsIndexed(ops, { _, it -> it.first }) { index, (op, mode) ->
                    SwitchRow(op, mode != "ignore" && mode != "deny", { model.change(AppCommands.setAppOp(packageName, op, it)) }, subtitle = mode, shape = groupShape(index, ops.size))
                }
            }
        }
    }
}

private fun rememberOffline(graph: AppGraph) = graph.link.link == null
