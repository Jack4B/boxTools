@file:OptIn(ExperimentalMaterial3ExpressiveApi::class, ExperimentalMaterial3Api::class)

package io.github.jack4b.leelboxpilot.feature

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.media.MediaMetadataRetriever
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.itemsIndexed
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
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
import io.github.jack4b.leelboxpilot.R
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
import io.github.jack4b.leelboxpilot.design.Placeholder
import io.github.jack4b.leelboxpilot.design.ScreenHeader
import io.github.jack4b.leelboxpilot.design.SectionTitle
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

@Composable
fun MediaCastScreen(navigator: Navigator) {
    val graph = LocalGraph.current
    val cast = graph.mediaCast
    val state by cast.state.collectAsStateWithLifecycle()
    val wifi by graph.wifi.state.collectAsStateWithLifecycle()
    val link = rememberLink()
    val remote = rememberRemote()
    val hasTv = wifi is WifiState.Connected || link != null

    val picker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(MediaCastManager.MAX_QUEUE),
    ) { uris ->
        if (uris.isNotEmpty()) cast.castUris(uris, replace = state.queue.isEmpty())
    }
    val pickMedia = {
        picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo))
    }

    Column(Modifier.fillMaxSize()) {
        ScreenHeader(t(R.string.media_title), onBack = navigator::back) {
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
                    Placeholder(
                        Icons.drawable.ic_cast,
                        t(R.string.media_empty_title),
                        Modifier.padding(bottom = 9.dp),
                        text = t(R.string.media_empty_text),
                        action = t(R.string.media_pick) to pickMedia,
                    )
                }
                item("hints") {
                    PilotCard {
                        Bullet(Icons.drawable.ic_wifi, t(R.string.media_hint_local))
                        Bullet(Icons.drawable.ic_share, t(R.string.media_hint_share))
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
                        onStop = cast::stop,
                        onPlaySelected = { cast.playIndex(state.currentIndex.coerceAtLeast(0)) },
                        onVolume = { graph.input.click(it) },
                    )
                }
                item("queue-header") {
                    Row(Modifier.fillMaxWidth().padding(top = 13.dp, bottom = 5.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                        SectionTitle(t(R.string.media_queue_title, state.queue.size), Modifier.weight(1f))
                        PillButton(t(R.string.media_add_more), pickMedia, icon = Icons.drawable.ic_add)
                    }
                }
                itemsIndexed(state.queue, key = { _, item -> item.id }) { index, item ->
                    val selected = index == state.currentIndex
                    val kindLabel = t(if (item.kind == CastMediaKind.VIDEO) R.string.media_kind_video else R.string.media_kind_photo)
                    val subtitle = if (item.size > 0) "$kindLabel · ${bytes(item.size)}" else kindLabel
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
                            IconAction(Icons.drawable.ic_close, t(R.string.media_remove, item.name), { cast.removeAt(index) })
                        },
                    )
                }
            }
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
    onStop: () -> Unit,
    onPlaySelected: () -> Unit,
    onVolume: (Int) -> Unit,
) {
    val context = LocalContext.current
    val tick = rememberTick()
    val thumb by produceState<Bitmap?>(null, item.id) {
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
        // 16:9 podgląd wybranego zdjęcia albo kadru filmu
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .clip(RoundedCornerShape(20.dp))
                .background(PilotColors.surfaceContainerHigh),
            Alignment.Center,
        ) {
            if (thumb != null) {
                Image(
                    bitmap = thumb!!.asImageBitmap(),
                    contentDescription = item.name,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop,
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
            if (state.isLoading || state.playerState == CastPlayerState.BUFFERING) {
                LinearProgressIndicator(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(4.dp))
            }
        }

        Spacer(Modifier.height(14.dp))
        Text(item.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        val details = buildList {
            if (state.targetName.isNotBlank()) add(state.targetName)
            add(t(if (isVideo) R.string.media_kind_video else R.string.media_kind_photo))
            if (item.size > 0) add(bytes(item.size))
        }.joinToString(" · ")
        Text(details, style = MaterialTheme.typography.bodySmall, color = PilotColors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)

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
                if (state.queue.size > 1) {
                    PillButton(
                        text = t(if (state.slideshow) R.string.media_slideshow_stop else R.string.media_slideshow),
                        onClick = onToggleSlideshow,
                        modifier = Modifier.weight(1f),
                        icon = if (state.slideshow) Icons.drawable.ic_pause else Icons.drawable.ic_play_arrow,
                        primary = state.slideshow,
                    )
                } else {
                    PillButton(
                        text = t(R.string.media_show_on_tv),
                        onClick = onPlaySelected,
                        modifier = Modifier.weight(1f),
                        icon = Icons.drawable.ic_cast,
                        primary = !state.isActive,
                    )
                }
                ControlButton(Icons.drawable.ic_skip_next, t(R.string.key_next), state.hasNext, onClick = { tick(); onNext() })
            }
        }

        Spacer(Modifier.height(12.dp))
        @OptIn(ExperimentalLayoutApi::class)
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
        ImageDecoder.decodeBitmap(src) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val longest = max(info.size.width, info.size.height)
            if (longest > 960) {
                val scale = 960f / longest
                decoder.setTargetSize((info.size.width * scale).roundToInt().coerceAtLeast(1), (info.size.height * scale).roundToInt().coerceAtLeast(1))
            }
        }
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
