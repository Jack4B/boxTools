package io.github.jack4b.leelboxpilot.feature

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.CircularProgressIndicator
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
import io.github.jack4b.leelboxpilot.R
import io.github.jack4b.leelboxpilot.SavedMacro
import io.github.jack4b.leelboxpilot.design.*
import io.github.jack4b.leelboxpilot.system.updateWidgets
import io.github.jack4b.leelboxpilot.tools.Macro
import io.github.jack4b.leelboxpilot.ui.*
import io.github.jack4b.leelboxpilot.design.R as Icons

/** Trzy drogi do nowego makra: dla wybranej aplikacji, nagrane pilotem albo krok po kroku. */
@Composable
fun MacroWizard(navigator: Navigator, onDismiss: () -> Unit) {
    val graph = LocalGraph.current
    val link = rememberLink()
    var picking by remember { mutableStateOf(false) }
    var app by remember { mutableStateOf<String?>(null) }
    val chosen = app
    if (chosen != null) {
        AppMacroSheet(chosen, onDismiss)
        return
    }
    PilotSheet(onDismiss, t(R.string.new_macro)) {
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            ListRow(t(R.string.wizard_app), subtitle = t(R.string.wizard_app_text), shape = groupShape(0, 3), enabled = link != null, leading = { IconTile(Icons.drawable.ic_live_tv) }, onClick = { picking = true })
            ListRow(
                t(R.string.wizard_record), subtitle = t(R.string.wizard_record_text), subtitleLines = 5, shape = groupShape(1, 3), enabled = link != null, leading = { IconTile(Icons.drawable.ic_fiber_manual_record_fill) },
                onClick = { graph.macros.startRecording(); navigator.select(Tab.REMOTE); onDismiss() },
            )
            ListRow(t(R.string.wizard_manual), subtitle = t(R.string.wizard_manual_text), shape = groupShape(2, 3), leading = { IconTile(Icons.drawable.ic_checklist) }, onClick = { graph.macros.draft.value = null; navigator.open(Route.MacroEditor(0)); onDismiss() })
        }
        if (link == null) Text(t(R.string.wizard_needs_adb), style = MaterialTheme.typography.bodyMedium, color = PilotColors.onSurfaceVariant)
    }
    if (picking) AppPicker({ picking = false }) { app = it }
}

@Composable
private fun AppMacroSheet(packageName: String, onDismiss: () -> Unit) = PilotSheet(onDismiss, t(R.string.wizard_app)) {
    val graph = LocalGraph.current
    val names by graph.labels.names.collectAsStateWithLifecycle()
    val label = graph.labels.name(packageName, names)
    var name by remember { mutableStateOf(label) }
    var wake by remember { mutableStateOf(true) }
    var freeMemory by remember { mutableStateOf(true) }
    var restart by remember { mutableStateOf(false) }
    ListRow(t(R.string.step_launch, label), subtitle = packageName, subtitleMono = true, leading = { IconTile(Icons.drawable.ic_play_arrow) })
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        SwitchRow(t(R.string.wizard_wake), wake, { wake = it }, shape = groupShape(0, 3))
        SwitchRow(t(R.string.step_free_memory), freeMemory, { freeMemory = it }, subtitle = t(R.string.wizard_memory_text), shape = groupShape(1, 3))
        SwitchRow(t(R.string.wizard_restart), restart, { restart = it }, subtitle = t(R.string.wizard_restart_text), shape = groupShape(2, 3))
    }
    Field(name, { name = it.take(40) }, t(R.string.name), Modifier.fillMaxWidth())
    PillButton(t(R.string.create), {
        val macro = Macro.forApp(name.trim(), packageName, wake, freeMemory, restart)
        graph.launch {
            graph.macros.save(SavedMacro(0, macro, true))
            updateWidgets(graph.app)
            graph.message(R.string.macro_created, macro.name)
        }
        onDismiss()
    }, Modifier.fillMaxWidth(), primary = true, enabled = name.isNotBlank())
}

/** Trwające nagrywanie makra, widoczne na każdym ekranie nad paskiem nawigacji. */
@Composable
fun MacroRecordingBar(modifier: Modifier = Modifier) {
    val graph = LocalGraph.current
    val recording by graph.macros.recording.collectAsStateWithLifecycle()
    val current = recording ?: return
    ListRow(
        t(R.string.macro_recording), modifier, if (current.steps == 0) t(R.string.macro_recording_hint) else t(R.string.macro_recording_steps, current.steps), subtitleLines = 3,
        trailing = {
            if (current.isFinishing) CircularProgressIndicator() else {
                IconAction(Icons.drawable.ic_close, t(R.string.macro_recording_cancel), graph.macros::cancelRecording)
                PillButton(t(R.string.finish), graph.macros::finishRecording, primary = true)
            }
        },
    )
}
