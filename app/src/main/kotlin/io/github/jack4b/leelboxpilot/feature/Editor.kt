package io.github.jack4b.leelboxpilot.feature

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.jack4b.leelboxpilot.AppGraph
import io.github.jack4b.leelboxpilot.R
import io.github.jack4b.leelboxpilot.adb.sync
import io.github.jack4b.leelboxpilot.design.*
import io.github.jack4b.leelboxpilot.ui.*
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import io.github.jack4b.leelboxpilot.design.R as Icons

data class EditorState(val isLoading: Boolean = true, val error: String? = null, val isSaving: Boolean = false, val savedText: String = "")

class EditorViewModel(graph: AppGraph, private val path: String) : PilotViewModel(graph) {
    val state = MutableStateFlow(EditorState())
    val text = TextFieldState()
    private var lineEnding = "\n"

    init {
        act {
            try {
                val bytes = graph.requireLink().connection.sync { s ->
                    if (s.stat(path).size > MAX_SIZE) throw IOException(graph.app.getString(R.string.file_too_big))
                    ByteArrayOutputStream().also { s.pull(path, it) }.toByteArray()
                }
                // Zapis pliku odczytanego z błędami zniszczyłby go, więc obcego kodowania nie otwieramy.
                val decoded = Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString()
                if ("\r\n" in decoded) lineEnding = "\r\n"
                val content = decoded.replace("\r\n", "\n")
                text.edit { replace(0, length, content) }
                state.value = EditorState(isLoading = false, savedText = content)
            } catch (_: CharacterCodingException) {
                state.value = EditorState(isLoading = false, error = graph.app.getString(R.string.not_text))
            } catch (e: IOException) {
                state.value = EditorState(isLoading = false, error = e.message)
            }
        }
    }

    fun save(onSaved: () -> Unit = {}) = act {
        val content = text.text.toString()
        state.value = state.value.copy(isSaving = true)
        try {
            val bytes = content.replace("\n", lineEnding).encodeToByteArray()
            graph.requireLink().connection.sync { s ->
                val mode = s.stat(path).mode and 0x1ff
                s.push(bytes.inputStream(), path, System.currentTimeMillis() / 1000, if (mode == 0) 0x1A4 else mode)
            }
            state.value = state.value.copy(savedText = content)
            graph.message(R.string.file_saved)
            onSaved()
        } finally {
            state.value = state.value.copy(isSaving = false)
        }
    }

    companion object {
        const val MAX_SIZE = 1024 * 1024L
    }
}

@Composable
fun EditorScreen(path: String, onBack: () -> Unit) {
    val model = pilotViewModel("editor-$path") { EditorViewModel(it, path) }
    val state by model.state.collectAsStateWithLifecycle()
    val changed = !state.isLoading && state.error == null && model.text.text.toString() != state.savedText
    var leaving by remember { mutableStateOf(false) }
    BackHandler(changed) { leaving = true }
    Column(Modifier.fillMaxSize()) {
        ScreenHeader(path.substringAfterLast('/'), onBack = { if (changed) leaving = true else onBack() }, backLabel = t(R.string.key_back)) {
            IconAction(Icons.drawable.ic_save, t(R.string.save), { model.save() }, enabled = changed && !state.isSaving)
        }
        when {
            state.isLoading -> SkeletonRows(6, Modifier.padding(16.dp))
            state.error != null -> Placeholder(Icons.drawable.ic_error, t(R.string.cannot_open_file), text = state.error)
            else -> OutlinedTextField(
                model.text, Modifier.weight(1f).fillMaxWidth().padding(16.dp, 4.dp, 16.dp, 16.dp), textStyle = Mono, shape = RoundedCornerShape(20.dp),
                keyboardOptions = KeyboardOptions(autoCorrectEnabled = false),
            )
        }
    }
    if (leaving) ConfirmDialog(t(R.string.unsaved_title), t(R.string.unsaved_text), t(R.string.discard), t(R.string.keep_editing), onBack, { leaving = false }, danger = true)
}
