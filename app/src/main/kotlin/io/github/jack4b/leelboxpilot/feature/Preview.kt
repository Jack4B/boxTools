package io.github.jack4b.leelboxpilot.feature

import android.annotation.SuppressLint
import android.graphics.BitmapFactory
import android.graphics.SurfaceTexture
import android.view.Surface
import android.view.TextureView
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.jack4b.leelboxpilot.Capture
import io.github.jack4b.leelboxpilot.CaptureResult
import io.github.jack4b.leelboxpilot.MirrorState
import io.github.jack4b.leelboxpilot.R
import io.github.jack4b.leelboxpilot.ScreenMirror
import io.github.jack4b.leelboxpilot.adb.shell
import io.github.jack4b.leelboxpilot.data.TvLink
import io.github.jack4b.leelboxpilot.design.*
import io.github.jack4b.leelboxpilot.tools.SystemCommands
import io.github.jack4b.leelboxpilot.ui.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import io.github.jack4b.leelboxpilot.design.R as Icons

/** Podgląd TV z przyciskami. Dotknięcie obrazu klika w tym samym miejscu na TV. */
@Composable
fun ScreenPreview(link: TvLink) {
    val graph = LocalGraph.current
    var full by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.clip(MaterialTheme.shapes.large)) {
            if (!full) Mirror(link, 540, Modifier.fillMaxWidth())
            Box(Modifier.align(Alignment.BottomEnd)) { IconAction(Icons.drawable.ic_fullscreen, t(R.string.full_screen), { full = true }, tint = Color.White) }
        }
        ButtonRow(Modifier.fillMaxWidth()) {
            PillButton(t(R.string.screenshot), { graph.capture.screenshot() }, Modifier.weight(1f), Icons.drawable.ic_photo_camera)
            PillButton(t(R.string.record), { graph.capture.record() }, Modifier.weight(1f), Icons.drawable.ic_videocam)
        }
    }
    if (full) Dialog({ full = false }, DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Box(Modifier.fillMaxSize().background(Color.Black).systemBarsPadding(), Alignment.Center) {
            val size = LocalWindowInfo.current.containerSize
            val wide = size.width > size.height
            Mirror(link, 1080, if (wide) Modifier.aspectRatio(16f / 9, matchHeightConstraintsFirst = true) else Modifier.fillMaxWidth())
            Box(Modifier.align(Alignment.TopEnd).padding(8.dp)) { IconAction(Icons.drawable.ic_close, t(R.string.close), { full = false }, tint = Color.White) }
        }
    }
}

@Composable
private fun Mirror(link: TvLink, height: Int, modifier: Modifier = Modifier) {
    val graph = LocalGraph.current
    var attempt by remember { mutableLongStateOf(0) }
    val mirror = remember(link, attempt) { ScreenMirror(link) }
    val state by mirror.state.collectAsStateWithLifecycle()
    var surface by remember { mutableStateOf<Surface?>(null) }
    DisposableEffect(surface) {
        // Kopia, bo przy zwalnianiu stan wskazuje już następną powierzchnię.
        val current = surface
        onDispose { current?.release() }
    }
    LaunchedEffect(mirror, surface) { surface?.let { mirror.run(it, height) } }
    Box(
        modifier.aspectRatio(mirror.aspectRatio).background(Color(0xFF05080A)).pointerInput(link) {
            detectTapGestures { position ->
                val x = (position.x / size.width * link.specs.width).toInt()
                val y = (position.y / size.height * link.specs.height).toInt()
                graph.launch { link.connection.shell("input tap $x $y") }
            }
        },
        Alignment.Center,
    ) {
        AndroidView({ context ->
            TextureView(context).apply {
                surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                    @SuppressLint("Recycle") // Zwalnia ją DisposableEffect wyżej.
                    override fun onSurfaceTextureAvailable(texture: SurfaceTexture, width: Int, height: Int) { surface = Surface(texture) }
                    override fun onSurfaceTextureSizeChanged(texture: SurfaceTexture, width: Int, height: Int) = Unit
                    override fun onSurfaceTextureUpdated(texture: SurfaceTexture) = Unit
                    override fun onSurfaceTextureDestroyed(texture: SurfaceTexture): Boolean {
                        surface = null
                        return true
                    }
                }
            }
        }, Modifier.fillMaxSize())
        when (state) {
            MirrorState.STARTING -> Text(t(R.string.preview_starting), color = Color.White, style = MaterialTheme.typography.bodyMedium)
            MirrorState.LIVE -> Tag(t(R.string.preview_live), Modifier.align(Alignment.TopEnd).padding(10.dp), Color.Black.copy(alpha = 0.7f), Color.White)
            MirrorState.FAILED, MirrorState.SNAPSHOTS -> {
                Snapshots(link)
                Row(Modifier.align(Alignment.TopEnd).padding(10.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
                    Tag(t(R.string.preview_snapshots), Modifier, Color.Black.copy(alpha = 0.7f), Color.White)
                    IconAction(Icons.drawable.ic_refresh, t(R.string.retry), { attempt++ }, tint = Color.White)
                }
            }
        }
    }
}

/** Tryb zapasowy, gdy koder wideo TV jest zajęty: zrzut co chwilę zamiast płynnego obrazu. */
@Composable
private fun Snapshots(link: TvLink) {
    val context = LocalContext.current
    val image by produceState<ImageBitmap?>(null, link) {
        val file = File(context.cacheDir, "preview.png")
        while (!link.connection.isClosed) {
            try {
                Capture.screencap(link.connection, file)
                value = withContext(Dispatchers.Default) { BitmapFactory.decodeFile(file.path)?.asImageBitmap() } ?: value
            } catch (_: IOException) {
                delay(1_000)
            }
            delay(300)
        }
    }
    image?.let { Image(it, null, Modifier.fillMaxSize()) }
}

/** Co zrobić ze zrzutem albo nagraniem. */
@Composable
fun CaptureSheet() {
    val graph = LocalGraph.current
    val result by graph.capture.result.collectAsStateWithLifecycle()
    val current = result ?: return
    val isImage = current.mime.startsWith("image/")
    PilotSheet(graph.capture::dismiss, t(if (isImage) R.string.screenshot_ready else R.string.recording_ready)) {
        if (isImage) {
            val bitmap by produceState<ImageBitmap?>(null, current) { value = withContext(Dispatchers.IO) { BitmapFactory.decodeFile(current.file.path)?.asImageBitmap() } }
            Box(Modifier.fillMaxWidth().aspectRatio(16f / 9).clip(MaterialTheme.shapes.large).background(Color.Black), Alignment.Center) {
                bitmap?.let { Image(it, t(R.string.screenshot), Modifier.fillMaxSize()) }
            }
            Text(t(R.string.protected_hint), style = MaterialTheme.typography.bodySmall, color = PilotColors.onSurfaceVariant)
        } else {
            ListRow(current.file.name, subtitle = bytes(current.file.length()), leading = { IconTile(Icons.drawable.ic_movie) })
        }
        ButtonRow(Modifier.fillMaxWidth()) {
            PillButton(t(R.string.share), { graph.files.share(current.file, current.mime) }, Modifier.weight(1f), Icons.drawable.ic_share)
            PillButton(t(R.string.save_to_phone), { saveCapture(graph, current) }, Modifier.weight(1f), Icons.drawable.ic_download, primary = true)
        }
    }
}

private fun saveCapture(graph: io.github.jack4b.leelboxpilot.AppGraph, capture: CaptureResult) = graph.launch {
    graph.files.saveToMedia(capture.file, capture.file.name, capture.mime)
    graph.message(R.string.saved_to_gallery)
    graph.capture.dismiss()
}

/** Czas nagrania i przycisk końca. Limit 180 s narzuca Android na TV. */
@Composable
fun RecordingBar(modifier: Modifier = Modifier) {
    val graph = LocalGraph.current
    val recording by graph.capture.recording.collectAsStateWithLifecycle()
    val current = recording ?: return
    val elapsed by produceState(0L, current.startedAt) {
        while (true) {
            value = ((System.currentTimeMillis() - current.startedAt) / 1000).coerceIn(0, SystemCommands.RECORD_LIMIT_SECONDS.toLong())
            delay(500)
        }
    }
    val limit = SystemCommands.RECORD_LIMIT_SECONDS
    ProgressCard(
        t(if (current.isStopping) R.string.recording_finishing else R.string.recording), elapsed.toFloat() / limit, modifier,
        t(R.string.recording_time, "%d:%02d".format(elapsed / 60, elapsed % 60), "%d:%02d".format(limit / 60, limit % 60)),
        if (current.isStopping) null else t(R.string.finish) to graph.capture::stopRecording,
    )
}
