@file:OptIn(ExperimentalMaterial3ExpressiveApi::class, ExperimentalMaterial3Api::class)

package io.github.jack4b.leelboxpilot.feature

import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.jack4b.leelboxpilot.R
import io.github.jack4b.leelboxpilot.TvPlayerKind
import io.github.jack4b.leelboxpilot.TvPlayers
import io.github.jack4b.leelboxpilot.data.NowPlayingSettings
import io.github.jack4b.leelboxpilot.data.NowPlayingStyle
import io.github.jack4b.leelboxpilot.design.IconAction
import io.github.jack4b.leelboxpilot.design.IconTile
import io.github.jack4b.leelboxpilot.design.ListRow
import io.github.jack4b.leelboxpilot.design.Mono
import io.github.jack4b.leelboxpilot.design.PillButton
import io.github.jack4b.leelboxpilot.design.PilotCard
import io.github.jack4b.leelboxpilot.design.PilotColors
import io.github.jack4b.leelboxpilot.design.PilotIcon
import io.github.jack4b.leelboxpilot.design.PilotSheet
import io.github.jack4b.leelboxpilot.design.SectionTitle
import io.github.jack4b.leelboxpilot.design.SwitchRow
import io.github.jack4b.leelboxpilot.design.Tag
import io.github.jack4b.leelboxpilot.design.groupShape
import io.github.jack4b.leelboxpilot.design.rememberTick
import io.github.jack4b.leelboxpilot.tools.Keys
import io.github.jack4b.leelboxpilot.tools.TvNowPlaying
import io.github.jack4b.leelboxpilot.ui.LocalGraph
import io.github.jack4b.leelboxpilot.ui.t
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import io.github.jack4b.leelboxpilot.design.R as Icons

/** Zwraca zegar w nanosekundach odświeżany co sekundę, gdy sesja odtwarza materiał z osią czasu. */
@Composable
private fun rememberNowPlayingClock(session: TvNowPlaying): Long {
    var now by remember(session) { mutableLongStateOf(session.capturedAtNanos) }
    LaunchedEffect(session) {
        now = System.nanoTime()
        while (session.isPlaying && session.hasTimeline) {
            delay(1_000)
            now = System.nanoTime()
        }
    }
    return now
}

@Composable
private fun resolveNowPlayingMeta(session: TvNowPlaying): Triple<String, TvPlayerKind, Int> {
    val graph = LocalGraph.current
    val labels by graph.labels.names.collectAsStateWithLifecycle()
    val player = remember(session.packageName) { TvPlayers.recognize(session.packageName) }
    val name = player?.name
        ?: labels[session.packageName]?.takeIf(String::isNotBlank)
        ?: session.packageName.substringAfterLast('.').replaceFirstChar { it.titlecase(Locale.ROOT) }
    val kind = player?.kind ?: TvPlayerKind.VIDEO
    val icon = when (kind) {
        TvPlayerKind.LIVE_TV -> Icons.drawable.ic_live_tv
        TvPlayerKind.MUSIC -> Icons.drawable.ic_music_note
        TvPlayerKind.VIDEO -> Icons.drawable.ic_movie
    }
    return Triple(name, kind, icon)
}

@Composable
internal fun formatRemainingLabel(remainingMs: Long): String {
    val sec = (remainingMs / 1_000L).coerceAtLeast(0L)
    if (sec < 180L) return t(R.string.now_playing_remaining_sec, formatMediaTime(sec.toDouble()))
    val min = ((sec + 59L) / 60L).toInt()
    val h = min / 60
    val m = min % 60
    return when {
        h > 0 && m > 0 -> t(R.string.now_playing_remaining_hm, h, m)
        h > 0 -> t(R.string.now_playing_remaining_h, h)
        else -> t(R.string.now_playing_remaining_min, min)
    }
}

private fun formatClockHm(epochMs: Long): String =
    SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(epochMs))

@Composable
private fun stateBadge(session: TvNowPlaying, kind: TvPlayerKind): Triple<String, androidx.compose.ui.graphics.Color, androidx.compose.ui.graphics.Color> =
    when {
        session.isPaused -> Triple(t(R.string.now_playing_badge_paused), PilotColors.surfaceContainerHigh, PilotColors.onSurfaceVariant)
        session.isBuffering -> Triple(t(R.string.now_playing_badge_buffering), PilotColors.surfaceContainerHigh, PilotColors.onSurfaceVariant)
        kind == TvPlayerKind.LIVE_TV -> Triple(t(R.string.now_playing_badge_live), PilotColors.tertiaryContainer, PilotColors.onTertiaryContainer)
        else -> Triple(t(R.string.now_playing_badge_playing), PilotColors.primaryContainer, PilotColors.onPrimaryContainer)
    }

@Composable
internal fun nowPlayingStyleShortLabel(style: NowPlayingStyle): String = when (style) {
    NowPlayingStyle.REMOTE -> t(R.string.now_playing_style_remote_short)
    NowPlayingStyle.EVERYWHERE -> t(R.string.now_playing_style_everywhere_short)
    NowPlayingStyle.BOTH -> t(R.string.now_playing_style_both_short)
}

/**
 * Wariant A: kompaktowy pasek „Teraz na TV” u góry ekranu Pilota (nad D-padem),
 * pokazujący tytuł, stan, czas do końca i cienki pasek postępu. Stuknięcie otwiera pełny arkusz.
 */
@Composable
fun NowPlayingRemoteBanner(
    session: TvNowPlaying,
    onOpen: () -> Unit,
    onTogglePlay: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val (appName, kind, icon) = resolveNowPlayingMeta(session)
    val now = rememberNowPlayingClock(session)
    val progress = session.progress(now)
    val remaining = session.remainingMs(now)
    val elapsed = session.estimatedPositionMs(now)
    val (badgeText, badgeBg, badgeFg) = stateBadge(session, kind)
    val headline = session.title.ifBlank { appName }
    val timeLine = when {
        remaining != null -> "${formatMediaTime(elapsed / 1000.0)} · ${formatRemainingLabel(remaining)}"
        session.subtitle.isNotBlank() -> session.subtitle
        kind == TvPlayerKind.LIVE_TV -> t(R.string.now_playing_live_status)
        else -> badgeText
    }

    Surface(
        onClick = onOpen,
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        color = PilotColors.surfaceContainer,
        contentColor = PilotColors.onSurface,
    ) {
        Column {
            Row(
                Modifier.padding(start = 12.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
                Arrangement.spacedBy(10.dp),
                Alignment.CenterVertically,
            ) {
                IconTile(icon, container = PilotColors.primaryContainer, tint = PilotColors.onPrimaryContainer)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            appName,
                            style = MaterialTheme.typography.labelMedium,
                            color = PilotColors.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Tag(badgeText, container = badgeBg, content = badgeFg)
                    }
                    Text(
                        headline,
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        timeLine,
                        style = MaterialTheme.typography.bodySmall,
                        color = PilotColors.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                IconAction(
                    if (session.isPlaying) Icons.drawable.ic_pause else Icons.drawable.ic_play_arrow,
                    t(if (session.isPlaying) R.string.media_pause else R.string.media_play),
                    onTogglePlay,
                    tint = PilotColors.primary,
                )
            }
            if (progress != null) {
                LinearProgressIndicator(
                    progress = { progress },
                    modifier = Modifier.fillMaxWidth().height(3.dp),
                    drawStopIndicator = {},
                )
            }
        }
    }
}

/**
 * Wariant C (część 1): karta „Teraz na TV” na Pulpicie z tytułem, podtytułem, paskiem postępu i czasem do końca.
 */
@Composable
fun NowPlayingDashboardCard(
    session: TvNowPlaying,
    onOpen: () -> Unit,
    onTogglePlay: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val (appName, kind, icon) = resolveNowPlayingMeta(session)
    val now = rememberNowPlayingClock(session)
    val progress = session.progress(now)
    val remaining = session.remainingMs(now)
    val elapsed = session.estimatedPositionMs(now)
    val (badgeText, badgeBg, badgeFg) = stateBadge(session, kind)
    val headline = session.title.ifBlank { appName }

    PilotCard(modifier = modifier, onClick = onOpen, padding = PaddingValues(16.dp)) {
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            IconTile(icon, container = PilotColors.primaryContainer, tint = PilotColors.onPrimaryContainer)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        t(R.string.now_playing_card_header, appName),
                        style = MaterialTheme.typography.labelMedium,
                        color = PilotColors.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Tag(badgeText, container = badgeBg, content = badgeFg)
                }
                Text(headline, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (session.subtitle.isNotBlank()) {
                    Text(
                        session.subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = PilotColors.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            IconAction(
                if (session.isPlaying) Icons.drawable.ic_pause else Icons.drawable.ic_play_arrow,
                t(if (session.isPlaying) R.string.media_pause else R.string.media_play),
                onTogglePlay,
                tint = PilotColors.primary,
            )
        }
        if (progress != null && remaining != null) {
            Spacer(Modifier.height(12.dp))
            LinearProgressIndicator(
                progress = { progress },
                modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(4.dp)),
                drawStopIndicator = {},
            )
            Spacer(Modifier.height(6.dp))
            Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                Text(formatMediaTime(elapsed / 1000.0), style = Mono, color = PilotColors.onSurfaceVariant)
                Text(formatRemainingLabel(remaining), style = MaterialTheme.typography.labelMedium, color = PilotColors.primary)
                Text(formatMediaTime(session.durationMs / 1000.0), style = Mono, color = PilotColors.onSurfaceVariant)
            }
        }
    }
}

/**
 * Wariant C (część 2): pasek „Teraz na TV” nad dolną nawigacją — działa na każdym ekranie aplikacji
 * (jak [MediaCastBar]), a po stuknięciu otwiera pełny arkusz sterowania.
 */
@Composable
fun NowPlayingGlobalBar(
    visible: Boolean,
    modifier: Modifier = Modifier,
) {
    val graph = LocalGraph.current
    val session by graph.nowPlaying.state.collectAsStateWithLifecycle()
    val show = visible && session != null
    var last by remember { mutableStateOf(session) }
    if (show) last = session

    AnimatedVisibility(
        visible = show,
        modifier = modifier,
        enter = slideInVertically { it } + fadeIn(),
        exit = slideOutVertically { it } + fadeOut(),
    ) {
        val active = last ?: return@AnimatedVisibility
        val (appName, kind, icon) = resolveNowPlayingMeta(active)
        val now = rememberNowPlayingClock(active)
        val progress = active.progress(now)
        val remaining = active.remainingMs(now)
        val headline = active.title.ifBlank { appName }
        val subtitle = buildList {
            add(appName)
            when {
                active.isPaused -> add(t(R.string.media_pause))
                remaining != null -> add(formatRemainingLabel(remaining))
                active.subtitle.isNotBlank() -> add(active.subtitle)
                kind == TvPlayerKind.LIVE_TV -> add(t(R.string.now_playing_live_status))
            }
        }.joinToString(" · ")

        Surface(
            onClick = graph.nowPlaying::openSheet,
            modifier = Modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.large,
            color = PilotColors.primaryContainer,
            contentColor = PilotColors.onPrimaryContainer,
        ) {
            Column {
                Row(
                    Modifier.fillMaxWidth().padding(start = 14.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
                    Arrangement.spacedBy(10.dp),
                    Alignment.CenterVertically,
                ) {
                    PilotIcon(icon, null, Modifier.size(22.dp), PilotColors.onPrimaryContainer)
                    Column(Modifier.weight(1f)) {
                        Text(headline, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = PilotColors.onPrimaryContainer.copy(alpha = 0.82f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    IconAction(
                        if (active.isPlaying) Icons.drawable.ic_pause else Icons.drawable.ic_play_arrow,
                        t(if (active.isPlaying) R.string.media_pause else R.string.media_play),
                        {
                            graph.input.click(Keys.PLAY_PAUSE)
                            graph.nowPlaying.refreshSoon()
                        },
                        tint = PilotColors.onPrimaryContainer,
                    )
                    val nextKey = if (kind == TvPlayerKind.LIVE_TV) Keys.CHANNEL_UP else Keys.NEXT
                    val nextLabel = t(if (kind == TvPlayerKind.LIVE_TV) R.string.key_channel_up else R.string.key_next)
                    IconAction(
                        if (kind == TvPlayerKind.LIVE_TV) Icons.drawable.ic_keyboard_arrow_up else Icons.drawable.ic_skip_next,
                        nextLabel,
                        {
                            graph.input.click(nextKey)
                            graph.nowPlaying.refreshSoon()
                        },
                        tint = PilotColors.onPrimaryContainer,
                    )
                }
                if (progress != null) {
                    LinearProgressIndicator(
                        progress = { progress },
                        modifier = Modifier.fillMaxWidth().height(3.dp),
                        color = PilotColors.primary,
                        trackColor = PilotColors.onPrimaryContainer.copy(alpha = 0.18f),
                        drawStopIndicator = {},
                    )
                }
            }
        }
    }
}

/** Globalny arkusz „Teraz na TV” otwierany po stuknięciu w pasek A, pasek C albo kartę na Pulpicie. */
@Composable
fun NowPlayingSheet() {
    val graph = LocalGraph.current
    val open by graph.nowPlaying.sheetOpen.collectAsStateWithLifecycle()
    val session by graph.nowPlaying.state.collectAsStateWithLifecycle()
    if (!open || session == null) return
    val active = session!!
    val (appName, kind, icon) = resolveNowPlayingMeta(active)

    PilotSheet(onDismiss = graph.nowPlaying::closeSheet, title = t(R.string.now_playing_sheet_title)) {
        NowPlayingSheetContent(
            session = active,
            appName = appName,
            kind = kind,
            icon = icon,
            onKey = { code ->
                graph.input.click(code)
                graph.nowPlaying.refreshSoon()
            },
        )
    }
}

/** Zawartość arkusza szczegółów „Teraz na TV” w stylu Yatse (wyodrębniona również pod testy wizualne Roborazzi). */
@Composable
internal fun NowPlayingSheetContent(
    session: TvNowPlaying,
    appName: String,
    kind: TvPlayerKind,
    @DrawableRes icon: Int,
    onKey: (Int) -> Unit,
) {
    val tick = rememberTick()
    val now = rememberNowPlayingClock(session)
    val progress = session.progress(now)
    val remaining = session.remainingMs(now)
    val elapsed = session.estimatedPositionMs(now)
    val endClock = session.estimatedEndWallMs(now)?.let(::formatClockHm)
    val (badgeText, badgeBg, badgeFg) = stateBadge(session, kind)
    val headline = session.title.ifBlank { appName }

    Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            PilotIcon(icon, null, Modifier.size(20.dp), PilotColors.primary)
            Text(appName, style = MaterialTheme.typography.titleSmall, color = PilotColors.primary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Tag(badgeText, container = badgeBg, content = badgeFg)
    }

    PilotCard(padding = PaddingValues(16.dp)) {
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.Top) {
            IconTile(icon, Modifier.size(56.dp), container = PilotColors.primaryContainer, tint = PilotColors.onPrimaryContainer, iconSize = 28.dp)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(headline, style = MaterialTheme.typography.titleMedium, maxLines = 3, overflow = TextOverflow.Ellipsis)
                if (session.subtitle.isNotBlank()) {
                    Text(session.subtitle, style = MaterialTheme.typography.bodySmall, color = PilotColors.onSurfaceVariant, maxLines = 3, overflow = TextOverflow.Ellipsis)
                }
                Text(t(R.string.now_playing_source_adb), style = MaterialTheme.typography.labelSmall, color = PilotColors.onSurfaceVariant)
            }
        }

        if (progress != null && remaining != null) {
            Spacer(Modifier.height(14.dp))
            LinearProgressIndicator(
                progress = { progress },
                modifier = Modifier.fillMaxWidth().height(7.dp).clip(RoundedCornerShape(4.dp)),
                drawStopIndicator = {},
            )
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                Text(formatMediaTime(elapsed / 1000.0), style = Mono, color = PilotColors.onSurfaceVariant)
                Text(formatMediaTime(session.durationMs / 1000.0), style = Mono, color = PilotColors.onSurfaceVariant)
            }
            Spacer(Modifier.height(2.dp))
            val remSummary = buildList {
                add(formatRemainingLabel(remaining))
                if (endClock != null) add(t(R.string.now_playing_ends_at, endClock))
            }.joinToString(" · ")
            Text(remSummary, style = MaterialTheme.typography.labelLarge, color = PilotColors.primary)
        } else {
            Spacer(Modifier.height(10.dp))
            Text(
                if (kind == TvPlayerKind.LIVE_TV) t(R.string.now_playing_live_status) else badgeText,
                style = MaterialTheme.typography.labelMedium,
                color = PilotColors.onSurfaceVariant,
            )
        }
    }

    // Główny rząd sterowania transportem (5 przycisków jak w Yatse / MediaCast)
    val prevIcon = if (kind == TvPlayerKind.LIVE_TV) Icons.drawable.ic_keyboard_arrow_down else Icons.drawable.ic_skip_previous
    val prevLabel = t(if (kind == TvPlayerKind.LIVE_TV) R.string.key_channel_down else R.string.key_previous)
    val prevKey = if (kind == TvPlayerKind.LIVE_TV) Keys.CHANNEL_DOWN else Keys.PREVIOUS
    val nextIcon = if (kind == TvPlayerKind.LIVE_TV) Icons.drawable.ic_keyboard_arrow_up else Icons.drawable.ic_skip_next
    val nextLabel = t(if (kind == TvPlayerKind.LIVE_TV) R.string.key_channel_up else R.string.key_next)
    val nextKey = if (kind == TvPlayerKind.LIVE_TV) Keys.CHANNEL_UP else Keys.NEXT

    Row(Modifier.fillMaxWidth(), Arrangement.SpaceEvenly, Alignment.CenterVertically) {
        SheetRoundButton(prevIcon, prevLabel) { tick(); onKey(prevKey) }
        SheetRoundButton(Icons.drawable.ic_fast_rewind, t(R.string.media_rewind)) { tick(); onKey(Keys.REWIND) }
        SheetRoundButton(
            icon = if (session.isPlaying) Icons.drawable.ic_pause else Icons.drawable.ic_play_arrow,
            label = t(if (session.isPlaying) R.string.media_pause else R.string.media_play),
            primary = true,
        ) { tick(); onKey(Keys.PLAY_PAUSE) }
        SheetRoundButton(Icons.drawable.ic_fast_forward, t(R.string.media_forward)) { tick(); onKey(Keys.FAST_FORWARD) }
        SheetRoundButton(nextIcon, nextLabel) { tick(); onKey(nextKey) }
    }

    // Kontekstowe akcje (TiviMate: EPG / Audio / Napisy; Wideo: Info / Audio / Napisy; Muzyka: Głośność)
    val actions = when (kind) {
        TvPlayerKind.LIVE_TV -> listOf(
            Triple(Icons.drawable.ic_live_tv, t(R.string.key_guide_short), Keys.GUIDE),
            Triple(Icons.drawable.ic_language, t(R.string.key_audio_track), Keys.AUDIO_TRACK),
            Triple(Icons.drawable.ic_subtitles, t(R.string.key_captions), Keys.CAPTIONS),
        )
        TvPlayerKind.VIDEO -> listOf(
            Triple(Icons.drawable.ic_info, t(R.string.key_info), Keys.INFO),
            Triple(Icons.drawable.ic_language, t(R.string.key_audio_track), Keys.AUDIO_TRACK),
            Triple(Icons.drawable.ic_subtitles, t(R.string.key_captions), Keys.CAPTIONS),
        )
        TvPlayerKind.MUSIC -> listOf(
            Triple(Icons.drawable.ic_volume_down, t(R.string.key_volume_down), Keys.VOLUME_DOWN),
            Triple(Icons.drawable.ic_volume_off, t(R.string.key_mute), Keys.MUTE),
            Triple(Icons.drawable.ic_volume_up, t(R.string.key_volume_up), Keys.VOLUME_UP),
        )
    }
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), Arrangement.spacedBy(8.dp)) {
        actions.forEach { (actIcon, label, code) ->
            Surface(
                onClick = { tick(); onKey(code) },
                modifier = Modifier.weight(1f).fillMaxHeight(),
                shape = RoundedCornerShape(18.dp),
                color = PilotColors.surfaceContainerHigh,
                contentColor = PilotColors.onSurface,
            ) {
                Column(
                    Modifier.padding(horizontal = 8.dp, vertical = 10.dp),
                    Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
                    Alignment.CenterHorizontally,
                ) {
                    PilotIcon(actIcon, null, Modifier.size(20.dp))
                    Text(
                        label,
                        style = MaterialTheme.typography.labelMedium,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun SheetRoundButton(
    @DrawableRes icon: Int,
    label: String,
    primary: Boolean = false,
    onClick: () -> Unit,
) {
    val size = if (primary) 60.dp else 48.dp
    Surface(
        onClick = onClick,
        modifier = Modifier.size(size).semantics { contentDescription = label },
        shape = CircleShape,
        color = if (primary) PilotColors.primary else PilotColors.surfaceContainerHigh,
        contentColor = if (primary) PilotColors.onPrimary else PilotColors.onSurface,
    ) {
        Box(contentAlignment = Alignment.Center) {
            PilotIcon(icon, null, Modifier.size(if (primary) 30.dp else 22.dp))
        }
    }
}

/** Zawartość arkusza konfiguracji modułu dodatkowego „Teraz odtwarzane” w Ustawieniach. */
@Composable
internal fun NowPlayingSettingsContent(
    settings: NowPlayingSettings,
    hasAdb: Boolean,
    onUpdate: (NowPlayingSettings) -> Unit,
    onDiagnose: (suspend () -> String)? = null,
    initialDiagnostic: String? = null,
) {
    val scope = rememberCoroutineScope()
    var diagLoading by remember { mutableStateOf(false) }
    var diagResult by remember(initialDiagnostic) { mutableStateOf(initialDiagnostic) }

    Text(
        t(R.string.now_playing_intro),
        style = MaterialTheme.typography.bodyMedium,
        color = PilotColors.onSurfaceVariant,
    )

    SwitchRow(
        title = t(R.string.now_playing_enable),
        checked = settings.enabled,
        onChange = { enabled -> onUpdate(settings.copy(enabled = enabled)) },
        subtitle = t(R.string.now_playing_enable_desc),
    )

    SectionTitle(t(R.string.now_playing_where))
    val styles = listOf(
        Triple(NowPlayingStyle.REMOTE, R.string.now_playing_style_remote, R.string.now_playing_style_remote_desc),
        Triple(NowPlayingStyle.EVERYWHERE, R.string.now_playing_style_everywhere, R.string.now_playing_style_everywhere_desc),
        Triple(NowPlayingStyle.BOTH, R.string.now_playing_style_both, R.string.now_playing_style_both_desc),
    )
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        styles.forEachIndexed { index, (style, titleRes, descRes) ->
            val selected = settings.style == style
            ListRow(
                title = t(titleRes),
                subtitle = t(descRes),
                shape = groupShape(index, styles.size),
                selected = selected,
                enabled = settings.enabled,
                subtitleLines = 3,
                onClick = { onUpdate(settings.copy(style = style)) },
                trailing = {
                    if (selected) {
                        PilotIcon(Icons.drawable.ic_check, null, tint = PilotColors.primary)
                    }
                },
            )
        }
    }

    SectionTitle(t(R.string.now_playing_diag_title))
    if (!hasAdb) {
        Text(
            t(R.string.now_playing_diag_no_adb),
            Modifier.padding(horizontal = 8.dp),
            style = MaterialTheme.typography.bodySmall,
            color = PilotColors.onSurfaceVariant,
        )
    } else if (onDiagnose != null) {
        PillButton(
            text = t(if (diagLoading) R.string.now_playing_diag_checking else R.string.now_playing_diag_btn),
            onClick = {
                if (diagLoading) return@PillButton
                diagLoading = true
                scope.launch {
                    diagResult = runCatching { onDiagnose() }.getOrElse { it.message ?: "" }
                    diagLoading = false
                }
            },
            modifier = Modifier.fillMaxWidth(),
            icon = Icons.drawable.ic_search,
            enabled = !diagLoading,
        )
    }

    diagResult?.let { text ->
        PilotCard(padding = PaddingValues(14.dp)) {
            Text(
                text.ifBlank { t(R.string.now_playing_diag_empty) },
                style = if (text.isBlank()) MaterialTheme.typography.bodySmall else Mono,
                color = if (text.isBlank()) PilotColors.onSurfaceVariant else PilotColors.primary,
            )
        }
    }
}
