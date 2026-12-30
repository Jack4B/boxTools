package io.github.jack4b.leelboxpilot.feature

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.jack4b.leelboxpilot.MacroRun
import io.github.jack4b.leelboxpilot.R
import io.github.jack4b.leelboxpilot.SavedMacro
import io.github.jack4b.leelboxpilot.design.*
import io.github.jack4b.leelboxpilot.system.updateWidgets
import io.github.jack4b.leelboxpilot.tools.Keys
import io.github.jack4b.leelboxpilot.tools.Macro
import io.github.jack4b.leelboxpilot.tools.MacroEvent
import io.github.jack4b.leelboxpilot.tools.MacroStep
import io.github.jack4b.leelboxpilot.ui.*
import kotlinx.coroutines.flow.first
import io.github.jack4b.leelboxpilot.design.R as Icons

@Composable
fun MacroStep.title(): String {
    val graph = LocalGraph.current
    return when (this) {
        is MacroStep.Run -> when {
            command == Macro.FREE_MEMORY -> t(R.string.step_free_memory)
            command.startsWith(SCREEN_TIMEOUT) -> command.removePrefix(SCREEN_TIMEOUT).toLongOrNull()?.let { t(R.string.step_screen_timeout, it / 60_000) } ?: t(R.string.step_shell)
            else -> t(R.string.step_shell)
        }
        is MacroStep.Key -> t(if (hold) R.string.step_key_hold else R.string.step_key, MACRO_KEYS.firstOrNull { it.first == code }?.let { t(it.second) } ?: code.toString())
        is MacroStep.Launch -> if (packageName.isEmpty()) t(R.string.step_launch_choose) else t(R.string.step_launch, graph.labels.name(packageName))
        is MacroStep.Stop -> t(R.string.step_stop, graph.labels.name(packageName))
        is MacroStep.Wait -> t(R.string.step_wait, (millis / 1000f).let { if (it % 1f == 0f) it.toInt().toString() else it.toString() })
        MacroStep.ClearCache -> t(R.string.step_cache)
        MacroStep.ClearLog -> t(R.string.step_log)
        is MacroStep.Redeploy -> t(R.string.step_redeploy)
        MacroStep.NetworkCheck -> t(R.string.step_network)
        is MacroStep.Require -> t(if (negate) R.string.step_require_not else R.string.step_require, contains)
    }
}

private const val SCREEN_TIMEOUT = "settings put system screen_off_timeout "

@Composable
fun MacrosScreen(navigator: Navigator) {
    val graph = LocalGraph.current
    val macros by remember { graph.macros.macros }.collectAsStateWithLifecycle(null)
    val link = rememberLink()
    var installing by remember { mutableStateOf(false) }
    var creating by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize()) {
        ScreenHeader(t(R.string.tool_macros), onBack = navigator::back, backLabel = t(R.string.key_back)) {
            IconAction(Icons.drawable.ic_add, t(R.string.new_macro), { creating = true })
        }
        ScreenList(spacing = 3.dp) {
            if (link == null) item { OfflineBanner({ navigator.open(Route.Connect) }, Modifier.padding(bottom = 9.dp)) }
            val list = macros
            if (list == null) item { SkeletonRows(3) } else {
                itemsIndexed(list, { _, m -> m.id }) { index, saved ->
                    ListRow(
                        saved.macro.name, subtitle = saved.macro.steps.map { it.title() }.joinToString(" → "), subtitleLines = 3, shape = groupShape(index, list.size),
                        onClick = { navigator.open(Route.MacroEditor(saved.id)) }, leading = { IconTile(macroIcon(saved.macro.icon)) },
                        trailing = { IconAction(Icons.drawable.ic_play_arrow, t(R.string.run_macro, saved.macro.name), { graph.macroRequests.tryEmit(saved.id) }, enabled = link != null) },
                    )
                }
                item { PillButton(t(R.string.new_macro), { creating = true }, Modifier.fillMaxWidth().padding(vertical = 9.dp), Icons.drawable.ic_add, primary = true) }
                item {
                    ListRow(
                        t(R.string.bulk_install), subtitle = t(R.string.bulk_install_text), leading = { IconTile(Icons.drawable.ic_android) },
                        onClick = { graph.installer.setOptions(graph.installer.queue.value.options.copy(grantPermissions = true)); installing = true }, trailing = { PilotIcon(Icons.drawable.ic_chevron_right, null) },
                    )
                }
                item { Text(t(R.string.macros_hint), Modifier.padding(8.dp, 12.dp), style = MaterialTheme.typography.bodyMedium, color = PilotColors.onSurfaceVariant) }
            }
        }
    }
    if (creating) MacroWizard(navigator) { creating = false }
    if (installing) InstallSheet({ installing = false; graph.installer.clear() }) { installing = false; navigator.open(Route.Qa(it)) }
}

@Composable
fun MacroEditorScreen(id: Long, onBack: () -> Unit) {
    val graph = LocalGraph.current
    val untitled = t(R.string.new_macro)
    var original by remember { mutableStateOf<SavedMacro?>(null) }
    var draft by remember { mutableStateOf<SavedMacro?>(null) }
    var editing by remember { mutableStateOf<Pair<Int, MacroStep>?>(null) }
    var adding by remember { mutableStateOf(false) }
    var leaving by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    val recorded by graph.macros.draft.collectAsStateWithLifecycle()
    LaunchedEffect(id, if (id == 0L) recorded else null) {
        original = if (id == 0L) SavedMacro(0, Macro(untitled, emptyList()), true) else graph.macros.macros.first().firstOrNull { it.id == id }
        draft = recorded?.takeIf { id == 0L }?.let { SavedMacro(0, it, true) } ?: original
        if (original == null) onBack()
    }
    val current = draft ?: return
    val macro = current.macro
    val changed = current != original
    BackHandler(changed) { leaving = true }
    fun steps(value: List<MacroStep>) { draft = current.copy(macro = macro.copy(steps = value)) }

    Column(Modifier.fillMaxSize()) {
        ScreenHeader(t(if (id == 0L) R.string.new_macro else R.string.edit_macro), onBack = { if (changed) leaving = true else onBack() }, backLabel = t(R.string.key_back)) {
            if (id != 0L) IconAction(Icons.drawable.ic_delete, t(R.string.delete), { deleting = true })
        }
        ScreenList(Modifier.weight(1f), spacing = 3.dp) {
            item { Field(macro.name, { draft = current.copy(macro = macro.copy(name = it.take(40))) }, t(R.string.name), Modifier.fillMaxWidth()) }
            item {
                Row(Modifier.horizontalScroll(rememberScrollState()).padding(vertical = 9.dp), Arrangement.spacedBy(8.dp)) {
                    MACRO_ICONS.forEach { (name, icon) -> FilterChip(macro.icon == name, { draft = current.copy(macro = macro.copy(icon = name)) }, { PilotIcon(icon, name) }) }
                }
            }
            item { SwitchRow(t(R.string.on_dashboard), current.onDashboard, { draft = current.copy(onDashboard = it) }, subtitle = t(R.string.on_dashboard_text)) }
            item { SectionTitle(t(R.string.steps)) }
            if (macro.steps.isEmpty()) item { Placeholder(Icons.drawable.ic_bolt, t(R.string.no_steps), text = t(R.string.no_steps_text)) }
            itemsIndexed(macro.steps) { index, step ->
                ListRow(
                    "${index + 1}. ${step.title()}", subtitle = step.preview, subtitleMono = true, shape = groupShape(index, macro.steps.size), onClick = { editing = index to step },
                    trailing = {
                        IconAction(Icons.drawable.ic_keyboard_arrow_up, t(R.string.move_up), { steps(macro.steps.toMutableList().apply { add(index - 1, removeAt(index)) }) }, enabled = index > 0)
                        IconAction(Icons.drawable.ic_keyboard_arrow_down, t(R.string.move_down), { steps(macro.steps.toMutableList().apply { add(index + 1, removeAt(index)) }) }, enabled = index < macro.steps.lastIndex)
                    },
                )
            }
            item { PillButton(t(R.string.add_step), { adding = true }, Modifier.fillMaxWidth().padding(top = 9.dp), Icons.drawable.ic_add) }
        }
        PillButton(t(R.string.save), {
            graph.launch {
                graph.macros.save(current)
                updateWidgets(graph.app)
            }
            onBack()
        }, Modifier.fillMaxWidth().padding(16.dp, 8.dp, 16.dp, 12.dp), primary = true, enabled = changed && macro.name.isNotBlank() && macro.steps.isNotEmpty())
    }

    if (adding) StepPicker({ adding = false }) { step ->
        adding = false
        if (step.hasOptions) editing = -1 to step else steps(macro.steps + step)
    }
    editing?.let { (index, step) ->
        StepSheet(step, isNew = index < 0, onSave = { value -> steps(if (index < 0) macro.steps + value else macro.steps.toMutableList().apply { set(index, value) }); editing = null }, onDelete = { steps(macro.steps.filterIndexed { i, _ -> i != index }); editing = null }) { editing = null }
    }
    if (leaving) ConfirmDialog(t(R.string.unsaved_title), t(R.string.unsaved_macro_text), t(R.string.discard), t(R.string.keep_editing), onBack, { leaving = false }, danger = true)
    if (deleting) ConfirmDialog(t(R.string.delete_macro), macro.name, t(R.string.delete), t(R.string.cancel), {
        graph.launch {
            graph.macros.delete(current)
            updateWidgets(graph.app)
        }
        onBack()
    }, { deleting = false }, danger = true)
}

private val MacroStep.hasOptions get() = this !is MacroStep.ClearCache && this !is MacroStep.ClearLog && this !is MacroStep.NetworkCheck

@Composable
private fun StepPicker(onDismiss: () -> Unit, onPick: (MacroStep) -> Unit) = PilotSheet(onDismiss, t(R.string.add_step)) {
    val choices = listOf(
        Triple(Icons.drawable.ic_play_arrow, R.string.add_launch, MacroStep.Launch("")), Triple(Icons.drawable.ic_stop, R.string.add_stop, MacroStep.Stop("")),
        Triple(Icons.drawable.ic_gamepad, R.string.add_key, MacroStep.Key(0)), Triple(Icons.drawable.ic_schedule, R.string.add_wait, MacroStep.Wait(2_000)),
        Triple(Icons.drawable.ic_cleaning_services, R.string.step_cache, MacroStep.ClearCache), Triple(Icons.drawable.ic_replay, R.string.step_redeploy, MacroStep.Redeploy()),
        Triple(Icons.drawable.ic_bug_report, R.string.step_log, MacroStep.ClearLog), Triple(Icons.drawable.ic_lan, R.string.step_network, MacroStep.NetworkCheck),
        Triple(Icons.drawable.ic_checklist, R.string.add_require, MacroStep.Require("", "")), Triple(Icons.drawable.ic_terminal, R.string.step_shell, MacroStep.Run("")),
    )
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        choices.forEachIndexed { index, (icon, label, step) -> ListRow(t(label), shape = groupShape(index, choices.size), leading = { IconTile(icon) }, onClick = { onPick(step) }) }
    }
}

@Composable
private fun StepSheet(initial: MacroStep, isNew: Boolean, onSave: (MacroStep) -> Unit, onDelete: () -> Unit, onDismiss: () -> Unit) = PilotSheet(onDismiss, t(R.string.step)) {
    val graph = LocalGraph.current
    var step by remember { mutableStateOf(initial) }
    var picking by remember { mutableStateOf(false) }
    var seconds by remember { mutableStateOf(((initial as? MacroStep.Wait)?.millis ?: 0).let { (it / 1000).toString() }) }
    val valid = when (val s = step) {
        is MacroStep.Launch -> s.packageName.isNotEmpty()
        is MacroStep.Stop -> s.packageName.isNotEmpty()
        is MacroStep.Key -> s.code in 1..999
        is MacroStep.Run -> s.command.isNotBlank()
        is MacroStep.Require -> s.command.isNotBlank() && s.contains.isNotEmpty()
        is MacroStep.Wait -> s.millis in 1..600_000
        else -> true
    }
    when (val s = step) {
        is MacroStep.Launch, is MacroStep.Stop -> {
            val name = (s as? MacroStep.Launch)?.packageName ?: (s as MacroStep.Stop).packageName
            ListRow(if (name.isEmpty()) t(R.string.choose_app) else graph.labels.name(name), subtitle = name.ifEmpty { null }, subtitleMono = true, onClick = { picking = true }, leading = { IconTile(Icons.drawable.ic_android) }, trailing = { PilotIcon(Icons.drawable.ic_chevron_right, null) })
        }
        is MacroStep.Key -> {
            Field(if (s.code == 0) "" else s.code.toString(), { step = s.copy(code = it.filter(Char::isDigit).take(3).toIntOrNull() ?: 0) }, t(R.string.key_code_label), Modifier.fillMaxWidth(), keyboard = KeyboardType.Number)
            SwitchRow(t(R.string.key_hold), s.hold, { step = s.copy(hold = it) }, enabled = s.code != Keys.POWER)
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                MACRO_KEYS.forEachIndexed { index, (code, label) -> ListRow(t(label), shape = groupShape(index, MACRO_KEYS.size), selected = s.code == code, onClick = { step = MacroStep.Key(code, s.hold && code != Keys.POWER) }) }
            }
        }
        is MacroStep.Wait -> Field(seconds, { v -> seconds = v.filter(Char::isDigit).take(3); step = MacroStep.Wait((seconds.toLongOrNull() ?: 0) * 1000) }, t(R.string.seconds), Modifier.fillMaxWidth(), keyboard = KeyboardType.Number)
        is MacroStep.Run -> {
            Field(s.command, { step = s.copy(command = it) }, t(R.string.shell_command), Modifier.fillMaxWidth(), mono = true, singleLine = false)
            SwitchRow(t(R.string.step_modifies), s.modifies, { step = s.copy(modifies = it) }, subtitle = t(R.string.step_modifies_text))
        }
        is MacroStep.Require -> {
            Text(t(R.string.require_text), style = MaterialTheme.typography.bodyMedium)
            Field(s.command, { step = s.copy(command = it) }, t(R.string.shell_command), Modifier.fillMaxWidth(), mono = true)
            Field(s.contains, { step = s.copy(contains = it) }, t(R.string.output_contains), Modifier.fillMaxWidth(), mono = true)
            SwitchRow(t(R.string.negate), s.negate, { step = s.copy(negate = it) })
        }
        is MacroStep.Redeploy -> SwitchRow(t(R.string.option_grant), s.grantPermissions, { step = MacroStep.Redeploy(it) }, subtitle = t(R.string.option_grant_text))
        MacroStep.ClearCache, MacroStep.ClearLog, MacroStep.NetworkCheck -> Text(s.title())
    }
    ButtonRow(Modifier.fillMaxWidth()) {
        if (!isNew) PillButton(t(R.string.delete), onDelete, Modifier.weight(1f), danger = true)
        PillButton(t(R.string.done), { onSave(step) }, Modifier.weight(1f), primary = true, enabled = valid)
    }
    if (picking) AppPicker({ picking = false }, includeSystem = true) { p -> step = if (step is MacroStep.Stop) MacroStep.Stop(p) else MacroStep.Launch(p) }
}

/** Podgląd przed uruchomieniem i wyniki krok po kroku. Wspólne dla pulpitu, widżetu i ekranu makr. */
@Composable
fun MacroSheets(requestId: Long?, onConsumed: () -> Unit) {
    val graph = LocalGraph.current
    val run by graph.macros.run.collectAsStateWithLifecycle()
    var confirm by remember { mutableStateOf<SavedMacro?>(null) }
    var choosing by remember { mutableStateOf<Pair<SavedMacro, Int>?>(null) }
    fun proceed(saved: SavedMacro) {
        val missing = saved.macro.appToChoose
        when {
            missing >= 0 -> choosing = saved to missing
            saved.macro.needsConfirmation -> confirm = saved
            else -> graph.macros.start(saved.macro)
        }
    }
    LaunchedEffect(requestId) {
        if (requestId == null) return@LaunchedEffect
        val macro = graph.macros.macros.first().firstOrNull { it.id == requestId }
        onConsumed()
        when {
            macro == null -> graph.message(R.string.macro_missing)
            // Z widżetu można trafić tu, zanim telefon zdąży się połączyć.
            !graph.ensureLink() -> graph.message(R.string.error_no_link)
            else -> proceed(macro)
        }
    }
    confirm?.let { saved ->
        val macro = saved.macro
        PilotSheet({ confirm = null }, macro.name) {
            Text(t(R.string.macro_preview), style = MaterialTheme.typography.bodyMedium)
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                macro.steps.forEachIndexed { index, step ->
                    ListRow("${index + 1}. ${step.title()}", subtitle = step.preview, subtitleMono = true, subtitleLines = 3, shape = groupShape(index, macro.steps.size), trailing = {
                        if (step is MacroStep.Launch) PillButton(t(R.string.change_app), { choosing = saved to index })
                        if (step.modifies) Tag(t(R.string.modifies), container = PilotColors.tertiaryContainer, content = PilotColors.onTertiaryContainer)
                    })
                }
            }
            PillButton(t(R.string.run), { confirm = null; graph.macros.start(macro) }, Modifier.fillMaxWidth(), Icons.drawable.ic_play_arrow, primary = true)
        }
    }
    choosing?.let { (saved, step) ->
        AppPicker({ choosing = null }) { picked ->
            val changed = saved.copy(macro = saved.macro.withApp(step, picked))
            graph.launch { graph.macros.save(changed) }
            choosing = null
            proceed(changed)
        }
    }
    run?.let { RunSheet(it, graph.macros::stop, graph.macros::dismiss) }
}

@Composable
private fun RunSheet(run: MacroRun, onStop: () -> Unit, onDismiss: () -> Unit) = PilotSheet(onDismiss, run.macro.name) {
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        run.macro.steps.forEachIndexed { index, step ->
            val result = run.result(index)
            ListRow(
                step.title(), subtitle = when (result) { is MacroEvent.Finished -> result.output.ifBlank { null }; is MacroEvent.Failed -> result.message; else -> null }, subtitleLines = 6, shape = groupShape(index, run.macro.steps.size),
                leading = {
                    Box(Modifier.size(28.dp), Alignment.Center) {
                        when (result) {
                            is MacroEvent.Started -> if (run.isRunning) CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 3.dp) else PilotIcon(Icons.drawable.ic_stop, t(R.string.stopped))
                            is MacroEvent.Finished -> PilotIcon(Icons.drawable.ic_check, t(R.string.done), tint = PilotColors.primary)
                            is MacroEvent.Failed -> PilotIcon(Icons.drawable.ic_error, t(R.string.failed), tint = PilotColors.error)
                            null -> Text((index + 1).toString(), color = PilotColors.onSurfaceVariant)
                        }
                    }
                },
            )
        }
    }
    if (run.failure != null) Text(t(R.string.macro_stopped), color = PilotColors.error)
    if (run.isRunning) PillButton(t(R.string.stop), onStop, Modifier.fillMaxWidth(), Icons.drawable.ic_stop, danger = true)
    else PillButton(t(R.string.done), onDismiss, Modifier.fillMaxWidth(), primary = true)
}
