package io.github.jack4b.leelboxpilot.feature

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import io.github.jack4b.leelboxpilot.AppGraph
import io.github.jack4b.leelboxpilot.CommandOutcome
import io.github.jack4b.leelboxpilot.R
import io.github.jack4b.leelboxpilot.data.DebloatSession
import io.github.jack4b.leelboxpilot.data.SnapshotRecord
import io.github.jack4b.leelboxpilot.data.TvLink
import io.github.jack4b.leelboxpilot.design.*
import io.github.jack4b.leelboxpilot.tools.AppCatalog
import io.github.jack4b.leelboxpilot.tools.BootloopGuard
import io.github.jack4b.leelboxpilot.tools.Debloat
import io.github.jack4b.leelboxpilot.tools.DebloatDatabase
import io.github.jack4b.leelboxpilot.tools.DebloatItem
import io.github.jack4b.leelboxpilot.tools.DebloatPlan
import io.github.jack4b.leelboxpilot.tools.DebloatProfile
import io.github.jack4b.leelboxpilot.tools.InstalledApp
import io.github.jack4b.leelboxpilot.tools.PlannedCommand
import io.github.jack4b.leelboxpilot.tools.RemovalMethod
import io.github.jack4b.leelboxpilot.tools.RescueScript
import io.github.jack4b.leelboxpilot.tools.RiskLevel
import io.github.jack4b.leelboxpilot.ui.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.withContext
import java.io.File
import io.github.jack4b.leelboxpilot.design.R as Icons

data class DebloatState(
    val base: SnapshotRecord? = null,
    val isLoaded: Boolean = false,
    val apps: List<InstalledApp> = emptyList(),
    val guard: BootloopGuard = BootloopGuard(),
    val excluded: Set<String> = emptySet(),
    val profile: DebloatProfile = DebloatProfile.RECOMMENDED,
    /** null: zaznaczenie wynika z profilu. */
    val picked: Set<String>? = null,
    val method: RemovalMethod = RemovalMethod.DISABLE,
    val isBusy: Boolean = false,
    val outcome: List<CommandOutcome>? = null,
    val restore: List<PlannedCommand>? = null,
) {
    val items: List<DebloatItem> = Debloat.items(apps, DebloatDatabase.builtIn.entries, guard, excluded)

    /** Pakiety, które przestały nadawać się do wyłączenia, wypadają z zaznaczenia. */
    val selected: Set<String> = (picked ?: Debloat.preset(profile, items)).let { wanted -> items.filter { it.canSelect && it.app.isEnabled && it.app.packageName in wanted }.map { it.app.packageName }.toSet() }

    /** W gotowych profilach pokazujemy tylko opisane pozycje, a pełną listę dopiero we własnym. */
    val visible: List<DebloatItem> = if (profile == DebloatProfile.CUSTOM) items else items.filter { it.entry != null }
    val hasUnsafe = items.any { it.app.packageName in selected && (it.entry == null || it.entry!!.level >= RiskLevel.EXPERT) }
    val plan: DebloatPlan get() = DebloatPlan.create(selected, guard, method)
}

class DebloatViewModel(graph: AppGraph) : PilotViewModel(graph) {
    private val inner = MutableStateFlow(DebloatState())
    val state = combine(inner, graph.settings.settings) { state, settings -> state.copy(excluded = settings.neverTouch) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), DebloatState())
    val sessions = MutableStateFlow<List<DebloatSession>>(emptyList())

    init {
        onLink { link ->
            if (link == null) inner.value = DebloatState() else {
                load(link)
                graph.database.snapshots().sessions(link.specs.identity).collect { sessions.value = it }
            }
        }
    }

    private suspend fun load(link: TvLink) {
        val apps = AppCatalog.list(link.connection)
        inner.value = inner.value.copy(isLoaded = true, base = graph.snapshots.base(link), apps = apps, guard = BootloopGuard.detect(link.connection))
    }

    fun createBase() = act {
        inner.value = inner.value.copy(isBusy = true)
        try {
            graph.snapshots.take()
            load(graph.requireLink())
        } finally {
            inner.value = inner.value.copy(isBusy = false)
        }
    }

    fun profile(value: DebloatProfile) { inner.value = inner.value.copy(profile = value, picked = null) }
    fun method(value: RemovalMethod) { inner.value = inner.value.copy(method = value) }
    fun toggle(packageName: String) {
        val current = state.value.selected
        inner.value = inner.value.copy(picked = if (packageName in current) current - packageName else current + packageName)
    }

    fun neverTouch(packageName: String, excluded: Boolean) = act { graph.settings.setNeverTouch(packageName, excluded) }
    fun dismissOutcome() { inner.value = inner.value.copy(outcome = null) }
    fun dismissRestore() { inner.value = inner.value.copy(restore = null) }

    fun enable(packageName: String) = act {
        graph.run(io.github.jack4b.leelboxpilot.tools.AppCommands.enable(packageName), 120_000)
        load(graph.requireLink())
    }

    /** Wykonujemy plan, który użytkownik zobaczył, a nie policzony od nowa. */
    fun apply(plan: DebloatPlan) = execute(R.string.op_debloat) { graph.snapshots.apply(plan) }
    fun restore(commands: List<PlannedCommand>) = execute(R.string.op_restore) { graph.snapshots.restore(commands) }

    private fun execute(title: Int, block: suspend () -> List<CommandOutcome>) {
        inner.value = inner.value.copy(isBusy = true, restore = null)
        graph.operations.start(graph.app.getString(title)) {
            try {
                val outcome = block()
                inner.value = inner.value.copy(outcome = outcome, picked = null)
            } finally {
                inner.value = inner.value.copy(isBusy = false)
                graph.link.link?.let { link -> graph.launch { load(link) } }
            }
        }
    }

    fun planRestore() = act {
        val base = inner.value.base ?: return@act
        inner.value = inner.value.copy(restore = graph.snapshots.restorePlan(graph.snapshots.load(base.id)))
    }

    /** Skrypt włącza to, czego dotknął debloater; bez historii włącza wszystko, co było aktywne. */
    fun shareScript(windows: Boolean) = act {
        val snapshot = graph.snapshots.load((inner.value.base ?: return@act).id)
        val touched = sessions.value.flatMap { it.packages.lines() }.filter { it.isNotBlank() }.toSet()
        val file = withContext(Dispatchers.IO) {
            File(graph.files.shared, if (windows) "restore_packages.bat" else "restore_packages.sh").apply { writeText(if (windows) RescueScript.batch(snapshot, touched) else RescueScript.shell(snapshot, touched)) }
        }
        graph.files.share(file, "text/plain")
    }
}

@Composable
fun DebloatScreen(navigator: Navigator) {
    val model = pilotViewModel { DebloatViewModel(it) }
    val state by model.state.collectAsStateWithLifecycle()
    val link = rememberLink()
    DebloatContent(
        state, isOnline = link != null, onBack = navigator::back, onConnect = { navigator.open(Route.Connect) }, onCreateBase = { model.createBase() },
        onProfile = model::profile, onToggle = model::toggle, onMethod = model::method, onApply = model::apply, onRestorePlan = { model.planRestore() },
        onScript = { model.shareScript(it) }, onNeverTouch = { p, v -> model.neverTouch(p, v) }, onEnable = { model.enable(it) }, history = { dismiss -> HistorySheet(model, dismiss) },
    )
    state.restore?.let { RestoreSheet(it, onConfirm = { model.restore(it) }, onDismiss = model::dismissRestore) }
    state.outcome?.let { OutcomeSheet(it, onUndo = { model.dismissOutcome(); model.planRestore() }, onDismiss = model::dismissOutcome) }
}

/** Ekran bez połączenia z resztą aplikacji, żeby Dry-Run dało się sprawdzić testem. */
@Composable
fun DebloatContent(
    state: DebloatState,
    isOnline: Boolean,
    onBack: () -> Unit,
    onConnect: () -> Unit,
    onCreateBase: () -> Unit,
    onProfile: (DebloatProfile) -> Unit,
    onToggle: (String) -> Unit,
    onMethod: (RemovalMethod) -> Unit,
    onApply: (DebloatPlan) -> Unit,
    onRestorePlan: () -> Unit,
    onScript: (Boolean) -> Unit,
    onNeverTouch: (String, Boolean) -> Unit,
    onEnable: (String) -> Unit,
    history: @Composable (() -> Unit) -> Unit,
) {
    var showPlan by remember { mutableStateOf(false) }
    var showHistory by remember { mutableStateOf(false) }
    var showScripts by remember { mutableStateOf(false) }
    var details by remember { mutableStateOf<DebloatItem?>(null) }
    val base = state.base

    Column(Modifier.fillMaxSize()) {
        ScreenHeader(t(R.string.tool_debloat), onBack = onBack, backLabel = t(R.string.key_back)) {
            IconAction(Icons.drawable.ic_history, t(R.string.history), { showHistory = true }, enabled = isOnline)
        }
        ScreenList(Modifier.weight(1f), spacing = 3.dp) {
            if (!isOnline) {
                item { OfflineBanner(onConnect) }
                return@ScreenList
            }
            if (!state.isLoaded) {
                item { SkeletonRows(7) }
                return@ScreenList
            }
            item {
                if (base == null) Banner(t(R.string.base_missing_title), Modifier.padding(bottom = 9.dp), t(R.string.base_missing_text), Tone.WARNING, Icons.drawable.ic_shield, actions = {
                    PillButton(t(R.string.base_create), onCreateBase, primary = true, enabled = !state.isBusy)
                }) else Banner(t(R.string.base_ready), Modifier.padding(bottom = 9.dp), "${dateTime(base.time)} · ${plural(R.plurals.packages, base.packageCount)}", icon = Icons.drawable.ic_verified_user_fill)
            }
            item {
                Segments(
                    listOf(DebloatProfile.LIGHT to t(R.string.profile_light), DebloatProfile.RECOMMENDED to t(R.string.profile_recommended), DebloatProfile.CUSTOM to t(R.string.profile_custom)),
                    state.profile, onProfile, Modifier.padding(bottom = 4.dp),
                )
                Text(
                    t(when (state.profile) { DebloatProfile.LIGHT -> R.string.profile_light_text; DebloatProfile.RECOMMENDED -> R.string.profile_recommended_text; DebloatProfile.CUSTOM -> R.string.profile_custom_text }) + " " + t(R.string.debloat_hint),
                    Modifier.padding(8.dp, 6.dp, 8.dp, 10.dp), style = MaterialTheme.typography.bodyMedium, color = PilotColors.onSurfaceVariant,
                )
            }
            if (state.visible.isEmpty()) item { Placeholder(Icons.drawable.ic_check, t(R.string.debloat_nothing), text = t(R.string.debloat_nothing_text)) }
            itemsIndexed(state.visible, { _, item -> item.app.packageName }) { index, item ->
                DebloatRow(item, item.app.packageName in state.selected, base != null, groupShape(index, state.visible.size), { onToggle(item.app.packageName) }, { details = item })
            }
        }
        if (isOnline && base != null) Column(Modifier.padding(16.dp, 8.dp, 16.dp, 12.dp), Arrangement.spacedBy(8.dp)) {
            PillButton(if (state.selected.isEmpty()) t(R.string.debloat_choose) else plural(R.plurals.debloat_apply, state.selected.size), { showPlan = true }, Modifier.fillMaxWidth(), primary = true, enabled = state.selected.isNotEmpty() && !state.isBusy)
            ButtonRow(Modifier.fillMaxWidth()) {
                PillButton(t(R.string.restore_base), onRestorePlan, Modifier.weight(1f), enabled = !state.isBusy)
                PillButton(t(R.string.rescue_script), { showScripts = true }, Modifier.weight(1f))
            }
        }
    }

    if (showPlan) DryRunSheet(state, onMethod, { showPlan = false; onApply(it) }) { showPlan = false }
    if (showHistory) history { showHistory = false }
    if (showScripts) PilotSheet({ showScripts = false }, t(R.string.rescue_script)) {
        Text(t(R.string.rescue_script_text), style = MaterialTheme.typography.bodyLarge)
        CodeBlock(listOf("restore_packages.bat 192.168.1.50", "sh restore_packages.sh 192.168.1.50"))
        ButtonRow(Modifier.fillMaxWidth()) {
            PillButton("Windows (.bat)", { onScript(true) }, Modifier.weight(1f), Icons.drawable.ic_share)
            PillButton("Linux, macOS (.sh)", { onScript(false) }, Modifier.weight(1f), Icons.drawable.ic_share)
        }
    }
    details?.let { item -> ItemSheet(item, { onNeverTouch(item.app.packageName, it) }, { onEnable(item.app.packageName); details = null }) { details = null } }
}

@Composable
private fun DebloatItem.title(): String = if (LocalConfiguration.current.locales[0].language == "pl") entry?.pl?.name ?: app.packageName else entry?.en?.name ?: app.packageName

@Composable
private fun DebloatItem.effect(): String = when {
    entry == null -> t(R.string.no_description)
    LocalConfiguration.current.locales[0].language == "pl" -> entry!!.pl.effect
    else -> entry!!.en.effect
}

@Composable
private fun DebloatRow(item: DebloatItem, selected: Boolean, enabled: Boolean, shape: androidx.compose.ui.graphics.Shape, onToggle: () -> Unit, onDetails: () -> Unit) {
    val selectable = item.canSelect && item.app.isEnabled
    ListRow(
        item.title(), subtitle = item.effect(), shape = shape, enabled = selectable && enabled || !item.app.isEnabled || !item.app.isInstalled, selected = selected,
        onClick = { if (selectable && enabled) onToggle() else onDetails() }, onLongClick = onDetails,
        leading = {
            Box(Modifier.size(32.dp), Alignment.Center) {
                when {
                    item.isProtected || item.isExcluded -> PilotIcon(Icons.drawable.ic_lock, null)
                    !selectable -> PilotIcon(Icons.drawable.ic_block, null)
                    else -> Checkbox(selected, null, enabled = enabled)
                }
            }
        },
        trailing = {
            val level = item.entry?.level
            when {
                item.isProtected -> Tag(t(R.string.tag_protected))
                item.isExcluded -> Tag(t(R.string.tag_never))
                !item.app.isInstalled -> Tag(t(R.string.tag_removed))
                !item.app.isEnabled -> Tag(t(R.string.tag_disabled))
                level == null -> Tag(t(R.string.tag_unknown))
                level == RiskLevel.RECOMMENDED -> Tag(t(level.text), container = PilotColors.primaryContainer, content = PilotColors.onPrimaryContainer)
                level == RiskLevel.ADVANCED -> Tag(t(level.text), container = PilotColors.tertiaryContainer, content = PilotColors.onTertiaryContainer)
                else -> Tag(t(level.text), container = PilotColors.errorContainer, content = PilotColors.onErrorContainer)
            }
        },
    )
}

/** Polecenia w wyglądzie terminala, wspólne dla podglądów Dry-Run. */
@Composable
fun CodeBlock(lines: List<String>, modifier: Modifier = Modifier) = Column(modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium).background(Color(0xFF05080A)).padding(16.dp), Arrangement.spacedBy(6.dp)) {
    lines.forEach { Text(it, style = Mono, color = Color(0xFFDFE8E4)) }
}

@Composable
private fun DryRunSheet(state: DebloatState, onMethod: (RemovalMethod) -> Unit, onApply: (DebloatPlan) -> Unit, onDismiss: () -> Unit) = PilotSheet(onDismiss, t(R.string.dry_run_title)) {
    var accepted by remember { mutableStateOf(false) }
    val plan = remember(state.selected, state.method) { state.plan }
    Text(t(R.string.dry_run_text), style = MaterialTheme.typography.bodyMedium)
    CodeBlock(plan.commands.map { it.command })
    SwitchRow(t(R.string.method_uninstall), state.method == RemovalMethod.UNINSTALL_FOR_USER, { onMethod(if (it) RemovalMethod.UNINSTALL_FOR_USER else RemovalMethod.DISABLE) }, subtitle = t(R.string.method_uninstall_text))
    if (state.method == RemovalMethod.UNINSTALL_FOR_USER) Banner(t(R.string.method_warning), tone = Tone.WARNING)
    if (state.hasUnsafe) SwitchRow(t(R.string.unsafe_confirm), accepted, { accepted = it }, subtitle = t(R.string.unsafe_confirm_text))
    PillButton(plural(R.plurals.debloat_apply, plan.commands.size), { onApply(plan) }, Modifier.fillMaxWidth(), primary = !state.hasUnsafe, danger = state.hasUnsafe, enabled = !state.hasUnsafe || accepted)
}

@Composable
private fun RestoreSheet(commands: List<PlannedCommand>, onConfirm: () -> Unit, onDismiss: () -> Unit) = PilotSheet(onDismiss, t(R.string.restore_title)) {
    if (commands.isEmpty()) {
        Text(t(R.string.restore_nothing), style = MaterialTheme.typography.bodyLarge)
        PillButton(t(R.string.done), onDismiss, Modifier.fillMaxWidth(), primary = true)
    } else {
        Text(t(R.string.restore_text), style = MaterialTheme.typography.bodyMedium)
        CodeBlock(commands.map { it.command })
        PillButton(t(R.string.restore_confirm), onConfirm, Modifier.fillMaxWidth(), primary = true)
    }
}

@Composable
private fun OutcomeSheet(outcome: List<CommandOutcome>, onUndo: () -> Unit, onDismiss: () -> Unit) {
    val failed = outcome.filter { it.error != null }
    PilotSheet(onDismiss, if (failed.isEmpty()) t(R.string.outcome_ok) else t(R.string.outcome_partial, outcome.size - failed.size, outcome.size)) {
        Text(t(R.string.outcome_text), style = MaterialTheme.typography.bodyMedium)
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            outcome.forEachIndexed { index, result ->
                ListRow(result.command.packageName, subtitle = result.error, shape = groupShape(index, outcome.size), subtitleLines = 4, leading = {
                    PilotIcon(if (result.error == null) Icons.drawable.ic_check else Icons.drawable.ic_error, null, tint = if (result.error == null) PilotColors.primary else PilotColors.error)
                })
            }
        }
        ButtonRow(Modifier.fillMaxWidth()) {
            PillButton(t(R.string.undo_everything), onUndo, Modifier.weight(1f), Icons.drawable.ic_undo)
            PillButton(t(R.string.done), onDismiss, Modifier.weight(1f), primary = true)
        }
    }
}

@Composable
private fun ItemSheet(item: DebloatItem, onNeverTouch: (Boolean) -> Unit, onEnable: () -> Unit, onDismiss: () -> Unit) = PilotSheet(onDismiss, item.title()) {
    var excluded by remember { mutableStateOf(item.isExcluded) }
    Text(item.app.packageName, style = Mono, color = PilotColors.onSurfaceVariant)
    Text(item.effect(), style = MaterialTheme.typography.bodyLarge)
    if (item.isProtected) Banner(t(R.string.app_protected), icon = Icons.drawable.ic_lock)
    else SwitchRow(t(R.string.never_touch), excluded, { excluded = it; onNeverTouch(it) }, subtitle = t(R.string.never_touch_text))
    if (!item.app.isEnabled && item.app.isInstalled) PillButton(t(R.string.enable), onEnable, Modifier.fillMaxWidth(), Icons.drawable.ic_check, primary = true)
}

@Composable
private fun HistorySheet(model: DebloatViewModel, onDismiss: () -> Unit) = PilotSheet(onDismiss, t(R.string.debloat_history)) {
    val sessions by model.sessions.collectAsStateWithLifecycle()
    if (sessions.isEmpty()) Placeholder(Icons.drawable.ic_history, t(R.string.debloat_history_empty))
    sessions.forEach { session ->
        val packages = session.packages.lines().filter { it.isNotBlank() }
        PilotCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(dateTime(session.time), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                if (session.reverted) Tag(t(R.string.reverted))
            }
            Text(plural(R.plurals.packages, packages.size) + if (session.failures > 0) " · " + t(R.string.failures, session.failures) else "", color = PilotColors.onSurfaceVariant)
            Text(packages.joinToString("\n"), Modifier.padding(top = 8.dp), style = Mono)
        }
    }
}
