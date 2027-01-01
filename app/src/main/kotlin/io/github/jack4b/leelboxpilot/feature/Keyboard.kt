package io.github.jack4b.leelboxpilot.feature

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.toClipEntry
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.jack4b.leelboxpilot.R
import io.github.jack4b.leelboxpilot.data.HelperState
import io.github.jack4b.leelboxpilot.data.TextStatus
import io.github.jack4b.leelboxpilot.design.*
import io.github.jack4b.leelboxpilot.tools.Keys
import io.github.jack4b.leelboxpilot.ui.*
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.BreakIterator
import io.github.jack4b.leelboxpilot.design.R as Icons

/**
 * Pole na telefonie jest odbiciem pola na TV: autokorekta, dyktowanie, pisanie przesuwaniem i wklejanie działają,
 * bo na TV trafia różnica między kolejnymi wersjami tekstu, a nie pojedyncze klawisze.
 */
@Composable
fun KeyboardPanel(typed: String?, onTypedConsumed: () -> Unit, enabled: Boolean) {
    val graph = LocalGraph.current
    val input = graph.input
    val helper by graph.link.helper.collectAsStateWithLifecycle()
    val status by input.textStatus.collectAsStateWithLifecycle()
    val settings by graph.appSettings.collectAsStateWithLifecycle()
    val clipboard = LocalClipboard.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val focus = remember { FocusRequester() }
    var value by rememberSaveable(stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue()) }
    var live by rememberSaveable { mutableStateOf(true) }
    var secret by rememberSaveable { mutableStateOf(false) }
    var showHelper by remember { mutableStateOf(false) }
    var erasing by remember { mutableStateOf<Job?>(null) }

    fun change(next: TextFieldValue) {
        val changed = next.text != value.text
        value = next
        if (live && changed) input.setText(next.text)
    }
    // Zaczynamy na nowo, gdy kursor na TV mógł zmienić pole.
    fun forget() {
        value = TextFieldValue()
        input.newField()
    }
    fun insert(text: String) {
        val at = value.selection
        change(TextFieldValue(value.text.replaceRange(at.min, at.max, text), TextRange(at.min + text.length)))
    }
    // Najpierw to, co wpisaliśmy z telefonu, potem tekst, który był na TV wcześniej.
    fun eraseOne() {
        if (value.text.isEmpty()) return input.click(Keys.DELETE)
        val end = BreakIterator.getCharacterInstance().run { setText(value.text); preceding(value.text.length).coerceAtLeast(0) }
        change(TextFieldValue(value.text.substring(0, end), TextRange(end)))
    }
    fun submit() {
        if (!live && value.text.isNotEmpty()) input.paste(value.text)
        input.click(Keys.ENTER)
        forget()
    }

    LaunchedEffect(Unit) {
        input.newField()
        if (live && value.text.isNotEmpty()) value = TextFieldValue()
        delay(150)
        runCatching { focus.requestFocus() }
    }
    LaunchedEffect(typed, enabled) {
        if (typed != null && enabled) {
            insert(typed)
            onTypedConsumed()
        }
    }

    val dictate = rememberSpeechLauncher { spoken ->
        val at = value.selection
        val needsSpace = at.min == at.max && at.min > 0 && !value.text[at.min - 1].isWhitespace()
        insert(if (needsSpace) " $spoken" else spoken)
    }

    OutlinedTextField(
        value, ::change, Modifier.fillMaxWidth().focusRequester(focus),
        enabled = enabled,
        placeholder = { Text(t(if (live) R.string.type_here_live else R.string.type_here)) },
        minLines = if (secret) 1 else 2, maxLines = if (secret) 1 else 5, singleLine = secret,
        shape = RoundedCornerShape(24.dp),
        textStyle = MaterialTheme.typography.titleLarge,
        visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
        keyboardOptions = KeyboardOptions(keyboardType = if (secret) KeyboardType.Password else KeyboardType.Text, imeAction = ImeAction.Send),
        keyboardActions = KeyboardActions(onSend = { submit() }),
        trailingIcon = {
            Row(Modifier.padding(end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                if (value.text.isNotEmpty()) IconAction(Icons.drawable.ic_close, t(R.string.clear_text), { change(TextFieldValue()) })
                if (!secret) IconAction(Icons.drawable.ic_mic, t(R.string.voice_dictate), dictate, enabled = enabled, tint = PilotColors.primary)
            }
        },
        supportingText = { StatusLine(status, live) },
    )

    if (status == TextStatus.SIMPLIFIED && settings?.helperAllowed != true) {
        Banner(t(R.string.simplified_title), text = t(R.string.simplified_text), tone = Tone.WARNING, actions = { PillButton(t(R.string.helper_see), { showHelper = true }, primary = true) })
    }

    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        RemoteKey(Icons.drawable.ic_content_paste, t(R.string.paste), {
            scope.launch {
                val text = clipboard.getClipEntry()?.clipData?.let { if (it.itemCount > 0) it.getItemAt(0).coerceToText(context)?.toString() else null }
                if (text.isNullOrEmpty()) graph.message(R.string.clipboard_empty) else insert(text)
            }
        }, {}, Modifier.weight(1.4f).height(60.dp), enabled, PilotColors.primaryContainer, PilotColors.onPrimaryContainer, t(R.string.paste))
        RemoteKey(Icons.drawable.ic_backspace, t(R.string.backspace), {
            erasing?.cancel()
            erasing = scope.launch {
                eraseOne()
                delay(420)
                while (true) {
                    eraseOne()
                    delay(70)
                }
            }
        }, { erasing?.cancel() }, Modifier.weight(1f).height(60.dp), enabled)
        RemoteKey(Icons.drawable.ic_keyboard_return, t(R.string.confirm_text), ::submit, {}, Modifier.weight(1f).height(60.dp), enabled, PilotColors.primary, PilotColors.onPrimary)
    }

    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        SwitchRow(t(R.string.live_typing), live, { live = it; forget() }, subtitle = t(R.string.live_typing_text), shape = groupShape(0, 2))
        SwitchRow(t(R.string.hide_text), secret, { secret = it }, subtitle = t(R.string.hide_text_text), shape = groupShape(1, 2))
    }

    SectionTitle(t(R.string.move_between_fields))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(
            Triple(Icons.drawable.ic_keyboard_arrow_left, R.string.key_left, Keys.LEFT), Triple(Icons.drawable.ic_keyboard_arrow_up, R.string.key_up, Keys.UP),
            Triple(Icons.drawable.ic_check, R.string.key_ok, Keys.OK), Triple(Icons.drawable.ic_keyboard_arrow_down, R.string.key_down, Keys.DOWN),
            Triple(Icons.drawable.ic_keyboard_arrow_right, R.string.key_right, Keys.RIGHT),
        ).forEach { (icon, label, code) ->
            RemoteKey(icon, t(label), { forget(); input.press(code) }, { input.release(code) }, Modifier.weight(1f).height(56.dp), enabled)
        }
    }

    SectionTitle(t(R.string.clipboard))
    val ready = (helper as? HelperState.Ready)?.helper
    if (ready != null) {
        ButtonRow(Modifier.fillMaxWidth()) {
            PillButton(t(R.string.clipboard_from_tv), {
                graph.launch {
                    val text = ready.clipboard()
                    if (text.isEmpty()) graph.message(R.string.clipboard_tv_empty) else {
                        clipboard.setClipEntry(clip("TV", text).toClipEntry())
                        graph.message(R.string.clipboard_copied)
                    }
                }
            }, Modifier.weight(1f), Icons.drawable.ic_download, enabled)
            PillButton(t(R.string.clipboard_to_tv), {
                scope.launch {
                    val text = clipboard.getClipEntry()?.clipData?.let { if (it.itemCount > 0) it.getItemAt(0).coerceToText(context)?.toString() else null }
                    if (text.isNullOrEmpty()) graph.message(R.string.clipboard_empty)
                    else graph.launch { ready.setClipboard(text); graph.message(R.string.clipboard_sent) }
                }
            }, Modifier.weight(1f), Icons.drawable.ic_upload, enabled)
        }
    } else {
        PilotCard {
            Text(t(R.string.clipboard_needs_helper), style = MaterialTheme.typography.bodyMedium)
            if (settings?.helperAllowed != true) PillButton(t(R.string.helper_see), { showHelper = true }, Modifier.padding(top = 12.dp))
        }
    }
    if (showHelper) HelperSheet { showHelper = false }
}

@Composable
private fun StatusLine(status: TextStatus, live: Boolean) {
    val (icon, text) = when (status) {
        TextStatus.IDLE -> Icons.drawable.ic_keyboard to (if (live) R.string.text_idle_live else R.string.text_idle)
        TextStatus.SENDING -> Icons.drawable.ic_sync to R.string.text_sending
        TextStatus.SYNCED -> Icons.drawable.ic_check to R.string.text_synced
        TextStatus.SIMPLIFIED -> Icons.drawable.ic_info to R.string.text_simplified
        TextStatus.FAILED -> Icons.drawable.ic_error to R.string.text_failed
    }
    Row(Modifier.padding(top = 4.dp).heightIn(min = 24.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
        PilotIcon(icon, null, Modifier.size(16.dp))
        Text(t(text))
    }
}
