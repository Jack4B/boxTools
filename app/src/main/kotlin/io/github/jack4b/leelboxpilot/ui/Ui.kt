package io.github.jack4b.leelboxpilot.ui

import android.content.ClipData
import android.content.Context
import android.text.format.DateUtils
import android.text.format.Formatter
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.jack4b.leelboxpilot.AppGraph
import io.github.jack4b.leelboxpilot.R
import io.github.jack4b.leelboxpilot.data.LinkState
import io.github.jack4b.leelboxpilot.data.TvLink
import io.github.jack4b.leelboxpilot.design.Banner
import io.github.jack4b.leelboxpilot.design.PillButton
import io.github.jack4b.leelboxpilot.design.Tone
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.io.IOException
import java.text.DateFormat
import java.util.Date

val LocalGraph = staticCompositionLocalOf<AppGraph> { error("Brak AppGraph") }

@Composable
fun t(@StringRes id: Int, vararg args: Any): String = if (args.isEmpty()) stringResource(id) else stringResource(id, *args)

@Composable
fun plural(id: Int, count: Int): String = pluralStringResource(id, count, count)

abstract class PilotViewModel(protected val graph: AppGraph) : ViewModel() {
    /** Akcja z ekranu. Błąd trafia do paska komunikatów zamiast wywracać aplikację. */
    protected fun act(block: suspend CoroutineScope.() -> Unit): Job = viewModelScope.launch {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            graph.report(e)
        }
    }

    /** Uruchamia [block] od nowa po każdym połączeniu; `null` oznacza brak połączenia. */
    protected fun onLink(block: suspend (TvLink?) -> Unit): Job = viewModelScope.launch {
        graph.link.state.map { (it as? LinkState.Connected)?.link }.distinctUntilChanged().collectLatest { link ->
            try {
                block(link)
            } catch (e: IOException) {
                // Zerwane połączenie widać już na pasku stanu.
                if (link?.connection?.isClosed == false) graph.report(e)
            }
        }
    }
}

@Composable
inline fun <reified T : ViewModel> pilotViewModel(key: String? = null, crossinline create: (AppGraph) -> T): T {
    val graph = LocalGraph.current
    return viewModel(key = key) { create(graph) }
}

@Composable
fun rememberLink(): TvLink? {
    val state by LocalGraph.current.link.state.collectAsStateWithLifecycle()
    return (state as? LinkState.Connected)?.link
}

/** Pasek „brak połączenia” z ponowieniem, wspólny dla wszystkich zakładek. */
@Composable
fun OfflineBanner(onConnect: () -> Unit, modifier: Modifier = Modifier) {
    val graph = LocalGraph.current
    val state by graph.link.state.collectAsStateWithLifecycle()
    when (val s = state) {
        is LinkState.Connected -> Unit
        is LinkState.Connecting -> Banner(t(if (s.awaitingApproval) R.string.approval_title else R.string.connecting_to, s.profile.name.ifEmpty { s.profile.host }), modifier, if (s.awaitingApproval) t(R.string.approval_text) else null)
        is LinkState.Disconnected -> Banner(
            t(R.string.state_disconnected), modifier,
            if (s.retryInMs != null) t(R.string.state_reconnecting) else s.error?.let { t(it.text) }, Tone.WARNING,
            actions = {
                if (s.retryInMs != null) PillButton(t(R.string.retry_now), graph.link::retryNow, primary = true)
                PillButton(t(R.string.connect), onConnect, primary = s.retryInMs == null)
            },
        )
    }
}

/** Lista przewijana na całą wysokość z marginesami wspólnymi dla ekranów. */
@Composable
fun ScreenList(
    modifier: Modifier = Modifier,
    state: LazyListState = rememberLazyListState(),
    spacing: Dp = 12.dp,
    bottom: Dp = 24.dp,
    content: LazyListScope.() -> Unit,
) = LazyColumn(modifier, state, PaddingValues(start = 16.dp, end = 16.dp, bottom = bottom), verticalArrangement = Arrangement.spacedBy(spacing), content = content)

@Composable
fun ButtonRow(modifier: Modifier = Modifier, content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit) =
    Row(modifier, Arrangement.spacedBy(8.dp), Alignment.CenterVertically, content)

@Composable
fun Field(
    value: String,
    onChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    placeholder: String? = null,
    keyboard: KeyboardType = KeyboardType.Text,
    ime: ImeAction = ImeAction.Done,
    onDone: (() -> Unit)? = null,
    error: String? = null,
    singleLine: Boolean = true,
    mono: Boolean = false,
    trailing: (@Composable () -> Unit)? = null,
) = OutlinedTextField(
    value, onChange, modifier,
    label = { Text(label) },
    placeholder = placeholder?.let { { Text(it) } },
    supportingText = error?.let { { Text(it) } },
    isError = error != null,
    singleLine = singleLine,
    shape = RoundedCornerShape(18.dp),
    textStyle = if (mono) io.github.jack4b.leelboxpilot.design.Mono else androidx.compose.material3.LocalTextStyle.current,
    keyboardOptions = KeyboardOptions(keyboardType = keyboard, imeAction = ime, autoCorrectEnabled = if (mono) false else null),
    keyboardActions = KeyboardActions(onAny = { onDone?.invoke() ?: defaultKeyboardAction(ime) }),
    trailingIcon = trailing,
)

fun Context.bytes(value: Long): String = Formatter.formatShortFileSize(this, value)

@Composable
fun bytes(value: Long): String = LocalContext.current.bytes(value)

@Composable
fun speed(bytesPerSecond: Long): String = t(R.string.per_second, bytes(bytesPerSecond))

/** „2 dni 4 h”, „3 h 12 min”, „5 min”. */
@Composable
fun duration(seconds: Long): String {
    val days = seconds / 86_400
    val hours = seconds % 86_400 / 3_600
    val minutes = seconds % 3_600 / 60
    return when {
        days > 0 -> t(R.string.duration_days, days, hours)
        hours > 0 -> t(R.string.duration_hours, hours, minutes)
        else -> t(R.string.duration_minutes, minutes)
    }
}

fun dateTime(time: Long): String = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(time))

fun Context.ago(time: Long): String =
    DateUtils.getRelativeTimeSpanString(time, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS, DateUtils.FORMAT_ABBREV_RELATIVE).toString()

/** Znacznik do nazw plików: 2026-12-28_074005. */
fun stamp(time: Long = System.currentTimeMillis()): String = java.text.SimpleDateFormat("yyyy-MM-dd_HHmmss", java.util.Locale.ROOT).format(Date(time))

fun clip(label: String, text: String): ClipData = ClipData.newPlainText(label, text)
