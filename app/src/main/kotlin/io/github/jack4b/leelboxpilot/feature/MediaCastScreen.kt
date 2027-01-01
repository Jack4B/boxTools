@file:OptIn(ExperimentalMaterial3ExpressiveApi::class, ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package io.github.jack4b.leelboxpilot.feature

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.graphics.RectF
import android.media.MediaMetadataRetriever
import androidx.core.net.toUri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.jack4b.leelboxpilot.CastMediaItem
import io.github.jack4b.leelboxpilot.CastMediaKind
import io.github.jack4b.leelboxpilot.CastTransport
import io.github.jack4b.leelboxpilot.MediaCastManager
import io.github.jack4b.leelboxpilot.MediaCastState
import io.github.jack4b.leelboxpilot.OfflineGeoMap
import io.github.jack4b.leelboxpilot.R
import io.github.jack4b.leelboxpilot.SlideRenderer
import io.github.jack4b.leelboxpilot.data.SlideFitMode
import io.github.jack4b.leelboxpilot.data.SlideQuality
import io.github.jack4b.leelboxpilot.data.SlideshowSettings
import io.github.jack4b.leelboxpilot.data.WifiState
import io.github.jack4b.leelboxpilot.design.Banner
import io.github.jack4b.leelboxpilot.design.IconAction
import io.github.jack4b.leelboxpilot.design.IconTile
import io.github.jack4b.leelboxpilot.design.ListRow
import io.github.jack4b.leelboxpilot.design.Mono
import io.github.jack4b.leelboxpilot.design.PillButton
import io.github.jack4b.leelboxpilot.design.PilotCard
import io.github.jack4b.leelboxpilot.design.PilotColors
import io.github.jack4b.leelboxpilot.design.PilotIcon
import io.github.jack4b.leelboxpilot.design.PilotSheet
import io.github.jack4b.leelboxpilot.design.ScreenHeader
import io.github.jack4b.leelboxpilot.design.SectionTitle
import io.github.jack4b.leelboxpilot.design.Segments
import io.github.jack4b.leelboxpilot.design.SwitchRow
import io.github.jack4b.leelboxpilot.design.Tag
import io.github.jack4b.leelboxpilot.design.Tone
import io.github.jack4b.leelboxpilot.design.groupShape
import io.github.jack4b.leelboxpilot.design.rememberTick
import io.github.jack4b.leelboxpilot.remote.CastPlayerState
import io.github.jack4b.leelboxpilot.tools.Keys
import io.github.jack4b.leelboxpilot.ui.LocalGraph
import io.github.jack4b.leelboxpilot.ui.Navigator
import io.github.jack4b.leelboxpilot.ui.Route
import io.github.jack4b.leelboxpilot.ui.ScreenList
import io.github.jack4b.leelboxpilot.ui.bytes
import io.github.jack4b.leelboxpilot.ui.rememberLink
import io.github.jack4b.leelboxpilot.ui.t
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.max
import kotlin.math.roundToInt
import io.github.jack4b.leelboxpilot.design.R as Icons

/** Formatuje czas filmu jako `1:05` albo `1:02:05`. */
internal fun formatMediaTime(seconds: Double): String {
    val total = seconds.toLong().coerceAtLeast(0L)
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, s)
    else String.format(Locale.US, "%d:%02d", m, s)
}

internal fun remainingSleepMinutes(sleepEndsAtMillis: Long?, nowMs: Long = System.currentTimeMillis()): Int? {
    val end = sleepEndsAtMillis ?: return null
    val leftMs = end - nowMs
    if (leftMs <= 0L) return null
    return ((leftMs + 59_999L) / 60_000L).toInt().coerceAtLeast(1)
}

@Composable
fun MediaCastScreen(navigator: Navigator) {
    val graph = LocalGraph.current
    val context = LocalContext.current
    val cast = graph.mediaCast
    val state by cast.state.collectAsStateWithLifecycle()
    val wifi by graph.wifi.state.collectAsStateWithLifecycle()
    val link = rememberLink()
    val remote = rememberRemote()
    val hasTv = wifi is WifiState.Connected || link != null

    var showOptions by remember { mutableStateOf(false) }
    var showExif by remember { mutableStateOf(false) }

    val picker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(MediaCastManager.MAX_QUEUE),
    ) { uris ->
        if (uris.isNotEmpty()) cast.castUris(uris, replace = state.queue.isEmpty())
    }
    val filesPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris ->
        if (uris.isNotEmpty()) cast.castUris(uris, replace = state.queue.isEmpty())
    }
    val pickMedia = {
        picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo))
    }
    val pickFilesWithGps = {
        filesPicker.launch(arrayOf("image/*", "video/*"))
    }
    val openMaps: (String) -> Unit = { geoUri ->
        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, geoUri.toUri())) }
            .onFailure { graph.message(R.string.media_no_maps_app) }
    }

    Column(Modifier.fillMaxSize()) {
        ScreenHeader(t(R.string.media_title), onBack = navigator::back) {
            IconAction(Icons.drawable.ic_tune, t(R.string.media_slideshow_options), { showOptions = true })
            if (state.queue.isNotEmpty()) {
                IconAction(Icons.drawable.ic_add, t(R.string.media_add_more), pickMedia)
                IconAction(Icons.drawable.ic_delete, t(R.string.media_clear), cast::clearQueue)
            }
        }
        ScreenList(spacing = 3.dp) {
            if (!hasTv) {
                item("no-tv") {
                    Banner(
                        t(R.string.media_no_tv_title),
                        Modifier.padding(bottom = 9.dp),
                        text = t(R.string.media_no_tv),
                        icon = Icons.drawable.ic_tv_fill,
                        actions = { PillButton(t(R.string.connect), { navigator.open(Route.Connect) }, primary = true) },
                    )
                }
            }
            state.error?.let { err ->
                item("error") {
                    Banner(
                        t(R.string.media_error_title),
                        Modifier.padding(bottom = 9.dp),
                        text = err,
                        tone = Tone.ERROR,
                        icon = Icons.drawable.ic_error,
                        actions = {
                            if (hasTv && state.queue.isNotEmpty()) {
                                PillButton(t(R.string.retry), cast::retry, primary = true)
                            }
                        },
                    )
                }
            }
            if (state.queue.isEmpty()) {
                item("empty") {
                    Column(
                        Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 28.dp),
                        Arrangement.spacedBy(10.dp),
                        Alignment.CenterHorizontally,
                    ) {
                        IconTile(Icons.drawable.ic_cast, Modifier.size(72.dp))
                        Text(
                            t(R.string.media_empty_title),
                            style = MaterialTheme.typography.titleLarge,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        )
                        Text(
                            t(R.string.media_empty_text),
                            style = MaterialTheme.typography.bodyMedium,
                            color = PilotColors.onSurfaceVariant,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        )
                        Spacer(Modifier.height(4.dp))
                        PillButton(t(R.string.media_pick), pickMedia, primary = true)
                        PillButton(
                            t(R.string.media_pick_files),
                            pickFilesWithGps,
                            icon = Icons.drawable.ic_folder,
                        )
                    }
                }
                item("hints") {
                    PilotCard {
                        Bullet(Icons.drawable.ic_wifi, t(R.string.media_hint_local))
                        Bullet(Icons.drawable.ic_share, t(R.string.media_hint_share))
                        Bullet(Icons.drawable.ic_location_on, t(R.string.media_hint_gps))
                    }
                }
            } else {
                val active = state.current ?: state.queue.first()
                item("hero") {
                    NowPlayingCard(
                        item = active,
                        state = state,
                        canControlVolume = remote != null,
                        onPrevious = cast::previous,
                        onNext = cast::next,
                        onTogglePlay = cast::togglePlayPause,
                        onSeekTo = cast::seekTo,
                        onSeekBy = cast::seekBy,
                        onToggleSlideshow = cast::toggleSlideshow,
                        onToggleSlideshowPause = cast::toggleSlideshowPause,
                        onRotate = cast::rotateCurrent,
                        onOpenExif = { showExif = true },
                        onOpenOptions = { showOptions = true },
                        onStop = cast::stop,
                        onPlaySelected = { cast.playIndex(state.currentIndex.coerceAtLeast(0)) },
                        onVolume = { graph.input.click(it) },
                    )
                }
                item("queue-header") {
                    FlowRow(
                        Modifier.fillMaxWidth().padding(top = 13.dp, bottom = 5.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        itemVerticalAlignment = Alignment.CenterVertically,
                    ) {
                        SectionTitle(t(R.string.media_queue_title, state.queue.size))
                        Row(horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
                            if (state.hasExifDates) {
                                IconAction(Icons.drawable.ic_sort, t(R.string.media_sort_date), cast::sortByExifDate)
                            }
                            IconAction(Icons.drawable.ic_folder, t(R.string.media_pick_files), pickFilesWithGps)
                            PillButton(t(R.string.media_add_more), pickMedia, icon = Icons.drawable.ic_add)
                        }
                    }
                }
                itemsIndexed(state.queue, key = { _, item -> item.id }) { index, item ->
                    val selected = index == state.currentIndex
                    val isDiptychPartner = index == state.diptychPartnerIndex
                    val kindLabel = t(if (item.kind == CastMediaKind.VIDEO) R.string.media_kind_video else R.string.media_kind_photo)
                    val subtitle = buildList {
                        add(kindLabel)
                        if (item.size > 0) add(bytes(item.size))
                        val extra = item.exif?.locationLabel ?: item.exif?.takenDisplay
                        if (!extra.isNullOrBlank()) add(extra)
                    }.joinToString(" · ")
                    ListRow(
                        title = item.name,
                        subtitle = subtitle,
                        shape = groupShape(index, state.queue.size),
                        selected = selected,
                        onClick = { cast.playIndex(index) },
                        leading = {
                            IconTile(
                                if (item.kind == CastMediaKind.VIDEO) Icons.drawable.ic_movie else Icons.drawable.ic_image,
                                container = if (selected) PilotColors.primary else PilotColors.surfaceContainerHigh,
                                tint = if (selected) PilotColors.onPrimary else PilotColors.primary,
                            )
                        },
                        trailing = {
                            if (isDiptychPartner) {
                                Tag(
                                    t(R.string.media_diptych_badge),
                                    container = PilotColors.tertiaryContainer,
                                    content = PilotColors.onTertiaryContainer,
                                )
                            }
                            IconAction(Icons.drawable.ic_close, t(R.string.media_remove, item.name), { cast.removeAt(index) })
                        },
                    )
                }
            }
        }
    }

    if (showOptions) {
        PilotSheet(onDismiss = { showOptions = false }, title = t(R.string.media_slideshow_options)) {
            SlideshowOptionsContent(
                settings = state.settings,
                sleepEndsAtMillis = state.sleepEndsAtMillis,
                onUpdate = cast::updateSettings,
            )
        }
    }

    val exifTarget = state.current ?: state.queue.firstOrNull()
    if (showExif && exifTarget != null && exifTarget.kind == CastMediaKind.PHOTO) {
        PilotSheet(onDismiss = { showExif = false }, title = t(R.string.media_exif_title)) {
            PhotoExifContent(
                item = exifTarget,
                onOpenMaps = openMaps,
                onPickFilesWithGps = {
                    showExif = false
                    pickFilesWithGps()
                },
            )
        }
    }
}

@Composable
private fun NowPlayingCard(
    item: CastMediaItem,
    state: MediaCastState,
    canControlVolume: Boolean,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onTogglePlay: () -> Unit,
    onSeekTo: (Double) -> Unit,
    onSeekBy: (Double) -> Unit,
    onToggleSlideshow: () -> Unit,
    onToggleSlideshowPause: () -> Unit,
    onRotate: (Int) -> Unit,
    onOpenExif: () -> Unit,
    onOpenOptions: () -> Unit,
    onStop: () -> Unit,
    onPlaySelected: () -> Unit,
    onVolume: (Int) -> Unit,
) {
    val context = LocalContext.current
    val tick = rememberTick()
    val thumb by produceState<Bitmap?>(null, item.id, item.rotationDeg) {
        value = withContext(Dispatchers.IO) { loadThumbnail(context, item) }
    }
    val transportLabel = when (state.transport) {
        CastTransport.CAST -> t(R.string.media_transport_cast)
        CastTransport.ADB -> t(R.string.media_transport_adb)
        CastTransport.BROWSER -> t(R.string.media_transport_browser)
        CastTransport.NONE -> t(if (state.isLoading) R.string.state_connecting else R.string.media_ready)
    }
    val isVideo = item.kind == CastMediaKind.VIDEO
    val isPlaying = state.playerState == CastPlayerState.PLAYING

    PilotCard(padding = PaddingValues(16.dp)) {
        // 16:9 podgląd wybranego zdjęcia albo kadru filmu (obsługuje gest przesunięcia w lewo/prawo)
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .clip(RoundedCornerShape(20.dp))
                .background(if (thumb != null && !isVideo) Color.Black else PilotColors.surfaceContainerHigh)
                .pointerInput(state.queue.size, state.currentIndex, state.hasNext, state.hasPrevious) {
                    var totalDrag = 0f
                    val threshold = 64.dp.toPx()
                    detectHorizontalDragGestures(
                        onDragStart = { totalDrag = 0f },
                        onHorizontalDrag = { _, dragAmount -> totalDrag += dragAmount },
                        onDragEnd = {
                            if (totalDrag <= -threshold && state.hasNext) {
                                tick()
                                onNext()
                            } else if (totalDrag >= threshold && state.hasPrevious) {
                                tick()
                                onPrevious()
                            }
                        },
                    )
                },
            Alignment.Center,
        ) {
            if (thumb != null) {
                Image(
                    bitmap = thumb!!.asImageBitmap(),
                    contentDescription = item.name,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = if (isVideo) ContentScale.Crop else ContentScale.Fit,
                )
            } else {
                PilotIcon(
                    if (isVideo) Icons.drawable.ic_movie else Icons.drawable.ic_image,
                    null,
                    Modifier.size(56.dp),
                    PilotColors.onSurfaceVariant.copy(alpha = 0.6f),
                )
            }
            Row(
                Modifier.align(Alignment.TopStart).fillMaxWidth().padding(10.dp),
                Arrangement.SpaceBetween,
                Alignment.CenterVertically,
            ) {
                Tag(
                    transportLabel,
                    container = PilotColors.surface.copy(alpha = 0.86f),
                    content = PilotColors.onSurface,
                )
                if (state.queue.size > 1 && state.currentIndex >= 0) {
                    Tag(
                        "${state.currentIndex + 1} / ${state.queue.size}",
                        container = PilotColors.surface.copy(alpha = 0.86f),
                        content = PilotColors.onSurface,
                    )
                }
            }
            if (state.diptychPartner != null) {
                Tag(
                    t(R.string.media_diptych_badge),
                    Modifier.align(Alignment.BottomStart).padding(start = 10.dp, bottom = 12.dp),
                    container = PilotColors.tertiaryContainer.copy(alpha = 0.94f),
                    content = PilotColors.onTertiaryContainer,
                )
            }
            if (state.isLoading || state.playerState == CastPlayerState.BUFFERING) {
                LinearProgressIndicator(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(4.dp))
            } else if (!isVideo && state.slideshow && !state.slideshowPaused && state.slideStartedAtNanos > 0L) {
                var progress by remember(state.slideStartedAtNanos, state.settings.intervalSec) {
                    mutableFloatStateOf(state.slideshowProgress())
                }
                LaunchedEffect(state.slideStartedAtNanos, state.settings.intervalSec, state.slideshow, state.slideshowPaused) {
                    while (state.slideshow && !state.slideshowPaused && state.slideStartedAtNanos > 0L) {
                        progress = state.slideshowProgress()
                        delay(100)
                    }
                }
                LinearProgressIndicator(
                    progress = { progress },
                    modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(4.dp),
                    drawStopIndicator = {},
                )
            }
        }

        Spacer(Modifier.height(14.dp))
        Text(item.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        val details = buildList {
            if (state.targetName.isNotBlank()) add(state.targetName)
            add(t(if (isVideo) R.string.media_kind_video else R.string.media_kind_photo))
            if (item.size > 0) add(bytes(item.size))
            val loc = item.exif?.locationLabel
            if (!loc.isNullOrBlank()) add(loc)
        }.joinToString(" · ")
        Text(details, style = MaterialTheme.typography.bodySmall, color = PilotColors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)

        // Zwięzłe podsumowanie aktywnych ustawień pokazu dla zdjęć
        if (!isVideo) {
            val sleepLeft = remainingSleepMinutes(state.sleepEndsAtMillis)
            val summary = buildList {
                add(fitModeLabel(state.settings.fitMode))
                if (state.settings.showExif) add("EXIF")
                if (state.settings.showMap) add("GPS")
                if (state.settings.showClock) add(t(R.string.media_opt_clock).substringBefore(" ("))
                if (sleepLeft != null) add(t(R.string.media_sleep_left, sleepLeft))
            }.joinToString(" · ")
            Spacer(Modifier.height(2.dp))
            Text(summary, style = MaterialTheme.typography.labelSmall, color = PilotColors.primary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }

        // Suwak postępu dla filmów przez Google Cast
        val duration = state.durationSec
        if (isVideo && state.transport == CastTransport.CAST && duration != null && duration > 0.0) {
            val maxSec = duration.toFloat()
            val sliderState = remember(item.id, maxSec) {
                androidx.compose.material3.SliderState(state.positionSec.toFloat().coerceIn(0f, maxSec), 0, 0f..maxSec)
            }
            var dragging by remember(item.id) { mutableStateOf(false) }
            LaunchedEffect(state.positionSec, state.playerState, state.updatedAtNanos, dragging) {
                if (dragging) return@LaunchedEffect
                sliderState.value = state.estimatedPositionSec().toFloat().coerceIn(0f, maxSec)
                while (state.playerState == CastPlayerState.PLAYING) {
                    delay(500)
                    sliderState.value = state.estimatedPositionSec().toFloat().coerceIn(0f, maxSec)
                }
            }
            Spacer(Modifier.height(10.dp))
            Slider(
                state = sliderState,
                onValueChange = { dragging = true; sliderState.value = it },
                onValueChangeFinished = { dragging = false; onSeekTo(sliderState.value.toDouble()) },
                modifier = Modifier.fillMaxWidth(),
            )
            Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
                Text(formatMediaTime(sliderState.value.toDouble()), style = Mono, color = PilotColors.onSurfaceVariant)
                Text(formatMediaTime(duration), style = Mono, color = PilotColors.onSurfaceVariant)
            }
        }

        Spacer(Modifier.height(14.dp))
        // Główne przyciski sterowania
        if (isVideo) {
            Row(Modifier.fillMaxWidth(), Arrangement.SpaceEvenly, Alignment.CenterVertically) {
                ControlButton(Icons.drawable.ic_skip_previous, t(R.string.key_previous), state.hasPrevious, onClick = { tick(); onPrevious() })
                ControlButton(Icons.drawable.ic_fast_rewind, t(R.string.media_rewind), state.isActive, onClick = { tick(); onSeekBy(-10.0) })
                ControlButton(
                    icon = if (state.isActive && isPlaying) Icons.drawable.ic_pause else Icons.drawable.ic_play_arrow,
                    label = t(if (state.isActive && isPlaying) R.string.media_pause else R.string.media_play),
                    enabled = true,
                    primary = true,
                    onClick = { tick(); if (state.isActive) onTogglePlay() else onPlaySelected() },
                )
                ControlButton(Icons.drawable.ic_fast_forward, t(R.string.media_forward), state.isActive, onClick = { tick(); onSeekBy(10.0) })
                ControlButton(Icons.drawable.ic_skip_next, t(R.string.key_next), state.hasNext, onClick = { tick(); onNext() })
            }
        } else {
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                ControlButton(Icons.drawable.ic_skip_previous, t(R.string.key_previous), state.hasPrevious, onClick = { tick(); onPrevious() })
                when {
                    state.slideshow -> PillButton(
                        text = t(if (state.slideshowPaused) R.string.media_slideshow_resume else R.string.media_slideshow_pause),
                        onClick = onToggleSlideshowPause,
                        modifier = Modifier.weight(1f),
                        icon = if (state.slideshowPaused) Icons.drawable.ic_play_arrow else Icons.drawable.ic_pause,
                        primary = true,
                    )
                    state.queue.size > 1 -> PillButton(
                        text = t(R.string.media_slideshow),
                        onClick = onToggleSlideshow,
                        modifier = Modifier.weight(1f),
                        icon = Icons.drawable.ic_play_arrow,
                        primary = false,
                    )
                    else -> PillButton(
                        text = t(R.string.media_show_on_tv),
                        onClick = onPlaySelected,
                        modifier = Modifier.weight(1f),
                        icon = Icons.drawable.ic_cast,
                        primary = !state.isActive,
                    )
                }
                ControlButton(Icons.drawable.ic_skip_next, t(R.string.key_next), state.hasNext, onClick = { tick(); onNext() })
            }

            // Szybkie narzędzia dla zdjęć: obrót ±90°, EXIF + mapa GPS, opcje pokazu i zatrzymanie pokazu
            Spacer(Modifier.height(10.dp))
            FlowRow(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                if (!item.isAnimatedGif) {
                    IconAction(Icons.drawable.ic_rotate_left, t(R.string.media_rotate_left), { tick(); onRotate(-90) })
                    IconAction(Icons.drawable.ic_rotate_right, t(R.string.media_rotate_right), { tick(); onRotate(90) })
                }
                CompactChip(
                    icon = if (item.exif?.hasLocation == true) Icons.drawable.ic_location_on else Icons.drawable.ic_info,
                    label = t(R.string.media_exif_button),
                    highlighted = item.exif?.hasLocation == true,
                    onClick = onOpenExif,
                )
                CompactChip(
                    icon = Icons.drawable.ic_tune,
                    label = t(R.string.media_options_chip, state.settings.intervalSec),
                    highlighted = false,
                    onClick = onOpenOptions,
                )
                if (state.slideshow) {
                    CompactChip(
                        icon = Icons.drawable.ic_close,
                        label = t(R.string.media_slideshow_stop),
                        highlighted = false,
                        onClick = onToggleSlideshow,
                    )
                }
            }
        }

        Spacer(Modifier.height(12.dp))
        FlowRow(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalArrangement = Arrangement.spacedBy(8.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            if (canControlVolume) {
                Row(horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconAction(Icons.drawable.ic_volume_down, t(R.string.key_volume_down), { onVolume(Keys.VOLUME_DOWN) })
                    IconAction(Icons.drawable.ic_volume_off, t(R.string.key_mute), { onVolume(Keys.MUTE) })
                    IconAction(Icons.drawable.ic_volume_up, t(R.string.key_volume_up), { onVolume(Keys.VOLUME_UP) })
                }
            }
            if (state.isActive) {
                PillButton(t(R.string.media_stop), onStop, icon = Icons.drawable.ic_stop, danger = true)
            } else {
                PillButton(t(R.string.media_play), onPlaySelected, icon = Icons.drawable.ic_cast, primary = true)
            }
        }
    }
}

/** Zawartość arkusza „Opcje pokazu” (wyodrębniona również pod testy wizualne Roborazzi). */
@Composable
internal fun SlideshowOptionsContent(
    settings: SlideshowSettings,
    sleepEndsAtMillis: Long?,
    onUpdate: ((SlideshowSettings) -> SlideshowSettings) -> Unit,
) {
    val tick = rememberTick()

    // 1. Czas wyświetlania slajdu
    SectionTitle(t(R.string.media_opt_interval))
    FlowRow(
        Modifier.fillMaxWidth().selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        SlideshowSettings.INTERVAL_OPTIONS.forEach { sec ->
            OptionPill(
                label = t(R.string.media_opt_seconds, sec),
                selected = settings.intervalSec == sec,
                onClick = { tick(); onUpdate { it.copy(intervalSec = sec) } },
            )
        }
    }

    // 2. Kadrowanie zdjęć pionowych
    SectionTitle(t(R.string.media_opt_fit))
    FlowRow(
        Modifier.fillMaxWidth().selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        SlideFitMode.entries.forEach { mode ->
            OptionPill(
                label = fitModeLabel(mode),
                selected = settings.fitMode == mode,
                onClick = { tick(); onUpdate { it.copy(fitMode = mode) } },
            )
        }
    }
    Text(
        fitModeDescription(settings.fitMode),
        Modifier.padding(horizontal = 8.dp),
        style = MaterialTheme.typography.bodySmall,
        color = PilotColors.onSurfaceVariant,
    )

    // 3. Nakładki na ekranie TV
    SectionTitle(t(R.string.media_opt_overlays))
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        SwitchRow(
            title = t(R.string.media_opt_exif),
            checked = settings.showExif,
            onChange = { v -> onUpdate { it.copy(showExif = v) } },
            subtitle = t(R.string.media_opt_exif_desc),
            shape = groupShape(0, 3),
        )
        SwitchRow(
            title = t(R.string.media_opt_map),
            checked = settings.showMap,
            onChange = { v -> onUpdate { it.copy(showMap = v) } },
            subtitle = t(R.string.media_opt_map_desc),
            shape = groupShape(1, 3),
        )
        SwitchRow(
            title = t(R.string.media_opt_clock),
            checked = settings.showClock,
            onChange = { v -> onUpdate { it.copy(showClock = v) } },
            subtitle = t(R.string.media_opt_clock_desc),
            shape = groupShape(2, 3),
        )
    }

    // 4. Kolejność i filmy
    SectionTitle(t(R.string.media_opt_playback))
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        SwitchRow(
            title = t(R.string.media_opt_loop),
            checked = settings.loop,
            onChange = { v -> onUpdate { it.copy(loop = v) } },
            shape = groupShape(0, 3),
        )
        SwitchRow(
            title = t(R.string.media_opt_shuffle),
            checked = settings.shuffle,
            onChange = { v -> onUpdate { it.copy(shuffle = v) } },
            shape = groupShape(1, 3),
        )
        SwitchRow(
            title = t(R.string.media_opt_videos),
            checked = settings.playVideos,
            onChange = { v -> onUpdate { it.copy(playVideos = v) } },
            subtitle = t(R.string.media_opt_videos_desc),
            shape = groupShape(2, 3),
        )
    }

    // 5. Rozdzielczość na TV
    SectionTitle(t(R.string.media_opt_quality))
    Segments(
        options = listOf(
            SlideQuality.HD_1080 to t(R.string.media_quality_hd),
            SlideQuality.UHD_4K to t(R.string.media_quality_4k),
        ),
        selected = settings.quality,
        onSelect = { q -> onUpdate { it.copy(quality = q) } },
    )
    Text(
        t(R.string.media_quality_hint),
        Modifier.padding(horizontal = 8.dp),
        style = MaterialTheme.typography.bodySmall,
        color = PilotColors.onSurfaceVariant,
    )

    // 6. Wyłącznik czasowy
    SectionTitle(t(R.string.media_opt_sleep))
    FlowRow(
        Modifier.fillMaxWidth().selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        SlideshowSettings.SLEEP_TIMER_OPTIONS.forEach { min ->
            OptionPill(
                label = if (min == 0) t(R.string.media_sleep_off) else t(R.string.media_sleep_min, min),
                selected = settings.sleepTimerMin == min,
                onClick = { tick(); onUpdate { it.copy(sleepTimerMin = min) } },
            )
        }
    }
    remainingSleepMinutes(sleepEndsAtMillis)?.let { left ->
        Text(
            t(R.string.media_sleep_left, left),
            Modifier.padding(horizontal = 8.dp),
            style = MaterialTheme.typography.bodySmall,
            color = PilotColors.primary,
        )
    }
}

/** Zawartość arkusza EXIF i offline'owej mini-mapy GPS dla wybranego zdjęcia. */
@Composable
internal fun PhotoExifContent(
    item: CastMediaItem,
    onOpenMaps: (String) -> Unit,
    onPickFilesWithGps: (() -> Unit)? = null,
) {
    val exif = item.exif
    Text(
        item.name,
        Modifier.padding(horizontal = 8.dp),
        style = MaterialTheme.typography.titleMedium,
        color = PilotColors.onSurfaceVariant,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
    )

    if (exif != null && exif.hasLocation) {
        OfflineMiniMapPreview(
            latitude = exif.latitude!!,
            longitude = exif.longitude!!,
            locationLabel = exif.locationLabel,
        )
        exif.geoUri(item.name)?.let { uri ->
            PillButton(
                text = t(R.string.media_open_maps),
                onClick = { onOpenMaps(uri) },
                modifier = Modifier.fillMaxWidth(),
                icon = Icons.drawable.ic_open_in_new,
                primary = true,
            )
        }
    } else {
        PilotCard(padding = PaddingValues(16.dp)) {
            Row(verticalAlignment = Alignment.Top) {
                PilotIcon(Icons.drawable.ic_location_on, null, Modifier.padding(top = 2.dp), PilotColors.onSurfaceVariant)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(t(R.string.media_exif_no_gps_title), style = MaterialTheme.typography.titleSmall)
                    Text(t(R.string.media_exif_no_gps_text), style = MaterialTheme.typography.bodySmall, color = PilotColors.onSurfaceVariant)
                }
            }
            if (onPickFilesWithGps != null) {
                Spacer(Modifier.height(10.dp))
                PillButton(
                    text = t(R.string.media_pick_files),
                    onClick = onPickFilesWithGps,
                    icon = Icons.drawable.ic_folder,
                )
            }
        }
    }

    val rows = buildList<Triple<String, String, Boolean>> {
        exif?.takenDisplay?.let { add(Triple(t(R.string.media_exif_date), it, false)) }
        exif?.camera?.let { add(Triple(t(R.string.media_exif_camera), it, false)) }
        exif?.exposureLine?.takeIf(String::isNotEmpty)?.let {
            add(Triple(t(R.string.media_exif_exposure), it, true))
        }
        val dimParts = buildList {
            exif?.resolutionText()?.let(::add)
            if (exif != null && exif.width > 0 && exif.height > 0) {
                add(t(if (item.effectivePortrait) R.string.media_exif_orientation_portrait else R.string.media_exif_orientation_landscape))
            }
            val rot = ((item.rotationDeg % 360) + 360) % 360
            if (rot != 0) add(t(R.string.media_exif_rotated, rot))
        }
        if (dimParts.isNotEmpty()) {
            add(Triple(t(R.string.media_exif_dimensions), dimParts.joinToString(" · "), false))
        }
        if (exif != null && exif.hasLocation) {
            val locParts = listOfNotNull(exif.locationLabel, exif.coordinatesText()).distinct()
            add(Triple(t(R.string.media_exif_location), locParts.joinToString(" · "), true))
        }
    }

    if (rows.isNotEmpty()) {
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            rows.forEachIndexed { index, (title, value, mono) ->
                ListRow(
                    title = title,
                    subtitle = value,
                    shape = groupShape(index, rows.size),
                    subtitleMono = mono,
                    subtitleLines = 3,
                )
            }
        }
    } else {
        Text(
            t(R.string.media_exif_empty),
            Modifier.padding(horizontal = 8.dp),
            style = MaterialTheme.typography.bodyMedium,
            color = PilotColors.onSurfaceVariant,
        )
    }
}

@Composable
internal fun OfflineMiniMapPreview(
    latitude: Double,
    longitude: Double,
    locationLabel: String?,
    modifier: Modifier = Modifier,
) {
    Canvas(
        modifier
            .fillMaxWidth()
            .aspectRatio(16f / 10f)
            .clip(RoundedCornerShape(20.dp)),
    ) {
        OfflineGeoMap.drawMiniMap(
            canvas = drawContext.canvas.nativeCanvas,
            bounds = RectF(0f, 0f, size.width, size.height),
            lat = latitude,
            lon = longitude,
            locationLabel = locationLabel,
            opaqueCard = true,
        )
    }
}

@Composable
private fun OptionPill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val container = if (selected) PilotColors.primary else PilotColors.surfaceContainerHigh
    val content = if (selected) PilotColors.onPrimary else PilotColors.onSurface
    Box(
        Modifier
            .heightIn(min = 44.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(container)
            .selectable(selected = selected, role = Role.Tab, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        Alignment.Center,
    ) {
        Text(
            label,
            style = MaterialTheme.typography.labelLarge,
            color = content,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun CompactChip(
    @DrawableRes icon: Int,
    label: String,
    highlighted: Boolean,
    onClick: () -> Unit,
) {
    val container = if (highlighted) PilotColors.secondaryContainer else PilotColors.surfaceContainerHigh
    val content = if (highlighted) PilotColors.onSecondaryContainer else PilotColors.onSurface
    Row(
        Modifier
            .heightIn(min = 40.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(container)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        Arrangement.spacedBy(6.dp),
        Alignment.CenterVertically,
    ) {
        PilotIcon(icon, null, Modifier.size(18.dp), tint = content)
        Text(label, style = MaterialTheme.typography.labelLarge, color = content, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun fitModeLabel(mode: SlideFitMode): String = when (mode) {
    SlideFitMode.BLUR_BG -> t(R.string.media_fit_blur)
    SlideFitMode.FIT -> t(R.string.media_fit_fit)
    SlideFitMode.FILL -> t(R.string.media_fit_fill)
    SlideFitMode.DIPTYCH -> t(R.string.media_fit_diptych)
}

@Composable
private fun fitModeDescription(mode: SlideFitMode): String = when (mode) {
    SlideFitMode.BLUR_BG -> t(R.string.media_fit_blur_desc)
    SlideFitMode.FIT -> t(R.string.media_fit_fit_desc)
    SlideFitMode.FILL -> t(R.string.media_fit_fill_desc)
    SlideFitMode.DIPTYCH -> t(R.string.media_fit_diptych_desc)
}

@Composable
private fun ControlButton(
    icon: Int,
    label: String,
    enabled: Boolean,
    primary: Boolean = false,
    onClick: () -> Unit,
) {
    val size = if (primary) 60.dp else 48.dp
    val container = when {
        !enabled -> PilotColors.surfaceContainer
        primary -> PilotColors.primary
        else -> PilotColors.surfaceContainerHigh
    }
    val content = when {
        !enabled -> PilotColors.onSurface.copy(alpha = 0.35f)
        primary -> PilotColors.onPrimary
        else -> PilotColors.onSurface
    }
    Surface(
        onClick = onClick,
        modifier = Modifier.size(size).semantics { contentDescription = label },
        enabled = enabled,
        shape = CircleShape,
        color = container,
        contentColor = content,
    ) {
        Box(contentAlignment = Alignment.Center) {
            PilotIcon(icon, null, Modifier.size(if (primary) 30.dp else 24.dp))
        }
    }
}

/** Pasek aktywnego rzucania zdjęć/filmów nad dolną nawigacją — działa z dowolnej zakładki (np. z Pilota). */
@Composable
fun MediaCastBar(
    visible: Boolean,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val graph = LocalGraph.current
    val state by graph.mediaCast.state.collectAsStateWithLifecycle()
    val show = visible && state.isActive && state.current != null
    var last by remember { mutableStateOf(state) }
    if (show) last = state

    AnimatedVisibility(
        visible = show,
        modifier = modifier,
        enter = slideInVertically { it } + fadeIn(),
        exit = slideOutVertically { it } + fadeOut(),
    ) {
        val current = last.current ?: return@AnimatedVisibility
        val isVideo = current.kind == CastMediaKind.VIDEO
        val subtitle = when {
            last.isLoading -> t(R.string.state_connecting)
            last.slideshow && last.slideshowPaused -> t(R.string.media_bar_slideshow_paused, last.targetName)
            last.slideshow -> t(R.string.media_bar_slideshow, last.targetName)
            isVideo && last.playerState == CastPlayerState.PAUSED -> t(R.string.media_bar_paused, last.targetName)
            else -> t(R.string.media_bar_playing, last.targetName)
        }
        PilotCard(
            onClick = onOpen,
            color = PilotColors.primaryContainer,
            contentColor = PilotColors.onPrimaryContainer,
            padding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
        ) {
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                PilotIcon(
                    if (isVideo) Icons.drawable.ic_movie else Icons.drawable.ic_image,
                    null,
                    Modifier.size(22.dp),
                    PilotColors.onPrimaryContainer,
                )
                Column(Modifier.weight(1f)) {
                    Text(current.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(subtitle, style = MaterialTheme.typography.bodySmall, color = PilotColors.onPrimaryContainer.copy(alpha = 0.8f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (isVideo) {
                    IconAction(
                        if (last.playerState == CastPlayerState.PAUSED) Icons.drawable.ic_play_arrow else Icons.drawable.ic_pause,
                        t(if (last.playerState == CastPlayerState.PAUSED) R.string.media_play else R.string.media_pause),
                        graph.mediaCast::togglePlayPause,
                        tint = PilotColors.onPrimaryContainer,
                    )
                } else if (last.slideshow) {
                    IconAction(
                        if (last.slideshowPaused) Icons.drawable.ic_play_arrow else Icons.drawable.ic_pause,
                        t(if (last.slideshowPaused) R.string.media_slideshow_resume else R.string.media_slideshow_pause),
                        graph.mediaCast::toggleSlideshowPause,
                        tint = PilotColors.onPrimaryContainer,
                    )
                } else if (last.hasNext) {
                    IconAction(
                        Icons.drawable.ic_skip_next,
                        t(R.string.key_next),
                        graph.mediaCast::next,
                        tint = PilotColors.onPrimaryContainer,
                    )
                }
                IconAction(
                    Icons.drawable.ic_stop,
                    t(R.string.media_stop),
                    graph.mediaCast::stop,
                    tint = PilotColors.onPrimaryContainer,
                )
            }
        }
    }
}

private fun loadThumbnail(context: Context, item: CastMediaItem): Bitmap? = runCatching {
    if (item.kind == CastMediaKind.PHOTO) {
        val src = ImageDecoder.createSource(context.contentResolver, item.uri)
        val decoded = ImageDecoder.decodeBitmap(src) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val longest = max(info.size.width, info.size.height)
            if (longest > 960) {
                val scale = 960f / longest
                decoder.setTargetSize((info.size.width * scale).roundToInt().coerceAtLeast(1), (info.size.height * scale).roundToInt().coerceAtLeast(1))
            }
        }
        SlideRenderer.rotateBitmap(decoded, item.rotationDeg)
    } else {
        val mmr = MediaMetadataRetriever()
        try {
            mmr.setDataSource(context, item.uri)
            mmr.getScaledFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 960, 540)
        } finally {
            mmr.release()
        }
    }
}.getOrNull()
