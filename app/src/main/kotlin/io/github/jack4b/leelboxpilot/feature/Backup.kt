package io.github.jack4b.leelboxpilot.feature

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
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
import io.github.jack4b.leelboxpilot.BackupArchive
import io.github.jack4b.leelboxpilot.EventKind
import io.github.jack4b.leelboxpilot.R
import io.github.jack4b.leelboxpilot.data.SnapshotRecord
import io.github.jack4b.leelboxpilot.design.*
import io.github.jack4b.leelboxpilot.tools.AppCatalog
import io.github.jack4b.leelboxpilot.tools.DeviceSettings
import io.github.jack4b.leelboxpilot.tools.InstalledApp
import io.github.jack4b.leelboxpilot.tools.PlannedCommand
import io.github.jack4b.leelboxpilot.tools.SettingChange
import io.github.jack4b.leelboxpilot.tools.Snapshot
import io.github.jack4b.leelboxpilot.ui.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException
import io.github.jack4b.leelboxpilot.design.R as Icons

data class Comparison(val snapshot: Snapshot, val apps: List<PlannedCommand>, val missing: List<InstalledApp>, val settings: List<SettingChange>) {
    val restorable get() = settings.filter(DeviceSettings::isRestorable)
    val settingCommands get() = DeviceSettings.restoreCommands(settings)
    val commandCount get() = apps.size + settingCommands.size
}

class BackupViewModel(graph: AppGraph) : PilotViewModel(graph) {
    val snapshots = MutableStateFlow<List<SnapshotRecord>?>(null)
    val comparison = MutableStateFlow<Comparison?>(null)
    val isBusy = MutableStateFlow(false)

    init {
        onLink { link -> if (link != null) graph.database.snapshots().list(link.specs.identity).collect { snapshots.value = it } }
    }

    private fun busy(block: suspend () -> Unit) = act {
        isBusy.value = true
        try {
            block()
        } finally {
            isBusy.value = false
        }
    }

    fun take() = busy {
        graph.snapshots.take()
        graph.message(R.string.snapshot_done)
    }

    fun delete(record: SnapshotRecord) = act { graph.database.snapshots().delete(record.id) }
    fun compare(record: SnapshotRecord) = busy { show(graph.snapshots.load(record.id)) }

    private suspend fun show(snapshot: Snapshot) {
        val connection = graph.requireLink().connection
        val now = AppCatalog.list(connection)
        val settings = if (snapshot.settings.isEmpty()) emptyList() else DeviceSettings.diff(snapshot.settings, DeviceSettings.read(connection))
        comparison.value = Comparison(snapshot, snapshot.restorePlan(now), snapshot.missing(now), settings)
    }

    fun dismiss() { comparison.value = null }

    fun restore(c: Comparison) {
        comparison.value = null
        graph.operations.start(graph.app.getString(R.string.op_restore)) {
            val failed = graph.snapshots.restore(c.apps).count { it.error != null } + c.settingCommands.count { command ->
                try {
                    graph.run(command)
                    false
                } catch (_: IOException) {
                    true
                }
            }
            if (failed == 0) graph.message(R.string.restore_done) else graph.message(R.string.restore_partial, c.commandCount - failed, c.commandCount)
        }
    }

    private suspend fun userApps(): List<Pair<InstalledApp, String>> = AppCatalog.list(graph.requireLink().connection).filter { !it.isSystem && it.isInstalled }.map { it to graph.labels.name(it.packageName) }.sortedBy { it.second.lowercase() }

    fun shareList(json: Boolean) = act {
        val apps = userApps()
        val file = File(graph.files.shared, "aplikacje-${stamp()}.${if (json) "json" else "md"}")
        val text = if (json) Json { prettyPrint = true }.encodeToString(apps.map { mapOf("name" to it.second, "package" to it.first.packageName, "versionCode" to it.first.versionCode.toString()) })
        else BackupArchive.markdown(graph.requireLink().specs.model, apps)
        withContext(Dispatchers.IO) { file.writeText(text) }
        graph.files.share(file, if (json) "application/json" else "text/markdown")
    }

    fun downloadAll(tree: Uri) = graph.operations.start(graph.app.getString(R.string.op_saving_apks)) { progress ->
        saveApks(graph, userApps(), tree, progress)
        graph.event(EventKind.BACKUP)
        graph.message(R.string.apk_saved)
    }

    fun export(record: SnapshotRecord, target: Uri) = act {
        val snapshot = graph.snapshots.load(record.id)
        val list = BackupArchive.markdown(snapshot.device.substringAfter('|'), snapshot.packages.map { it to graph.labels.name(it.packageName) })
        withContext(Dispatchers.IO) { BackupArchive.write(graph.files.write(target), snapshot, list) }
        graph.event(EventKind.BACKUP)
        graph.message(R.string.backup_exported)
    }

    /** Import tylko porównuje. Nic się nie zmieni, dopóki użytkownik nie zatwierdzi listy poleceń. */
    fun import(source: Uri) = busy {
        val snapshot = withContext(Dispatchers.IO) { BackupArchive.read(graph.files.open(source)) }
        if (snapshot.device.substringAfter('|') != graph.requireLink().specs.model) graph.message(R.string.backup_other_model, snapshot.device.substringAfter('|'))
        show(snapshot)
    }
}

@Composable
fun BackupScreen(navigator: Navigator, onInstall: () -> Unit) {
    val model = pilotViewModel { BackupViewModel(it) }
    val snapshots by model.snapshots.collectAsStateWithLifecycle()
    val comparison by model.comparison.collectAsStateWithLifecycle()
    val busy by model.isBusy.collectAsStateWithLifecycle()
    val link = rememberLink()
    var opened by remember { mutableStateOf<SnapshotRecord?>(null) }
    var picking by remember { mutableStateOf(false) }
    val import = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let { model.import(it) } }
    val apks = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri -> uri?.let { model.downloadAll(it) } }

    Column(Modifier.fillMaxSize()) {
        ScreenHeader(t(R.string.tool_backup), onBack = navigator::back, backLabel = t(R.string.key_back))
        ScreenList(spacing = 3.dp) {
            if (link == null) {
                item { OfflineBanner({ navigator.open(Route.Connect) }) }
                return@ScreenList
            }
            item { SectionTitle(t(R.string.snapshots)) }
            item { Text(t(R.string.snapshots_text), Modifier.padding(8.dp, 0.dp, 8.dp, 9.dp), style = MaterialTheme.typography.bodyMedium, color = PilotColors.onSurfaceVariant) }
            val list = snapshots
            if (list == null) item { SkeletonRows(2) }
            else itemsIndexed(list, { _, it -> it.id }) { index, record ->
                ListRow(dateTime(record.time), subtitle = plural(R.plurals.packages, record.packageCount), shape = groupShape(index, list.size), onClick = { opened = record }, leading = { IconTile(if (record.isBase) Icons.drawable.ic_verified_user_fill else Icons.drawable.ic_history) }, trailing = {
                    if (record.isBase) Tag(t(R.string.base), container = PilotColors.primaryContainer, content = PilotColors.onPrimaryContainer)
                    PilotIcon(Icons.drawable.ic_chevron_right, null)
                })
            }
            item {
                ButtonRow(Modifier.fillMaxWidth().padding(top = 9.dp)) {
                    PillButton(t(R.string.new_snapshot), { model.take() }, Modifier.weight(1f), Icons.drawable.ic_add, enabled = !busy, primary = true)
                    PillButton(t(R.string.import_file), { import.launch(arrayOf("application/zip", "application/octet-stream")) }, Modifier.weight(1f), Icons.drawable.ic_folder, enabled = !busy)
                }
            }
            item { SectionTitle(t(R.string.user_apps)) }
            item { ListRow(t(R.string.download_all), subtitle = t(R.string.download_all_text), shape = groupShape(0, 4), onClick = { apks.launch(null) }, leading = { IconTile(Icons.drawable.ic_download) }) }
            item { ListRow(t(R.string.install_back), subtitle = t(R.string.install_back_text), shape = groupShape(1, 4), onClick = { picking = true }, leading = { IconTile(Icons.drawable.ic_upload) }) }
            item { ListRow(t(R.string.list_markdown), subtitle = t(R.string.list_markdown_text), shape = groupShape(2, 4), onClick = { model.shareList(false) }, leading = { IconTile(Icons.drawable.ic_description) }) }
            item { ListRow(t(R.string.list_json), subtitle = t(R.string.list_json_text), shape = groupShape(3, 4), onClick = { model.shareList(true) }, leading = { IconTile(Icons.drawable.ic_code) }) }
            item { Text(t(R.string.backup_note), Modifier.padding(8.dp, 12.dp), style = MaterialTheme.typography.bodySmall, color = PilotColors.onSurfaceVariant) }
        }
    }
    opened?.let { record -> SnapshotSheet(record, model) { opened = null } }
    comparison?.let { CompareSheet(it, { model.restore(it) }, model::dismiss) }
    if (picking) InstallSourceSheet({ picking = false }) { picking = false; onInstall() }
}

@Composable
private fun SnapshotSheet(record: SnapshotRecord, model: BackupViewModel, onDismiss: () -> Unit) = PilotSheet(onDismiss, dateTime(record.time)) {
    var confirm by remember { mutableStateOf(false) }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri -> uri?.let { model.export(record, it); onDismiss() } }
    PillButton(t(R.string.compare), { model.compare(record); onDismiss() }, Modifier.fillMaxWidth(), Icons.drawable.ic_checklist, primary = true)
    PillButton(t(R.string.export_file), { export.launch("kanapilot-backup-${stamp(record.time)}.zip") }, Modifier.fillMaxWidth(), Icons.drawable.ic_save)
    if (record.isBase) Text(t(R.string.base_kept), style = MaterialTheme.typography.bodySmall, color = PilotColors.onSurfaceVariant)
    else PillButton(t(R.string.delete), { confirm = true }, Modifier.fillMaxWidth(), Icons.drawable.ic_delete, danger = true)
    if (confirm) ConfirmDialog(t(R.string.delete_snapshot), dateTime(record.time), t(R.string.delete), t(R.string.cancel), { model.delete(record); onDismiss() }, { confirm = false }, danger = true)
}

@Composable
private fun CompareSheet(c: Comparison, onRestore: () -> Unit, onDismiss: () -> Unit) = PilotSheet(onDismiss, t(R.string.changes_since)) {
    if (c.commandCount == 0) Text(t(R.string.restore_nothing), style = MaterialTheme.typography.bodyLarge) else {
        Text(t(R.string.restore_text_all), style = MaterialTheme.typography.bodyMedium)
        CodeBlock(c.apps.map { it.command } + c.settingCommands)
    }
    if (c.missing.isNotEmpty()) {
        SectionTitle(t(R.string.missing_apps))
        Text(c.missing.joinToString("\n") { it.packageName }, style = Mono)
        Text(t(R.string.missing_apps_text), style = MaterialTheme.typography.bodySmall, color = PilotColors.onSurfaceVariant)
    }
    val other = c.settings.filterNot(DeviceSettings::isRestorable)
    if (other.isNotEmpty()) {
        SectionTitle(t(R.string.other_settings))
        Text(t(R.string.other_settings_text), style = MaterialTheme.typography.bodySmall, color = PilotColors.onSurfaceVariant)
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            other.take(60).forEach { Text("${it.namespace}/${it.key}\n  ${it.before ?: "–"} → ${it.after ?: "–"}", style = Mono) }
            if (other.size > 60) Text("… ${other.size - 60}", style = Mono)
        }
    }
    if (c.commandCount > 0) PillButton(t(R.string.restore_confirm), onRestore, Modifier.fillMaxWidth(), primary = true)
    else PillButton(t(R.string.done), onDismiss, Modifier.fillMaxWidth(), primary = true)
}
