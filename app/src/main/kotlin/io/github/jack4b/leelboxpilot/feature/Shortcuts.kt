package io.github.jack4b.leelboxpilot.feature

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.jack4b.leelboxpilot.AppGraph
import io.github.jack4b.leelboxpilot.R
import io.github.jack4b.leelboxpilot.data.RemoteShortcut
import io.github.jack4b.leelboxpilot.data.ShortcutType
import io.github.jack4b.leelboxpilot.design.*
import io.github.jack4b.leelboxpilot.tools.AppCatalog
import io.github.jack4b.leelboxpilot.tools.AppCommands
import io.github.jack4b.leelboxpilot.tools.InstalledApp
import io.github.jack4b.leelboxpilot.tools.Keys
import io.github.jack4b.leelboxpilot.tools.Shell
import io.github.jack4b.leelboxpilot.ui.*
import io.github.jack4b.leelboxpilot.design.R as Icons

val ShortcutType.icon: Int
    get() = when (this) {
        ShortcutType.APP -> Icons.drawable.ic_play_arrow
        ShortcutType.KEY -> Icons.drawable.ic_gamepad
        ShortcutType.SHELL -> Icons.drawable.ic_terminal
        ShortcutType.INTENT -> Icons.drawable.ic_open_in_new
    }

fun shortcutCommand(shortcut: RemoteShortcut): String = when (shortcut.type) {
    ShortcutType.APP -> AppCommands.launch(shortcut.value)
    ShortcutType.KEY -> Keys.command(shortcut.value.toInt())
    ShortcutType.SHELL -> shortcut.value
    ShortcutType.INTENT ->
        if (':' in shortcut.value) "am start -a android.intent.action.VIEW -d ${Shell.quote(shortcut.value)}"
        else "am start -a ${Shell.quote(shortcut.value)}"
}

suspend fun AppGraph.runShortcut(shortcut: RemoteShortcut) {
    when {
        shortcut.type == ShortcutType.KEY -> input.click(shortcut.value.toInt())
        // ADB mówi, czy się udało. Przez Wi-Fi TV nie odpowiada, więc ta droga zostaje na wypadek braku ADB.
        shortcut.type == ShortcutType.INTENT && link.link == null && ':' in shortcut.value -> {
            if (!openOnTv(shortcut.value)) requireLink()
        }
        else -> run(shortcutCommand(shortcut)).trim().takeIf { shortcut.type == ShortcutType.SHELL && it.isNotEmpty() }?.let { message(R.string.shortcut_output, it.take(200)) }
    }
}

val KEY_CHOICES: List<Pair<Int, Int>> = listOf(
    Keys.HDMI_1 to R.string.key_hdmi_1, Keys.HDMI_2 to R.string.key_hdmi_2, Keys.HDMI_3 to R.string.key_hdmi_3, Keys.HDMI_4 to R.string.key_hdmi_4,
    Keys.INPUT_SOURCE to R.string.key_input, Keys.SETTINGS to R.string.key_settings, Keys.APP_SWITCH to R.string.key_apps, Keys.SEARCH to R.string.key_search,
    Keys.SLEEP to R.string.key_sleep, Keys.WAKEUP to R.string.key_wake, Keys.CHANNEL_UP to R.string.key_channel_up, Keys.CHANNEL_DOWN to R.string.key_channel_down,
    Keys.LAST_CHANNEL to R.string.key_last_channel, Keys.GUIDE to R.string.key_guide, Keys.CAPTIONS to R.string.key_captions, Keys.AUDIO_TRACK to R.string.key_audio_track,
    Keys.INFO to R.string.key_info, Keys.PLAY_PAUSE to R.string.key_play, Keys.MUTE to R.string.key_mute,
)

/** Klawisze pilota, które mają własne przyciski, a w makrze są osobnym krokiem. */
val MACRO_KEYS: List<Pair<Int, Int>> = listOf(
    Keys.OK to R.string.key_ok, Keys.BACK to R.string.key_back, Keys.HOME to R.string.key_home, Keys.MENU to R.string.key_menu,
    Keys.UP to R.string.key_up, Keys.DOWN to R.string.key_down, Keys.LEFT to R.string.key_left, Keys.RIGHT to R.string.key_right,
    Keys.VOLUME_UP to R.string.key_volume_up, Keys.VOLUME_DOWN to R.string.key_volume_down, Keys.POWER to R.string.key_power,
    Keys.PREVIOUS to R.string.key_previous, Keys.NEXT to R.string.key_next, Keys.REWIND to R.string.key_rewind, Keys.FAST_FORWARD to R.string.key_forward, Keys.STOP to R.string.key_stop,
) + KEY_CHOICES

@Composable
fun ShortcutSheet(initial: RemoteShortcut, onDismiss: () -> Unit) = PilotSheet(onDismiss, t(if (initial.id == 0L) R.string.add_shortcut else R.string.edit_shortcut)) {
    val graph = LocalGraph.current
    var label by remember { mutableStateOf(initial.label) }
    var type by remember { mutableStateOf(initial.type) }
    var value by remember { mutableStateOf(initial.value) }
    var picking by remember { mutableStateOf(false) }
    val names by graph.labels.names.collectAsStateWithLifecycle()
    Segments(
        listOf(ShortcutType.APP to t(R.string.shortcut_app), ShortcutType.KEY to t(R.string.shortcut_key), ShortcutType.SHELL to t(R.string.shortcut_shell), ShortcutType.INTENT to t(R.string.shortcut_link)),
        type, { if (it != type) { type = it; value = "" } },
    )
    when (type) {
        ShortcutType.APP, ShortcutType.KEY -> {
            val shown = when {
                value.isEmpty() -> t(if (type == ShortcutType.APP) R.string.choose_app else R.string.choose_key)
                type == ShortcutType.APP -> graph.labels.name(value, names)
                else -> KEY_CHOICES.firstOrNull { it.first.toString() == value }?.let { t(it.second) } ?: t(R.string.key_code, value)
            }
            ListRow(shown, onClick = { picking = true }, leading = { IconTile(type.icon) }, trailing = { PilotIcon(Icons.drawable.ic_chevron_right, null) })
            if (type == ShortcutType.KEY) Field(value, { value = it.filter(Char::isDigit).take(3) }, t(R.string.key_code_label), Modifier.fillMaxWidth(), keyboard = KeyboardType.Number)
        }
        ShortcutType.SHELL -> Field(value, { value = it }, t(R.string.shell_command), Modifier.fillMaxWidth(), "input keyevent 223", mono = true)
        ShortcutType.INTENT -> {
            Field(value, { value = it.trim() }, t(R.string.link_or_action), Modifier.fillMaxWidth(), "https://youtu.be/…", KeyboardType.Uri, mono = true)
            Text(t(R.string.link_or_action_help), style = MaterialTheme.typography.bodySmall, color = PilotColors.onSurfaceVariant)
        }
    }
    Field(label, { label = it.take(24) }, t(R.string.name), Modifier.fillMaxWidth())
    val valid = value.isNotBlank() && label.isNotBlank() && (type != ShortcutType.KEY || value.toIntOrNull() in 1..999)
    ButtonRow(Modifier.fillMaxWidth()) {
        if (initial.id != 0L) PillButton(t(R.string.delete), { graph.launch { graph.database.tools().deleteShortcut(initial) }; onDismiss() }, Modifier.weight(1f), danger = true)
        PillButton(t(R.string.save), {
            graph.launch { graph.database.tools().saveShortcut(initial.copy(label = label.trim(), type = type, value = value)) }
            onDismiss()
        }, Modifier.weight(1f), primary = true, enabled = valid)
    }
    if (picking) {
        if (type == ShortcutType.APP) AppPicker({ picking = false }) { app -> value = app; if (label.isBlank()) label = graph.labels.name(app, names).take(24) }
        else PilotSheet({ picking = false }, t(R.string.choose_key)) {
            KEY_CHOICES.forEachIndexed { index, (code, name) ->
                val text = t(name)
                ListRow(text, shape = groupShape(index, KEY_CHOICES.size), onClick = { value = code.toString(); if (label.isBlank()) label = text.take(24); picking = false })
            }
        }
    }
}

/** Wybór aplikacji z TV, wspólny dla skrótów, makr i logcata. */
@Composable
fun AppPicker(onDismiss: () -> Unit, includeSystem: Boolean = false, onPick: (String) -> Unit) = PilotSheet(onDismiss, t(R.string.choose_app)) {
    val graph = LocalGraph.current
    val names by graph.labels.names.collectAsStateWithLifecycle()
    val link = rememberLink()
    var query by remember { mutableStateOf("") }
    val apps by produceState<List<InstalledApp>?>(null, link) { value = runCatching { link?.let { AppCatalog.list(it.connection) } }.getOrNull() ?: emptyList() }
    Field(query, { query = it }, t(R.string.search), Modifier.fillMaxWidth())
    val list = apps
    if (list == null) SkeletonRows(6) else {
        val shown = list.filter { it.isInstalled && it.isEnabled && (includeSystem || !it.isSystem || it.packageName in names || query.isNotEmpty()) }
            .map { it to graph.labels.name(it.packageName, names) }
            .filter { (app, name) -> query.isBlank() || name.contains(query, true) || app.packageName.contains(query, true) }
            .sortedBy { it.second.lowercase() }.take(80)
        if (shown.isEmpty()) Placeholder(Icons.drawable.ic_apps, t(R.string.no_apps))
        shown.forEachIndexed { index, (app, name) ->
            ListRow(name, subtitle = app.packageName, subtitleMono = true, subtitleLines = 1, shape = groupShape(index, shown.size), leading = { AppIcon(app) }, onClick = { onPick(app.packageName); onDismiss() })
        }
    }
}
