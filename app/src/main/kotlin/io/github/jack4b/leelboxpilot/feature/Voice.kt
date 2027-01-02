@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package io.github.jack4b.leelboxpilot.feature

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import io.github.jack4b.leelboxpilot.R
import io.github.jack4b.leelboxpilot.adb.shell
import io.github.jack4b.leelboxpilot.data.WifiState
import io.github.jack4b.leelboxpilot.design.Mono
import io.github.jack4b.leelboxpilot.design.PilotColors
import io.github.jack4b.leelboxpilot.design.PilotIcon
import io.github.jack4b.leelboxpilot.design.PilotSheet
import io.github.jack4b.leelboxpilot.design.PillButton
import io.github.jack4b.leelboxpilot.design.rememberTick
import io.github.jack4b.leelboxpilot.remote.VoiceSession
import io.github.jack4b.leelboxpilot.remote.WifiRemote
import io.github.jack4b.leelboxpilot.tools.Keys
import io.github.jack4b.leelboxpilot.tools.Shell
import io.github.jack4b.leelboxpilot.ui.LocalGraph
import io.github.jack4b.leelboxpilot.ui.t
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.min
import kotlin.math.sqrt
import io.github.jack4b.leelboxpilot.design.R as Icons

import androidx.compose.runtime.staticCompositionLocalOf
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.jack4b.leelboxpilot.TvPlayers
import io.github.jack4b.leelboxpilot.remote.VoiceRequest
import kotlinx.coroutines.flow.MutableStateFlow

private const val MAX_VOICE_MS = 15_000L
private const val SEARCH_SETTLE_MS = 700L

sealed interface VoiceStatus {
    data object Idle : VoiceStatus
    /** Aplikacja na TV (np. TiviMate, YouTube, Spotify) poprosiła o mikrofon, a telefon nie ma jeszcze zgody RECORD_AUDIO. */
    data class Requested(val appName: String? = null) : VoiceStatus
    data class Connecting(val appName: String? = null) : VoiceStatus
    data class Listening(
        val level: Float = 0f,
        val seconds: Int = 0,
        val appName: String? = null,
        val fromTv: Boolean = false,
    ) : VoiceStatus
}

class VoiceController(
    val statusState: State<VoiceStatus>,
    val activeState: State<Boolean>,
    val start: () -> Unit,
    val finish: () -> Unit,
    val cancel: () -> Unit,
    val acceptPermission: () -> Unit = {},
) {
    val status: VoiceStatus get() = statusState.value
    val isActive: Boolean get() = activeState.value
}

/** Wspólny kontroler głosu udostępniany na poziomie całej aplikacji (obsługuje też prośby z TiviMate / YouTube / Spotify). */
val LocalVoiceController = staticCompositionLocalOf<VoiceController?> { null }

/**
 * Znormalizowany poziom głośności (0..1) z próbek PCM 16-bit LE.
 * Służy do animacji paska poziomu w arkuszu nasłuchiwania.
 */
internal fun computeAudioLevel(pcm: ByteArray, length: Int): Float {
    val samples = length / 2
    if (samples <= 0) return 0f
    var sum = 0.0
    for (i in 0 until samples) {
        val lo = pcm[i * 2].toInt() and 0xff
        val hi = pcm[i * 2 + 1].toInt() shl 8
        val sample = (lo or hi).toShort().toDouble()
        sum += sample * sample
    }
    val rms = sqrt(sum / samples) / Short.MAX_VALUE
    return min(1f, (rms * 5.0).toFloat())
}

/** Formatuje czas nagrywania jako `0:03` bez szerokiego odstępu czcionki o stałej szerokości. */
internal fun formatVoiceTimer(seconds: Int): String {
    val clamped = seconds.coerceAtLeast(0)
    return String.format(Locale.US, "%d:%02d", clamped / 60, clamped % 60)
}

/** Systemowe rozpoznawanie mowy (bez uprawnienia RECORD_AUDIO w aplikacji). */
@Composable
fun rememberSpeechLauncher(onText: (String) -> Unit): () -> Unit {
    val graph = LocalGraph.current
    val prompt = t(R.string.voice_prompt)
    val latestOnText by rememberUpdatedState(onText)
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode != Activity.RESULT_OK) return@rememberLauncherForActivityResult
        val spoken = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.trim().orEmpty()
        if (spoken.isNotEmpty()) latestOnText(spoken)
    }
    return remember(launcher, prompt) {
        {
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_PROMPT, prompt)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            }
            try {
                launcher.launch(intent)
            } catch (_: ActivityNotFoundException) {
                graph.message(R.string.voice_unavailable)
            }
        }
    }
}

/**
 * Hybrydowe sterowanie głosowe:
 * 1. Automatyczne przyjmowanie próśb o mikrofon z aplikacji na TV (TiviMate, YouTube, SmartTube, Spotify itd.)
 *    gdy aplikacja jest na pierwszym planie — działa jak fizyczny pilot z mikrofonem.
 * 2. Ręczne wywołanie z pilota po Wi-Fi (PCM 16 kHz mono w paczkach 100 ms po lokalnym TLS).
 * 3. Fallback (BT, ADB, brak wsparcia na TV, odmowa zgody): systemowe `RecognizerIntent`, które przy otwartym polu
 *    tekstowym na TV wpisuje tekst wprost do niego, a poza tym wywołuje `GLOBAL_SEARCH` albo `Keys.SEARCH` + wpisanie.
 */
@Composable
fun rememberVoiceController(): VoiceController {
    val graph = LocalGraph.current
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val statusState = remember { mutableStateOf<VoiceStatus>(VoiceStatus.Idle) }
    val activeState = remember { derivedStateOf { statusState.value !is VoiceStatus.Idle } }
    var job by remember { mutableStateOf<Job?>(null) }
    var currentSession by remember { mutableStateOf<VoiceSession?>(null) }
    var pendingTvRequest by remember { mutableStateOf<VoiceRequest?>(null) }
    var pendingTvAppName by remember { mutableStateOf<String?>(null) }
    var stopSignal by remember { mutableStateOf<AtomicBoolean?>(null) }
    var cancelSignal by remember { mutableStateOf<AtomicBoolean?>(null) }

    var resumed by remember(lifecycleOwner) {
        mutableStateOf(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { resumed = true }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { resumed = false }

    val wifiState by graph.wifi.state.collectAsStateWithLifecycle()
    val wifiRemote = (wifiState as? WifiState.Connected)?.remote
    val emptyRequest = remember { MutableStateFlow<VoiceRequest?>(null) }
    val tvRequest by remember(wifiRemote) { wifiRemote?.voiceRequest ?: emptyRequest }.collectAsStateWithLifecycle()
    val labels by graph.labels.names.collectAsStateWithLifecycle()

    val sendSearchText: (String) -> Unit = remember(graph) {
        { text ->
            graph.launch {
                val activeField = (graph.wifi.state.value as? WifiState.Connected)?.remote?.field?.value
                // Jeśli w TiviMate, YouTube lub Spotify jest już otwarte pole tekstowe, wpisujemy wprost do niego.
                if (activeField != null) {
                    graph.input.newField()
                    graph.input.paste(text)
                    graph.input.click(Keys.ENTER)
                    return@launch
                }
                val link = graph.link.link
                // Na Android TV klawisz SEARCH otwiera nakładkę głosową bez pola tekstowego,
                // więc przy połączeniu ADB wysyłamy zapytanie wprost do globalnego wyszukiwania / Asystenta.
                val handledByAdb = link != null && runCatching {
                    val out = link.connection.shell("am start -a android.search.action.GLOBAL_SEARCH --es query ${Shell.quote(text)}")
                    val textOut = "${out.stdout}\n${out.stderr}"
                    out.isSuccess && !textOut.contains("Error:", ignoreCase = true) && !textOut.contains("unable to resolve", ignoreCase = true)
                }.getOrDefault(false)
                if (!handledByAdb) {
                    graph.input.click(Keys.SEARCH)
                    delay(SEARCH_SETTLE_MS)
                    graph.input.newField()
                    graph.input.paste(text)
                    graph.input.click(Keys.ENTER)
                }
            }
        }
    }
    val launchSystemSpeech = rememberSpeechLauncher(sendSearchText)

    fun activeWifiVoice(): WifiRemote? {
        val remote = (graph.wifi.state.value as? WifiState.Connected)?.remote
        return remote?.takeIf { it.supportsVoice }
    }

    /** Kończy nagrywanie, dosyła pozostały bufor i zamyka sesję, by TV wykonało polecenie. */
    fun finish() {
        val signal = stopSignal
        if (signal != null) {
            signal.set(true)
        } else {
            job?.cancel()
        }
    }

    /**
     * Przerywa nagrywanie bez dosyłania ogona.
     * - Dla nieprzyjętej prośby z TV: ukrywa tylko lokalnie, nie psując fizycznego pilota.
     * - Dla sesji rozpoczętej przez aplikację na TV (np. TiviMate): kończy strumień bez wysyłania Wstecz.
     * - Dla sesji otwartej przyciskiem z telefonu: zamyka też nakładkę na TV klawiszem Wstecz.
     */
    fun cancel() {
        val pending = pendingTvRequest
        if (statusState.value is VoiceStatus.Requested && pending != null) {
            pendingTvRequest = null
            pendingTvAppName = null
            activeWifiVoice()?.dismissVoiceRequest(pending.sessionId)
            statusState.value = VoiceStatus.Idle
            return
        }
        if (statusState.value is VoiceStatus.Idle && job == null) return
        val fromTv = currentSession?.initiatedByTv == true || (statusState.value as? VoiceStatus.Listening)?.fromTv == true
        val dismissTvWithBack = !fromTv && (currentSession != null || statusState.value is VoiceStatus.Connecting)
        cancelSignal?.set(true)
        stopSignal = null
        job?.cancel()
        if (dismissTvWithBack) graph.input.click(Keys.BACK)
    }

    fun startWifiStream(remote: WifiRemote, incoming: VoiceRequest? = null, requestedApp: String? = null) {
        job?.cancel()
        pendingTvRequest = null
        pendingTvAppName = null
        val finishRequested = AtomicBoolean(false)
        val cancelRequested = AtomicBoolean(false)
        stopSignal = finishRequested
        cancelSignal = cancelRequested
        statusState.value = VoiceStatus.Connecting(requestedApp)
        var launched: Job? = null
        launched = scope.launch {
            var session: VoiceSession? = null
            try {
                val sampleRate = pickVoiceSampleRate()
                session = if (incoming != null) {
                    remote.acceptVoice(incoming, sampleRate = sampleRate)
                } else {
                    remote.startVoice(sampleRate = sampleRate)
                }
                if (session == null) {
                    if (job == launched) statusState.value = VoiceStatus.Idle
                    if (incoming == null) {
                        graph.message(R.string.voice_fallback_note)
                        launchSystemSpeech()
                    }
                    return@launch
                }
                currentSession = session
                val appName = requestedApp ?: TvPlayers.voiceSourceName(session.packages, remote.app.value, labels)
                streamMicrophone(session, finishRequested) { level, seconds ->
                    if (job == launched) statusState.value = VoiceStatus.Listening(level, seconds, appName, session.initiatedByTv)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: SecurityException) {
                if (job == launched) statusState.value = VoiceStatus.Idle
                if (incoming == null) {
                    graph.message(R.string.voice_fallback_note)
                    launchSystemSpeech()
                }
            } catch (e: IOException) {
                graph.report(e)
            } catch (_: IllegalStateException) {
                graph.message(R.string.voice_mic_error)
            } finally {
                val closing = session
                if (currentSession === closing) currentSession = null
                if (closing != null) withContext(NonCancellable) { closing.finish(flushTail = !cancelRequested.get()) }
                if (job == launched) {
                    statusState.value = VoiceStatus.Idle
                    stopSignal = null
                    cancelSignal = null
                    job = null
                }
            }
        }
        job = launched
    }

    val requestMic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val remote = activeWifiVoice()
        val pending = pendingTvRequest
        val appName = pendingTvAppName
        pendingTvRequest = null
        pendingTvAppName = null
        when {
            pending != null && granted && remote != null -> {
                if (remote.voiceRequest.value?.sessionId == pending.sessionId) {
                    startWifiStream(remote, pending, appName)
                } else {
                    statusState.value = VoiceStatus.Idle
                }
            }
            pending != null -> {
                remote?.dismissVoiceRequest(pending.sessionId)
                statusState.value = VoiceStatus.Idle
            }
            granted && remote != null -> startWifiStream(remote)
            else -> launchSystemSpeech()
        }
    }

    // Automatyczna reakcja na prośbę o mikrofon wysłaną przez TiviMate, YouTube, Spotify lub inną aplikację na TV.
    androidx.compose.runtime.LaunchedEffect(wifiRemote, tvRequest, resumed) {
        val request = tvRequest
        if (wifiRemote == null || request == null) {
            if (statusState.value is VoiceStatus.Requested) {
                pendingTvRequest = null
                pendingTvAppName = null
                statusState.value = VoiceStatus.Idle
            }
            return@LaunchedEffect
        }
        if (!resumed || !wifiRemote.supportsVoice) return@LaunchedEffect
        // Prośba z czasu, gdy aplikacji nie było na ekranie. Spóźniony mikrofon tylko by przestraszył.
        if (!request.isFresh() || !graph.settings.settings.first().voiceOnRequest) {
            wifiRemote.dismissVoiceRequest(request.sessionId)
            return@LaunchedEffect
        }
        if (statusState.value !is VoiceStatus.Idle && statusState.value !is VoiceStatus.Requested) return@LaunchedEffect
        val appName = TvPlayers.voiceSourceName(request.packages, wifiRemote.app.value, labels)
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            startWifiStream(wifiRemote, request, appName)
        } else {
            pendingTvRequest = request
            pendingTvAppName = appName
            statusState.value = VoiceStatus.Requested(appName)
        }
    }

    // Po zablokowaniu ekranu lub przejściu do innej aplikacji mikrofon musi natychmiast przestać nagrywać.
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
        if (statusState.value is VoiceStatus.Connecting || statusState.value is VoiceStatus.Listening) cancel()
    }

    DisposableEffect(Unit) {
        onDispose {
            cancelSignal?.set(true)
            job?.cancel()
            currentSession?.close()
            currentSession = null
        }
    }

    val start: () -> Unit = {
        val remote = activeWifiVoice()
        val currentStatus = statusState.value
        when {
            currentStatus is VoiceStatus.Requested -> requestMic.launch(Manifest.permission.RECORD_AUDIO)
            currentStatus !is VoiceStatus.Idle -> finish()
            remote == null -> launchSystemSpeech()
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED -> {
                val waiting = remote.voiceRequest.value?.takeIf { it.isFresh() }
                val appName = waiting?.let { TvPlayers.voiceSourceName(it.packages, remote.app.value, labels) }
                startWifiStream(remote, waiting, appName)
            }
            else -> requestMic.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    val acceptPermission: () -> Unit = {
        requestMic.launch(Manifest.permission.RECORD_AUDIO)
    }

    val latestStart by rememberUpdatedState(start)
    val latestFinish by rememberUpdatedState(::finish)
    val latestCancel by rememberUpdatedState(::cancel)
    val latestAccept by rememberUpdatedState(acceptPermission)

    return remember(statusState, activeState) {
        VoiceController(statusState, activeState, { latestStart() }, { latestFinish() }, { latestCancel() }, { latestAccept() })
    }
}

private fun pickVoiceSampleRate(): Int {
    val preferred = AudioRecord.getMinBufferSize(WifiRemote.VOICE_SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
    return if (preferred > 0) WifiRemote.VOICE_SAMPLE_RATE else WifiRemote.VOICE_FALLBACK_SAMPLE_RATE
}

@SuppressLint("MissingPermission")
private suspend fun streamMicrophone(
    session: VoiceSession,
    finishRequested: AtomicBoolean,
    onProgress: (level: Float, seconds: Int) -> Unit,
) = withContext(Dispatchers.IO) {
    val rate = session.sampleRate
    val minBuffer = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
    if (minBuffer <= 0) throw IllegalStateException("AudioRecord unavailable")
    // 100 ms próbek daje niskie opóźnienie rozpoznawania na TV i płynny podgląd głośności w arkuszu.
    val frameSize = session.chunkSize
    val bufferSize = maxOf(minBuffer * 2, frameSize * 4)
    val recorder = createRecorder(rate, bufferSize) ?: throw IllegalStateException("AudioRecord init failed")
    val frame = ByteArray(frameSize)
    val startedAt = System.nanoTime()
    try {
        recorder.startRecording()
        if (recorder.recordingState != AudioRecord.RECORDSTATE_RECORDING) throw IllegalStateException("AudioRecord not recording")
        withContext(Dispatchers.Main.immediate) { onProgress(0f, 0) }
        while (isActive && !session.isEnded && !finishRequested.get()) {
            val elapsedMs = (System.nanoTime() - startedAt) / 1_000_000
            if (elapsedMs >= MAX_VOICE_MS) break
            val read = recorder.read(frame, 0, frame.size)
            if (read < 0) throw IOException("Błąd odczytu mikrofonu ($read)")
            if (read == 0) continue
            val level = computeAudioLevel(frame, read)
            val seconds = (elapsedMs / 1000L).toInt()
            withContext(Dispatchers.Main.immediate) { onProgress(level, seconds) }
            if (!session.send(if (read == frame.size) frame.copyOf() else frame.copyOf(read))) break
        }
    } finally {
        try {
            recorder.stop()
        } catch (_: IllegalStateException) {
        }
        recorder.release()
    }
}

@SuppressLint("MissingPermission")
private fun createRecorder(rate: Int, bufferSize: Int): AudioRecord? {
    for (source in intArrayOf(MediaRecorder.AudioSource.VOICE_RECOGNITION, MediaRecorder.AudioSource.MIC)) {
        val candidate = runCatching {
            AudioRecord(source, rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, bufferSize)
        }.getOrNull() ?: continue
        if (candidate.state == AudioRecord.STATE_INITIALIZED) return candidate
        candidate.release()
    }
    return null
}

/**
 * Klawisz mikrofonu w rzędzie nawigacji (Wariant A). Używa zwykłego `clickable`, więc przewijanie ekranu
 * albo zsunięcie palca nie uruchamia mikrofonu przypadkiem, a kształt pod palcem zgrywa się z resztą klawiszy.
 */
@Composable
fun VoiceKey(
    enabled: Boolean,
    listening: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    round: Boolean = true,
) {
    val label = t(R.string.key_voice)
    val tick = rememberTick()
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val corner by animateDpAsState(
        if (pressed) (if (round) 18.dp else 34.dp) else (if (round) 38.dp else 24.dp),
        MaterialTheme.motionScheme.fastSpatialSpec(),
        label = "róg-mikrofonu",
    )
    val shape = RoundedCornerShape(corner.coerceAtLeast(0.dp))
    val container = if (listening) PilotColors.primary else PilotColors.primaryContainer
    val content = if (listening) PilotColors.onPrimary else PilotColors.onPrimaryContainer
    CompositionLocalProvider(LocalContentColor provides content) {
        Box(
            modifier
                .heightIn(min = 52.dp)
                .clip(shape)
                .background(container)
                .alpha(if (enabled) 1f else 0.38f)
                .semantics(mergeDescendants = true) { contentDescription = label }
                .clickable(interaction, ripple(), enabled, onClickLabel = label, role = Role.Button) {
                    tick()
                    onClick()
                },
            Alignment.Center,
        ) {
            PilotIcon(Icons.drawable.ic_mic, null, Modifier.size(if (round) 36.dp else 26.dp))
        }
    }
}

@Composable
fun VoiceSheet(voice: VoiceController) {
    val status = voice.status
    if (status is VoiceStatus.Idle) return
    PilotSheet(onDismiss = voice.cancel, title = t(R.string.key_voice)) {
        VoiceSheetContent(status, voice.finish, voice.cancel, voice.acceptPermission)
    }
}

@Composable
fun VoiceSheetContent(
    status: VoiceStatus,
    onDone: () -> Unit,
    onCancel: () -> Unit,
    onAllowMic: () -> Unit = {},
) {
    if (status is VoiceStatus.Requested) {
        Column(
            Modifier.fillMaxWidth().padding(bottom = 8.dp),
            Arrangement.spacedBy(16.dp),
            Alignment.CenterHorizontally,
        ) {
            Row(
                Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
                Arrangement.spacedBy(12.dp),
                Alignment.CenterVertically,
            ) {
                Box(
                    Modifier.size(44.dp).clip(CircleShape).background(PilotColors.primaryContainer),
                    Alignment.Center,
                ) {
                    PilotIcon(Icons.drawable.ic_mic, null, Modifier.size(24.dp), PilotColors.onPrimaryContainer)
                }
                Text(
                    status.appName?.let { t(R.string.voice_tv_requested_app, it) } ?: t(R.string.voice_tv_requested),
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                t(R.string.voice_tv_requested_text),
                style = MaterialTheme.typography.bodyMedium,
                color = PilotColors.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            Text(
                t(R.string.voice_privacy_note),
                style = MaterialTheme.typography.bodySmall,
                color = PilotColors.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            Row(
                Modifier.fillMaxWidth().height(androidx.compose.foundation.layout.IntrinsicSize.Min),
                Arrangement.spacedBy(8.dp),
            ) {
                PillButton(t(R.string.cancel), onCancel, Modifier.weight(1f).fillMaxHeight())
                PillButton(t(R.string.voice_allow_mic), onAllowMic, Modifier.weight(1.3f).fillMaxHeight(), Icons.drawable.ic_mic, primary = true)
            }
        }
        return
    }
    val listening = status as? VoiceStatus.Listening
    val appName = when (status) {
        is VoiceStatus.Listening -> status.appName
        is VoiceStatus.Connecting -> status.appName
        else -> null
    }
    val level by animateFloatAsState(listening?.level ?: 0.08f, label = "poziom")
    val factors = remember { listOf(0.35f, 0.65f, 0.9f, 1f, 0.85f, 0.6f, 0.35f) }
    Column(
        Modifier.fillMaxWidth().padding(bottom = 8.dp),
        Arrangement.spacedBy(16.dp),
        Alignment.CenterHorizontally,
    ) {
        Row(
            Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
            Arrangement.spacedBy(12.dp),
            Alignment.CenterVertically,
        ) {
            Row(
                Modifier.weight(1f),
                Arrangement.spacedBy(8.dp),
                Alignment.CenterVertically,
            ) {
                Box(Modifier.size(10.dp).clip(CircleShape).background(PilotColors.primary))
                Text(
                    t(if (listening != null) R.string.voice_listening else R.string.voice_connecting),
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (listening != null) {
                Text(
                    formatVoiceTimer(listening.seconds),
                    style = Mono,
                    color = PilotColors.onSurfaceVariant,
                    maxLines = 1,
                )
            }
        }
        Box(
            Modifier.fillMaxWidth().height(64.dp).clip(RoundedCornerShape(24.dp)).background(PilotColors.surfaceContainer),
            Alignment.Center,
        ) {
            if (listening != null) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    factors.forEachIndexed { index, factor ->
                        val target = (10f + 38f * (0.22f + level * 0.78f) * factor).dp
                        val h by animateDpAsState(target, label = "slupek-$index")
                        Box(Modifier.width(8.dp).height(h).clip(CircleShape).background(PilotColors.primary))
                    }
                }
            } else {
                LinearProgressIndicator(Modifier.fillMaxWidth(0.55f).height(6.dp).clip(CircleShape))
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                appName?.let { t(R.string.voice_wifi_badge_app, it) } ?: t(R.string.voice_wifi_badge),
                style = Mono,
                color = PilotColors.primary,
                textAlign = TextAlign.Center,
            )
            Text(
                t(R.string.voice_privacy_note),
                style = MaterialTheme.typography.bodySmall,
                color = PilotColors.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
        Row(
            Modifier.fillMaxWidth().height(androidx.compose.foundation.layout.IntrinsicSize.Min),
            Arrangement.spacedBy(8.dp),
        ) {
            PillButton(t(R.string.cancel), onCancel, Modifier.weight(1f).fillMaxHeight())
            PillButton(t(R.string.voice_stop), onDone, Modifier.weight(1.2f).fillMaxHeight(), Icons.drawable.ic_check, enabled = listening != null, primary = true)
        }
    }
}
