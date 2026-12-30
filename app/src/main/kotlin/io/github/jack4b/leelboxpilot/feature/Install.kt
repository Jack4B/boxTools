package io.github.jack4b.leelboxpilot.feature

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.DocumentsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import io.github.jack4b.leelboxpilot.AppGraph
import io.github.jack4b.leelboxpilot.InstallItem
import io.github.jack4b.leelboxpilot.InstallStage
import io.github.jack4b.leelboxpilot.Installer
import io.github.jack4b.leelboxpilot.PackageSource
import io.github.jack4b.leelboxpilot.PhoneFile
import io.github.jack4b.leelboxpilot.R
import io.github.jack4b.leelboxpilot.adb.InstallOptions
import io.github.jack4b.leelboxpilot.design.*
import io.github.jack4b.leelboxpilot.packages.Finding
import io.github.jack4b.leelboxpilot.packages.Severity
import io.github.jack4b.leelboxpilot.system.Incoming
import io.github.jack4b.leelboxpilot.ui.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date
import io.github.jack4b.leelboxpilot.design.R as Icons

data class PhoneApp(val packageName: String, val label: String)

private fun phoneApps(context: Context): List<PhoneApp> {
    val manager = context.packageManager
    return manager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
        .map { PhoneApp(it.activityInfo.packageName, it.loadLabel(manager).toString()) }.distinctBy { it.packageName }.sortedBy { it.label.lowercase() }
}

fun AppGraph.addDocuments(uris: List<Uri>, onAdded: () -> Unit) = launch {
    val sources = uris.mapNotNull { Incoming.document(it, files) }
    if (sources.size < uris.size) message(R.string.share_rejected, uris.size - sources.size)
    if (sources.isNotEmpty()) withContext(Dispatchers.Main) {
        installer.add(sources)
        onAdded()
    }
}

/** Skąd wziąć paczkę. */
@Composable
fun InstallSourceSheet(onDismiss: () -> Unit, onAdded: () -> Unit) {
    val graph = LocalGraph.current
    val context = LocalContext.current
    val settings by graph.appSettings.collectAsStateWithLifecycle()
    var choosingApp by remember { mutableStateOf(false) }
    var inFolder by remember { mutableStateOf(false) }
    // GET_CONTENT, a nie OPEN_DOCUMENT: tylko wtedy okno wyboru pokazuje też menedżery plików, np. Moje pliki na Samsungu.
    val files = rememberLauncherForActivityResult(ActivityResultContracts.GetMultipleContents()) { uris -> if (uris.isNotEmpty()) graph.addDocuments(uris, onAdded) }
    val folder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { tree ->
        if (tree != null) graph.launch {
            graph.files.persist(tree)
            graph.settings.setApkFolder(tree.toString())
            inFolder = true
        }
    }
    val chosenFolder = settings?.apkFolder
    if (inFolder && chosenFolder != null) {
        FolderSheet(chosenFolder.toUri(), { inFolder = false }, { folder.launch(null) }) { picked ->
            graph.installer.add(picked.map { PackageSource.Document(it.uri, it.name, it.size) })
            onAdded()
        }
        return
    }
    if (choosingApp) {
        PilotSheet({ choosingApp = false }, t(R.string.from_phone_apps)) {
            val apps by produceState<List<PhoneApp>?>(null) { value = withContext(Dispatchers.IO) { phoneApps(context) } }
            var query by remember { mutableStateOf("") }
            Field(query, { query = it }, t(R.string.search), Modifier.fillMaxWidth())
            val shown = apps?.filter { it.label.contains(query, true) || it.packageName.contains(query, true) }
            if (shown == null) SkeletonRows(6) else shown.forEachIndexed { index, app ->
                ListRow(app.label, subtitle = app.packageName, subtitleMono = true, subtitleLines = 1, shape = groupShape(index, shown.size), leading = { PhoneAppIcon(app.packageName) }, onClick = {
                    graph.installer.add(listOf(PackageSource.PhoneApp(app.packageName, app.label)))
                    onAdded()
                })
            }
        }
        return
    }
    PilotSheet(onDismiss, t(R.string.install_on_tv)) {
        val options = listOf(
            Triple(Icons.drawable.ic_description, R.string.from_files to R.string.from_files_text) { files.launch("*/*") },
            Triple(Icons.drawable.ic_folder, R.string.from_folder to R.string.from_folder_text) { if (chosenFolder != null) inFolder = true else folder.launch(null) },
            Triple(Icons.drawable.ic_android, R.string.from_phone_apps to R.string.from_phone_apps_text) { choosingApp = true },
        )
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            options.forEachIndexed { index, (icon, texts, action) -> ListRow(t(texts.first), subtitle = t(texts.second), shape = groupShape(index, options.size), leading = { IconTile(icon) }, onClick = action) }
        }
        Text(t(R.string.from_tv_hint), Modifier.padding(horizontal = 8.dp), style = MaterialTheme.typography.bodySmall, color = PilotColors.onSurfaceVariant)
    }
}

/** Paczki z zapamiętanego folderu, od najnowszej. */
@Composable
private fun FolderSheet(tree: Uri, onDismiss: () -> Unit, onChange: () -> Unit, onPick: (List<PhoneFile>) -> Unit) {
    val graph = LocalGraph.current
    var failed by remember(tree) { mutableStateOf(false) }
    val found by produceState<List<PhoneFile>?>(null, tree) {
        value = try {
            graph.files.listTree(tree).filter { !it.isDirectory && Installer.isPackage(it.name) }.sortedByDescending { it.modified }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Folder zniknął albo ktoś cofnął zgodę w ustawieniach telefonu.
            failed = true
            emptyList()
        }
    }
    var query by remember { mutableStateOf("") }
    PilotSheet(onDismiss, folderName(tree)) {
        val list = found
        when {
            list == null -> SkeletonRows(4)
            failed -> Text(t(R.string.folder_lost), style = MaterialTheme.typography.bodyMedium)
            list.isEmpty() -> Text(t(R.string.no_packages_in_folder), style = MaterialTheme.typography.bodyMedium)
            else -> {
                if (list.size > 5) Field(query, { query = it }, t(R.string.search), Modifier.fillMaxWidth())
                val shown = list.filter { it.name.contains(query.trim(), true) }
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    shown.take(100).forEachIndexed { index, file ->
                        val time = if (file.modified > 0) DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(file.modified)) else null
                        ListRow(file.name, subtitle = listOfNotNull(bytes(file.size), time).joinToString(" · "), shape = groupShape(index, minOf(shown.size, 100)), leading = { IconTile(Icons.drawable.ic_android) }, onClick = { onPick(listOf(file)) })
                    }
                }
                if (shown.size > 1) PillButton(t(R.string.folder_add_all, shown.size), { onPick(shown) }, Modifier.fillMaxWidth(), Icons.drawable.ic_select_all)
            }
        }
        PillButton(t(R.string.folder_change), onChange, Modifier.fillMaxWidth(), Icons.drawable.ic_folder)
    }
}

/** Ostatni człon ścieżki, np. „Telegram” z „primary:Download/Telegram”. */
private fun folderName(tree: Uri): String = DocumentsContract.getTreeDocumentId(tree).substringAfterLast('/').substringAfterLast(':').ifEmpty { "/" }

@Composable
private fun PhoneAppIcon(packageName: String) {
    val context = LocalContext.current
    val icon by produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, packageName) {
        value = withContext(Dispatchers.IO) { runCatching { context.packageManager.getApplicationIcon(packageName).toBitmap(132, 132).asImageBitmap() }.getOrNull() }
    }
    val image = icon
    if (image != null) Image(image, null, Modifier.size(44.dp)) else IconTile(Icons.drawable.ic_android)
}

/** Guard, opcje, postęp i wynik w jednym arkuszu. */
@Composable
fun InstallSheet(onDismiss: () -> Unit, onLogcat: (String) -> Unit) {
    val graph = LocalGraph.current
    val queue by graph.installer.queue.collectAsStateWithLifecycle()
    if (queue.isEmpty) {
        InstallSourceSheet(onDismiss) { }
        return
    }
    val title = when {
        queue.items.size > 1 -> t(R.string.install_many, queue.items.size)
        queue.items[0].verdict?.isBlocked == true -> t(R.string.guard_blocked_title)
        queue.items[0].stage == InstallStage.DONE -> t(R.string.installed_title)
        queue.items[0].stage == InstallStage.READING -> t(R.string.guard_checking)
        else -> t(R.string.install_on_tv)
    }
    PilotSheet(onDismiss, title) {
        queue.items.forEach { item -> InstallCard(item, single = queue.items.size == 1, onLogcat) }
        val reviewing = queue.items.any { it.canInstall }
        if (reviewing) {
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                val o = queue.options
                SwitchRow(t(R.string.option_replace), o.replace, { graph.installer.setOptions(o.copy(replace = it)) }, subtitle = t(R.string.option_replace_text), shape = groupShape(0, 3))
                SwitchRow(t(R.string.option_grant), o.grantPermissions, { graph.installer.setOptions(o.copy(grantPermissions = it)) }, subtitle = t(R.string.option_grant_text), shape = groupShape(1, 3))
                SwitchRow(t(R.string.option_downgrade), o.downgrade, { graph.installer.setOptions(o.copy(downgrade = it)) }, subtitle = t(R.string.option_downgrade_text), shape = groupShape(2, 3))
            }
            PillButton(if (queue.ready == 1) t(R.string.install) else plural(R.plurals.install_count, queue.ready), graph.installer::installReady, Modifier.fillMaxWidth(), Icons.drawable.ic_download, primary = true)
        } else if (!queue.isBusy) {
            PillButton(t(R.string.done), onDismiss, Modifier.fillMaxWidth(), primary = true)
        }
    }
}

@Composable
private fun InstallCard(item: InstallItem, single: Boolean, onLogcat: (String) -> Unit) {
    val graph = LocalGraph.current
    var expanded by remember { mutableStateOf(single) }
    val info = item.bundle?.base?.info
    val verdict = item.verdict
    PilotCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(info?.label ?: item.source.name, style = MaterialTheme.typography.titleMedium)
                if (info != null) Text("${info.packageName} · ${info.versionName?.let { "$it (${info.versionCode})" } ?: info.versionCode}", style = Mono, color = PilotColors.onSurfaceVariant)
            }
            when {
                item.stage == InstallStage.READING -> Tag(t(R.string.guard_checking))
                item.stage == InstallStage.WAITING -> Tag(t(R.string.waiting))
                item.stage == InstallStage.INSTALLING -> Tag(t(R.string.installing), container = PilotColors.primaryContainer, content = PilotColors.onPrimaryContainer)
                item.stage == InstallStage.DONE -> Tag(t(R.string.installed), container = PilotColors.primaryContainer, content = PilotColors.onPrimaryContainer)
                item.stage == InstallStage.FAILED || item.stage == InstallStage.UNREADABLE -> Tag(t(R.string.failed), container = PilotColors.errorContainer, content = PilotColors.onErrorContainer)
                verdict != null -> VerdictTag(verdict.severity)
            }
        }
        if (item.stage == InstallStage.INSTALLING) {
            var slow by remember { mutableStateOf(false) }
            LaunchedEffect(Unit) { delay(SLOW_INSTALL_MS); slow = true }
            if (slow) Text(t(R.string.install_look_at_tv), Modifier.padding(top = 10.dp))
        }
        if (item.stage == InstallStage.UNREADABLE) Text(t(R.string.package_unreadable, item.error.orEmpty()), Modifier.padding(top = 10.dp), color = PilotColors.error)
        if (item.stage == InstallStage.FAILED) {
            Text(t(installErrorText(item.errorCode)), Modifier.padding(top = 10.dp), color = PilotColors.error)
            Text(item.error.orEmpty(), Modifier.padding(top = 4.dp), style = Mono, color = PilotColors.onSurfaceVariant)
        }
        if (verdict != null && item.stage == InstallStage.REVIEW) {
            Column(Modifier.padding(top = 12.dp), Arrangement.spacedBy(8.dp)) {
                verdict.findings.forEach { FindingLine(it) }
                if (verdict.findings.none { it.severity != Severity.OK }) Bullet(Icons.drawable.ic_check, t(R.string.guard_ok))
            }
            if (expanded) GuardTable(item)
            Row {
                TextButton({ expanded = !expanded }) { Text(t(if (expanded) R.string.hide_details else R.string.details)) }
                if (!single) TextButton({ graph.installer.remove(item.id) }) { Text(t(R.string.skip)) }
            }
        }
        if (item.stage == InstallStage.DONE && info != null) ButtonRow(Modifier.padding(top = 14.dp)) {
            PillButton(t(R.string.launch), { graph.launch { graph.installer.launch(info.packageName) } }, Modifier.weight(1f), Icons.drawable.ic_play_arrow, primary = true)
            PillButton(t(R.string.logcat), { onLogcat(info.packageName) }, Modifier.weight(1f), Icons.drawable.ic_bug_report)
        }
    }
}

private const val SLOW_INSTALL_MS = 15_000L

@Composable
private fun VerdictTag(severity: Severity) = when (severity) {
    Severity.OK -> Tag(t(R.string.verdict_ok), container = PilotColors.primaryContainer, content = PilotColors.onPrimaryContainer)
    Severity.WARNING -> Tag(t(R.string.verdict_warning), container = PilotColors.tertiaryContainer, content = PilotColors.onTertiaryContainer)
    Severity.BLOCKED -> Tag(t(R.string.verdict_blocked), container = PilotColors.errorContainer, content = PilotColors.onErrorContainer)
}

@Composable
private fun FindingLine(finding: Finding) {
    val text = when (finding) {
        is Finding.WrongAbi -> if (finding.only64Bit) t(R.string.finding_only_64) else t(R.string.finding_abi, finding.packageAbis.joinToString(), finding.deviceAbis.joinToString())
        is Finding.SdkTooLow -> t(R.string.finding_sdk, finding.required, finding.device)
        is Finding.LowSpace -> t(R.string.finding_space, bytes(finding.required), bytes(finding.free))
        is Finding.Downgrade -> t(R.string.finding_downgrade, finding.installed, finding.offered)
        Finding.DifferentSignature -> t(R.string.finding_signature)
        Finding.NoTvLauncher -> t(R.string.finding_no_tv)
    }
    val (icon, color) = when (finding.severity) {
        Severity.BLOCKED -> Icons.drawable.ic_block to PilotColors.error
        Severity.WARNING -> Icons.drawable.ic_warning to PilotColors.accent
        Severity.OK -> Icons.drawable.ic_info to PilotColors.primary
    }
    Row {
        PilotIcon(icon, null, Modifier.size(22.dp), color)
        Text(text, Modifier.padding(start = 12.dp), style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun GuardTable(item: InstallItem) {
    val graph = LocalGraph.current
    val bundle = item.bundle ?: return
    val target = item.target ?: return
    val info = bundle.base.info
    Column(Modifier.padding(top = 14.dp)) {
        TableRow("", t(R.string.package_column), t(R.string.device_column), header = true)
        TableRow("ABI", bundle.abis.joinToString().ifEmpty { t(R.string.no_native_code) }, target.abis.joinToString())
        TableRow("Android", t(R.string.min_api, info.minSdk), "API ${target.sdk}")
        TableRow(t(R.string.space), bytes(item.selected.sumOf { it.length() } + bundle.obb.sumOf { it.file.length() }), target.freeBytes?.let { t(R.string.free_space, bytes(it)) } ?: "–")
        TableRow(t(R.string.target_sdk), "API ${info.targetSdk}", "–")
        info.certificate?.let { TableRow(t(R.string.signature), it.sha256.take(16) + "…", "–") }
        if (bundle.splits.isNotEmpty()) {
            Text(t(R.string.parts_to_install), Modifier.padding(top = 12.dp), style = MaterialTheme.typography.labelLarge)
            (listOf(bundle.base) + bundle.splits).forEach { apk ->
                val isBase = apk === bundle.base
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(enabled = !isBase) { graph.installer.toggle(item.id, apk.file) },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(apk.file in item.selected, null, Modifier.padding(end = 12.dp), enabled = !isBase)
                    Text(apk.info.split ?: "base", Modifier.weight(1f), style = Mono)
                    Text(bytes(apk.file.length()), style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

@Composable
fun TableRow(label: String, first: String, second: String, header: Boolean = false) = Column {
    Row(Modifier.padding(vertical = 9.dp), Arrangement.spacedBy(8.dp)) {
        val style = if (header) MaterialTheme.typography.labelMedium else MaterialTheme.typography.bodyMedium
        Text(label, Modifier.weight(0.8f).alignByBaseline(), style = MaterialTheme.typography.labelMedium, color = PilotColors.onSurfaceVariant)
        Text(first, Modifier.weight(1.2f).alignByBaseline(), style = style, fontWeight = if (header) FontWeight.Medium else null)
        if (second.isNotEmpty() || header) Text(second, Modifier.weight(1.2f).alignByBaseline(), style = style)
    }
    HorizontalDivider(color = PilotColors.outlineVariant)
}

/** Kody `pm` przetłumaczone na to, co może zrobić użytkownik. */
fun installErrorText(code: String?): Int = when (code) {
    "INSTALL_FAILED_UPDATE_INCOMPATIBLE", "INSTALL_FAILED_SHARED_USER_INCOMPATIBLE" -> R.string.install_error_signature
    "INSTALL_FAILED_VERSION_DOWNGRADE" -> R.string.install_error_downgrade
    "INSTALL_FAILED_INSUFFICIENT_STORAGE" -> R.string.install_error_space
    "INSTALL_FAILED_NO_MATCHING_ABIS" -> R.string.guard_blocked_error
    "INSTALL_FAILED_OLDER_SDK" -> R.string.install_error_sdk
    "INSTALL_FAILED_MISSING_SPLIT" -> R.string.install_error_split
    "INSTALL_FAILED_ALREADY_EXISTS" -> R.string.install_error_exists
    "INSTALL_FAILED_USER_RESTRICTED", "INSTALL_FAILED_VERIFICATION_FAILURE", "INSTALL_FAILED_VERIFICATION_TIMEOUT" -> R.string.install_error_verification
    else -> R.string.error_install_failed
}
