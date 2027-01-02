package io.github.jack4b.leelboxpilot.feature

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventTimeoutCancellationException
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.draw.drawBehind
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.ui.text.style.TextOverflow
import io.github.jack4b.leelboxpilot.RemoteSource
import io.github.jack4b.leelboxpilot.TvPlayerInfo
import io.github.jack4b.leelboxpilot.TvPlayerKind
import io.github.jack4b.leelboxpilot.TvPlayers
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.jack4b.leelboxpilot.R
import io.github.jack4b.leelboxpilot.data.InputDriver
import io.github.jack4b.leelboxpilot.data.RemoteInput
import io.github.jack4b.leelboxpilot.data.RemoteShortcut
import io.github.jack4b.leelboxpilot.data.LayoutSettings
import io.github.jack4b.leelboxpilot.data.ShortcutType
import io.github.jack4b.leelboxpilot.data.WifiState
import io.github.jack4b.leelboxpilot.design.*
import io.github.jack4b.leelboxpilot.remote.TvField
import io.github.jack4b.leelboxpilot.tools.Keys
import io.github.jack4b.leelboxpilot.ui.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.sign
import io.github.jack4b.leelboxpilot.design.R as Icons

enum class RemoteMode(val label: Int) { DPAD(R.string.mode_dpad), TOUCHPAD(R.string.mode_touchpad), KEYBOARD(R.string.mode_keyboard) }

/** Tryb, od którego zaczyna pilot. */
val LayoutSettings.startMode: RemoteMode get() = RemoteMode.entries.firstOrNull { it.name == remoteMode } ?: RemoteMode.DPAD

@Composable
fun RemoteScreen(navigator: Navigator, typed: String?, onTypedConsumed: () -> Unit) {
    val graph = LocalGraph.current
    val link = rememberLink()
    val settings by graph.appSettings.collectAsStateWithLifecycle()
    val layout = settings?.layout ?: LayoutSettings()
    var mode by rememberSaveable { mutableStateOf(layout.startMode) }
    var preview by rememberSaveable { mutableStateOf(false) }
    if (typed != null && mode != RemoteMode.KEYBOARD) mode = RemoteMode.KEYBOARD
    val remote = rememberRemote()
    val enabled = remote != null
    val input = graph.input
    val sharedVoice = LocalVoiceController.current
    val voice = sharedVoice ?: rememberVoiceController()
    var choosing by rememberSaveable { mutableStateOf(false) }
    var pairing by rememberSaveable { mutableStateOf(false) }

    val wifiState by graph.wifi.state.collectAsStateWithLifecycle()
    val wifiRemote = (wifiState as? WifiState.Connected)?.remote
    val emptyApp = remember { MutableStateFlow("") }
    val emptyField = remember { MutableStateFlow<TvField?>(null) }
    val activePackage by remember(wifiRemote) { wifiRemote?.app ?: emptyApp }.collectAsStateWithLifecycle()
    val activeField by remember(wifiRemote) { wifiRemote?.field ?: emptyField }.collectAsStateWithLifecycle()
    val nowPlaying by graph.nowPlaying.state.collectAsStateWithLifecycle()
    val castState by graph.mediaCast.state.collectAsStateWithLifecycle()
    val labels by graph.labels.names.collectAsStateWithLifecycle()
    val activePlayer = remember(activePackage) { TvPlayers.recognize(activePackage) }
    val activeAppLabel = remember(activePackage, activePlayer, labels) {
        activePlayer?.name ?: labels[activePackage]?.takeIf(String::isNotBlank)
    }
    val dictateToField = rememberSpeechLauncher { spoken ->
        graph.launch {
            graph.input.newField()
            graph.input.paste(spoken)
            graph.input.click(Keys.ENTER)
        }
    }

    // Pilot leży na stole, a palec wraca do niego co chwilę: ekran nie powinien gasnąć od razu.
    val view = LocalView.current
    DisposableEffect(enabled, layout.keepScreenOn) {
        view.keepScreenOn = enabled && layout.keepScreenOn
        onDispose { view.keepScreenOn = false }
    }

    Column(Modifier.fillMaxSize()) {
        ScreenHeader(t(R.string.tab_remote)) {
            RemoteChip(remote?.source) { choosing = true }
            IconAction(Icons.drawable.ic_cast, t(if (preview) R.string.preview_hide else R.string.preview_show), { preview = !preview }, enabled = link != null, tint = if (preview) PilotColors.primary else PilotColors.onSurface)
            PowerKey(enabled, Modifier.size(60.dp), PilotColors.background, 34.dp)
        }
        BoxWithConstraints(Modifier.weight(1f)) {
        // Klawisze rosną do wysokości ekranu, więc najważniejsze widać od razu, bez przewijania i w zasięgu kciuka.
        val fieldBarVisible = enabled && mode != RemoteMode.KEYBOARD && activeField != null
        val activeNowPlaying = nowPlaying?.takeIf { settings?.nowPlaying?.showOnRemote == true && !castState.isActive }
        val nowPlayingBarVisible = enabled && mode != RemoteMode.KEYBOARD && activeNowPlaying != null
        val room = maxHeight - SEGMENTS_HEIGHT - 28.dp - (if (fieldBarVisible) 76.dp else 0.dp) - (if (nowPlayingBarVisible) 84.dp else 0.dp)
        val wide = maxWidth > 600.dp && room < 420.dp
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 16.dp), Arrangement.spacedBy(12.dp)) {
            if (!enabled) RemoteOffline { choosing = true }
            else if (remote.source == RemoteSource.ADB && settings?.wifiOfferSeen == false) {
                Banner(t(R.string.wifi_offer_title), text = t(R.string.wifi_offer_text), icon = Icons.drawable.ic_wifi, actions = {
                    PillButton(t(R.string.pair), { pairing = true }, primary = true)
                    PillButton(t(R.string.not_now), { graph.launch { graph.settings.setWifiOfferSeen() } })
                })
            }
            Segments(RemoteMode.entries.map { it to t(it.label) }, mode, { mode = it })
            if (fieldBarVisible) {
                TvFieldBar(
                    appLabel = activeAppLabel,
                    fieldLabel = activeField?.label.orEmpty(),
                    onOpenKeyboard = { mode = RemoteMode.KEYBOARD },
                    onDictate = dictateToField,
                )
            }
            if (nowPlayingBarVisible) {
                NowPlayingRemoteBanner(
                    session = activeNowPlaying,
                    onOpen = graph.nowPlaying::openSheet,
                    onTogglePlay = {
                        input.click(Keys.PLAY_PAUSE)
                        graph.nowPlaying.refreshSoon()
                    },
                )
            }
            if (preview && link != null) ScreenPreview(link)
            when (mode) {
                RemoteMode.DPAD -> DpadPanel(
                    input = input,
                    enabled = enabled,
                    adb = link != null,
                    wifiLinks = wifiRemote?.supportsAppLinks == true,
                    activePlayer = activePlayer.takeIf { layout.playerKeys },
                    layout = layout,
                    driver = remote?.driver,
                    room = room,
                    wide = wide,
                    onVoice = voice.start,
                    listening = voice.isActive,
                )
                RemoteMode.TOUCHPAD -> TouchpadPanel(input, enabled, room, voice.start, voice.isActive)
                RemoteMode.KEYBOARD -> KeyboardPanel(typed, onTypedConsumed, enabled)
            }
        }
        }
    }
    if (choosing) RemoteSourceSheet({ choosing = false }, { choosing = false; navigator.open(Route.Connect) })
    if (pairing) WifiPairSheet { pairing = false }
    if (sharedVoice == null) VoiceSheet(voice)
}

/** Pasek informujący, że na TV otwarto pole tekstowe (np. wyszukiwarkę w TiviMate, YouTube lub Spotify). */
@Composable
private fun TvFieldBar(
    appLabel: String?,
    fieldLabel: String,
    onOpenKeyboard: () -> Unit,
    onDictate: () -> Unit,
) {
    val title = appLabel?.let { "${t(R.string.tv_field_open)} · $it" } ?: t(R.string.tv_field_open)
    val subtitle = fieldLabel.ifBlank { t(R.string.tv_field_open_hint) }
    Surface(
        onClick = onOpenKeyboard,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        color = PilotColors.secondaryContainer,
        contentColor = PilotColors.onSecondaryContainer,
    ) {
        Row(
            Modifier.padding(start = 16.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
            Arrangement.spacedBy(12.dp),
            Alignment.CenterVertically,
        ) {
            PilotIcon(Icons.drawable.ic_keyboard, null, Modifier.size(22.dp), PilotColors.onSecondaryContainer)
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = PilotColors.onSecondaryContainer.copy(alpha = 0.8f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            IconAction(Icons.drawable.ic_mic, t(R.string.voice_dictate), onDictate, tint = PilotColors.primary)
        }
    }
}

private val SEGMENTS_HEIGHT = 60.dp
private val NAVIGATION_HEIGHT = 76.dp
private val ROCKER_HEIGHT = 156.dp

/** Klawisze wspólne dla D-pada, touchpada i małego pilota (Wariant A: mikrofon w rzędzie nawigacji). */
@Composable
fun NavigationKeys(input: RemoteInput, enabled: Boolean, onVoice: (() -> Unit)? = null, listening: Boolean = false) = Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    HoldKey(input, Icons.drawable.ic_arrow_back, R.string.key_back, Keys.BACK, enabled, Modifier.weight(1f), round = true)
    HoldKey(input, Icons.drawable.ic_home_fill, R.string.key_home, Keys.HOME, enabled, Modifier.weight(if (onVoice != null) 1.1f else 1.3f), round = true, prominent = true)
    if (onVoice != null) VoiceKey(enabled, listening, onVoice, Modifier.weight(1.1f).height(NAVIGATION_HEIGHT), round = true)
    HoldKey(input, Icons.drawable.ic_menu, R.string.key_menu, Keys.MENU, enabled, Modifier.weight(1f), round = true)
}

@Composable
private fun HoldKey(
    input: RemoteInput,
    icon: Int,
    label: Int,
    code: Int,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    round: Boolean = false,
    prominent: Boolean = false,
    text: String? = null,
) = RemoteKey(
    icon, t(label), { input.press(code) }, { input.release(code) }, modifier.height(if (round) NAVIGATION_HEIGHT else 68.dp), enabled,
    container = if (prominent) PilotColors.primaryContainer else if (round) PilotColors.surfaceContainerHigh else PilotColors.surfaceContainer,
    content = if (prominent) PilotColors.onPrimaryContainer else PilotColors.onSurface,
    text = text,
    idleCorner = if (round) 38.dp else 24.dp, pressedCorner = if (round) 18.dp else 34.dp,
    iconSize = if (round) 36.dp else if (text != null) 24.dp else 32.dp,
)

/** Dwa klawisze w jednym wysokim: góra dodaje, dół odejmuje. Łatwo trafić bez patrzenia. */
@Composable
private fun Rocker(input: RemoteInput, enabled: Boolean, label: Int, up: Triple<Int, Int, Int>, down: Triple<Int, Int, Int>, modifier: Modifier = Modifier) =
    Box(modifier.clip(RoundedCornerShape(38.dp)).background(PilotColors.surfaceContainer), Alignment.Center) {
        Column {
            listOf(up, down).forEach { (icon, name, code) ->
                RemoteKey(icon, t(name), { input.press(code) }, { input.release(code) }, Modifier.weight(1f).fillMaxWidth(), enabled, idleCorner = 0.dp, pressedCorner = 30.dp, iconSize = 34.dp)
            }
        }
        Text(t(label), style = MaterialTheme.typography.labelMedium, color = PilotColors.onSurfaceVariant, maxLines = 1)
    }

@Composable
private fun MediaKeys(input: RemoteInput, enabled: Boolean) {
    Row(Modifier.height(ROCKER_HEIGHT), Arrangement.spacedBy(8.dp)) {
        Rocker(
            input, enabled, R.string.volume, Triple(Icons.drawable.ic_volume_up, R.string.key_volume_up, Keys.VOLUME_UP),
            Triple(Icons.drawable.ic_volume_down, R.string.key_volume_down, Keys.VOLUME_DOWN), Modifier.weight(1f).fillMaxHeight(),
        )
        Column(Modifier.weight(1.3f), Arrangement.spacedBy(8.dp)) {
            HoldKey(input, Icons.drawable.ic_play_pause, R.string.key_play, Keys.PLAY_PAUSE, enabled, Modifier.weight(1f).fillMaxWidth(), round = true, prominent = true)
            HoldKey(input, Icons.drawable.ic_volume_off, R.string.key_mute, Keys.MUTE, enabled, Modifier.weight(1f).fillMaxWidth(), round = true)
        }
        Rocker(
            input, enabled, R.string.seek, Triple(Icons.drawable.ic_fast_forward, R.string.key_forward, Keys.FAST_FORWARD),
            Triple(Icons.drawable.ic_fast_rewind, R.string.key_rewind, Keys.REWIND), Modifier.weight(1f).fillMaxHeight(),
        )
    }
}

/** Kontekstowe klawisze dopasowane do aktualnie uruchomionego odtwarzacza na TV (TiviMate, Spotify, YouTube itd.). */
@Composable
private fun PlayerControlsBar(
    player: TvPlayerInfo,
    input: RemoteInput,
    driver: InputDriver?,
    enabled: Boolean,
) {
    val (kindIcon, kindLabel) = when (player.kind) {
        TvPlayerKind.LIVE_TV -> Icons.drawable.ic_live_tv to R.string.player_kind_live
        TvPlayerKind.MUSIC -> Icons.drawable.ic_music_note to R.string.player_kind_music
        TvPlayerKind.VIDEO -> Icons.drawable.ic_movie to R.string.player_kind_video
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 4.dp),
            Arrangement.spacedBy(8.dp),
            Alignment.CenterVertically,
        ) {
            PilotIcon(kindIcon, null, Modifier.size(18.dp), PilotColors.primary)
            Text(player.name, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Tag(t(kindLabel))
        }
        when (player.kind) {
            TvPlayerKind.LIVE_TV -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                HoldKey(input, Icons.drawable.ic_keyboard_arrow_down, R.string.key_channel_down, Keys.CHANNEL_DOWN, enabled && driver?.supports(Keys.CHANNEL_DOWN) == true, Modifier.weight(1f), text = t(R.string.key_channel_down_short))
                HoldKey(input, Icons.drawable.ic_live_tv, R.string.key_guide, Keys.GUIDE, enabled && driver?.supports(Keys.GUIDE) == true, Modifier.weight(1f), text = t(R.string.key_guide_short))
                HoldKey(input, Icons.drawable.ic_keyboard_arrow_up, R.string.key_channel_up, Keys.CHANNEL_UP, enabled && driver?.supports(Keys.CHANNEL_UP) == true, Modifier.weight(1f), text = t(R.string.key_channel_up_short))
            }
            TvPlayerKind.MUSIC -> KeyRow(
                input, driver,
                Triple(Icons.drawable.ic_skip_previous, R.string.key_previous, Keys.PREVIOUS),
                Triple(Icons.drawable.ic_stop, R.string.key_stop, Keys.STOP),
                Triple(Icons.drawable.ic_skip_next, R.string.key_next, Keys.NEXT),
            )
            TvPlayerKind.VIDEO -> {
                val middle = if (driver?.supports(Keys.CAPTIONS) == true) Triple(Icons.drawable.ic_subtitles, R.string.key_captions, Keys.CAPTIONS)
                else Triple(Icons.drawable.ic_stop, R.string.key_stop, Keys.STOP)
                KeyRow(
                    input, driver,
                    Triple(Icons.drawable.ic_skip_previous, R.string.key_previous, Keys.PREVIOUS),
                    middle,
                    Triple(Icons.drawable.ic_skip_next, R.string.key_next, Keys.NEXT),
                )
            }
        }
    }
}

@Composable
private fun DpadPanel(
    input: RemoteInput,
    enabled: Boolean,
    adb: Boolean,
    wifiLinks: Boolean,
    activePlayer: TvPlayerInfo?,
    layout: LayoutSettings,
    driver: InputDriver?,
    room: Dp,
    wide: Boolean,
    onVoice: () -> Unit,
    listening: Boolean,
) {
    val size = (room - NAVIGATION_HEIGHT - ROCKER_HEIGHT - 36.dp).coerceIn(270.dp, 420.dp)
    if (wide) {
        // Telefon poziomo: D-pad pod jednym kciukiem, reszta pod drugim.
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Dpad(input, enabled, Modifier.width(room.coerceIn(220.dp, 420.dp)))
            Column(Modifier.weight(1f), Arrangement.spacedBy(12.dp)) {
                NavigationKeys(input, enabled, onVoice, listening)
                MediaKeys(input, enabled)
            }
        }
    } else {
        Box(Modifier.fillMaxWidth(), Alignment.Center) { Dpad(input, enabled, Modifier.widthIn(max = size).fillMaxWidth()) }
        NavigationKeys(input, enabled, onVoice, listening)
        MediaKeys(input, enabled)
    }
    if (enabled && activePlayer != null) {
        PlayerControlsBar(activePlayer, input, driver, enabled)
    }
    if (layout.shortcuts) ShortcutGrid(enabled, adb, wifiLinks)
    var more by rememberSaveable { mutableStateOf(layout.moreKeys) }
    PillButton(t(if (more) R.string.fewer_keys else R.string.more_keys), { more = !more }, Modifier.fillMaxWidth())
    if (more) {
        KeyRow(input, driver, Triple(Icons.drawable.ic_skip_previous, R.string.key_previous, Keys.PREVIOUS), Triple(Icons.drawable.ic_stop, R.string.key_stop, Keys.STOP), Triple(Icons.drawable.ic_skip_next, R.string.key_next, Keys.NEXT))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            HoldKey(input, Icons.drawable.ic_keyboard_arrow_down, R.string.key_channel_down, Keys.CHANNEL_DOWN, driver?.supports(Keys.CHANNEL_DOWN) == true, Modifier.weight(1f), text = t(R.string.key_channel_down_short))
            HoldKey(input, Icons.drawable.ic_live_tv, R.string.key_guide, Keys.GUIDE, driver?.supports(Keys.GUIDE) == true, Modifier.weight(1f), text = t(R.string.key_guide_short))
            HoldKey(input, Icons.drawable.ic_keyboard_arrow_up, R.string.key_channel_up, Keys.CHANNEL_UP, driver?.supports(Keys.CHANNEL_UP) == true, Modifier.weight(1f), text = t(R.string.key_channel_up_short))
        }
        KeyRow(input, driver, Triple(Icons.drawable.ic_subtitles, R.string.key_captions, Keys.CAPTIONS), Triple(Icons.drawable.ic_language, R.string.key_audio_track, Keys.AUDIO_TRACK), Triple(Icons.drawable.ic_info, R.string.key_info, Keys.INFO))
        KeyRow(input, driver, Triple(Icons.drawable.ic_settings, R.string.key_settings, Keys.SETTINGS), Triple(Icons.drawable.ic_input, R.string.key_input, Keys.INPUT_SOURCE), Triple(Icons.drawable.ic_apps, R.string.key_apps, Keys.APP_SWITCH))
    }
}

@Composable
private fun KeyRow(input: RemoteInput, driver: InputDriver?, vararg keys: Triple<Int, Int, Int>) = Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    keys.forEach { (icon, label, code) -> HoldKey(input, icon, label, code, driver?.supports(code) == true, Modifier.weight(1f)) }
}

private enum class Direction(val code: Int, val label: Int, val icon: Int, val angle: Float) {
    UP(Keys.UP, R.string.key_up, Icons.drawable.ic_keyboard_arrow_up, 270f), DOWN(Keys.DOWN, R.string.key_down, Icons.drawable.ic_keyboard_arrow_down, 90f),
    LEFT(Keys.LEFT, R.string.key_left, Icons.drawable.ic_keyboard_arrow_left, 180f), RIGHT(Keys.RIGHT, R.string.key_right, Icons.drawable.ic_keyboard_arrow_right, 0f);

    companion object {
        /** Cała ćwiartka koła działa jak klawisz, więc nie trzeba trafiać w strzałkę. */
        fun of(x: Float, y: Float) = if (abs(x) > abs(y)) (if (x > 0) RIGHT else LEFT) else if (y > 0) DOWN else UP
    }
}

@Composable
fun Dpad(input: RemoteInput, enabled: Boolean, modifier: Modifier = Modifier) {
    var pressed by remember { mutableStateOf<Direction?>(null) }
    val highlight = PilotColors.primaryContainer
    val tick by rememberUpdatedState(rememberTick())
    Box(
        modifier.aspectRatio(1f).clip(CircleShape).background(PilotColors.surfaceContainer).alpha(if (enabled) 1f else 0.38f)
            .drawBehind { pressed?.let { drawArc(highlight, it.angle - 45f, 90f, useCenter = true) } }
            .pointerInput(enabled, input) {
                if (!enabled) return@pointerInput
                awaitEachGesture {
                    val down = awaitFirstDown()
                    val direction = Direction.of(down.position.x - size.width / 2f, down.position.y - size.height / 2f)
                    down.consume()
                    pressed = direction
                    tick()
                    input.press(direction.code)
                    try {
                        // Palec może zsunąć się poza klawisz. Liczy się dopiero oderwanie od ekranu.
                        while (awaitPointerEvent().changes.onEach { it.consume() }.any { it.pressed }) Unit
                    } finally {
                        input.release(direction.code)
                        pressed = null
                    }
                }
            },
        Alignment.Center,
    ) {
        Direction.entries.forEach { d ->
            val color by animateColorAsState(if (pressed == d) PilotColors.onPrimaryContainer else PilotColors.onSurface, label = "strzałka")
            val alignment = when (d) {
                Direction.UP -> Alignment.TopCenter
                Direction.DOWN -> Alignment.BottomCenter
                Direction.LEFT -> Alignment.CenterStart
                Direction.RIGHT -> Alignment.CenterEnd
            }
            val label = t(d.label)
            Box(
                Modifier.align(alignment).padding(10.dp).size(72.dp).semantics {
                    contentDescription = label
                    onClick { input.click(d.code); true }
                },
                Alignment.Center,
            ) { PilotIcon(d.icon, null, Modifier.size(52.dp), color) }
        }
        RemoteKey(
            null, t(R.string.key_ok), { input.press(Keys.OK) }, { input.release(Keys.OK) }, Modifier.fillMaxSize(0.44f), enabled,
            PilotColors.primary, PilotColors.onPrimary, t(R.string.key_ok), idleCorner = 40.dp, pressedCorner = 64.dp,
            textStyle = MaterialTheme.typography.headlineLarge.copy(fontWeight = FontWeight.Bold),
        )
    }
}

@Composable
private fun TouchpadPanel(input: RemoteInput, enabled: Boolean, room: Dp, onVoice: () -> Unit, listening: Boolean) {
    val mouseAvailable = rememberRemote()?.driver?.supportsMouse == true
    var preferMouse by rememberSaveable { mutableStateOf(false) }
    val mouse = preferMouse && mouseAvailable
    if (mouseAvailable) Segments(listOf(false to t(R.string.touch_gestures), true to t(R.string.touch_mouse)), mouse, { preferMouse = it })
    val label = t(R.string.mode_touchpad)
    Box(
        Modifier.fillMaxWidth().height((room - NAVIGATION_HEIGHT - 68.dp - 36.dp - (if (mouseAvailable) SEGMENTS_HEIGHT + 12.dp else 0.dp)).coerceAtLeast(300.dp)).clip(MaterialTheme.shapes.large).background(PilotColors.surfaceContainer).alpha(if (enabled) 1f else 0.38f)
            .semantics { contentDescription = label }
            .pointerInput(enabled, mouse) { if (enabled) touchpad(input, mouse) },
        Alignment.Center,
    ) {
        Column(Modifier.padding(24.dp), Arrangement.spacedBy(6.dp), Alignment.CenterHorizontally) {
            PilotIcon(if (mouse) Icons.drawable.ic_mouse else Icons.drawable.ic_touch_app, null, tint = PilotColors.onSurfaceVariant)
            Text(t(if (mouse) R.string.touch_help_mouse else R.string.touch_help_gestures), color = PilotColors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
        }
    }
    NavigationKeys(input, enabled, onVoice, listening)
    KeyRow(input, rememberRemote()?.driver, Triple(Icons.drawable.ic_volume_down, R.string.key_volume_down, Keys.VOLUME_DOWN), Triple(Icons.drawable.ic_play_pause, R.string.key_play, Keys.PLAY_PAUSE), Triple(Icons.drawable.ic_volume_up, R.string.key_volume_up, Keys.VOLUME_UP))
}

private const val LONG_PRESS_MS = 450L

/**
 * Jeden palec: mysz albo przesunięcia zamieniane na strzałki. Dwa palce: przewijanie, a stuknięcie to Wstecz.
 * Stuknięcie jest kliknięciem, przytrzymanie długim kliknięciem; w trybie myszy pozwala też przeciągać.
 */
private suspend fun PointerInputScope.touchpad(input: RemoteInput, mouse: Boolean) {
    val step = 52.dp.toPx()
    val scrollStep = 34.dp.toPx()
    val slop = viewConfiguration.touchSlop
    awaitEachGesture {
        val first = awaitFirstDown()
        first.consume()
        val start = System.nanoTime()
        var last = first.position
        var travelled = 0f
        var rest = Offset.Zero
        var scroll = 0f
        var fingers = 1
        var holding = false
        try {
            while (true) {
                val waitMs = LONG_PRESS_MS - (System.nanoTime() - start) / 1_000_000
                val event = if (!holding && fingers == 1 && travelled < slop && waitMs > 0) {
                    try {
                        withTimeout(waitMs) { awaitPointerEvent() }
                    } catch (_: PointerEventTimeoutCancellationException) {
                        holding = true
                        if (mouse) input.mouseButton(true) else input.press(Keys.OK)
                        continue
                    }
                } else awaitPointerEvent()
                event.changes.forEach { it.consume() }
                val down = event.changes.filter { it.pressed }
                if (down.isEmpty()) break
                if (down.size > fingers) {
                    fingers = down.size
                    last = down[0].position
                    continue
                }
                // Po oderwaniu jednego z dwóch palców pozostały nie ma już przesuwać kursora.
                if (down.size < fingers) continue
                val movement = if (fingers == 1) down[0].position - last else down.fold(Offset.Zero) { sum, c -> sum + c.positionChange() } / down.size.toFloat()
                last = down[0].position
                travelled += hypot(movement.x, movement.y)
                if (travelled < slop) continue
                if (fingers >= 2) {
                    scroll += movement.y
                    if (mouse) {
                        input.scroll(-movement.y / scrollStep)
                    } else while (abs(scroll) >= scrollStep) {
                        input.click(if (scroll > 0) Keys.UP else Keys.DOWN)
                        scroll -= scrollStep * sign(scroll)
                    }
                } else if (mouse) {
                    // Szybki ruch niesie kursor dalej, a wolny pozwala trafić w mały cel.
                    val speed = hypot(movement.x, movement.y) / density
                    val gain = (0.7f + speed / 9f).coerceAtMost(3.2f) / density * 1.6f
                    input.moveMouse(movement.x * gain, movement.y * gain)
                } else if (!holding) {
                    rest += movement
                    while (hypot(rest.x, rest.y) >= step) {
                        val direction = Direction.of(rest.x, rest.y)
                        input.click(direction.code)
                        rest = when (direction) {
                            Direction.LEFT, Direction.RIGHT -> Offset(rest.x - step * sign(rest.x), 0f)
                            Direction.UP, Direction.DOWN -> Offset(0f, rest.y - step * sign(rest.y))
                        }
                    }
                }
            }
            if (!holding && travelled < slop) when {
                fingers >= 2 -> input.click(Keys.BACK)
                mouse -> { input.mouseButton(true); input.mouseButton(false) }
                else -> input.click(Keys.OK)
            }
        } finally {
            if (holding) if (mouse) input.mouseButton(false) else input.release(Keys.OK)
        }
    }
}

/** Skróty z klawiszem działają każdą drogą, linki też po Wi-Fi (APP_LINK), a aplikacje i shell wymagają ADB. */
@Composable
private fun ShortcutGrid(remoteEnabled: Boolean, adb: Boolean, wifiLinks: Boolean) {
    val graph = LocalGraph.current
    val shortcuts by remember { graph.database.tools().shortcuts() }.collectAsStateWithLifecycle(emptyList())
    var editing by remember { mutableStateOf<RemoteShortcut?>(null) }
    var arranging by remember { mutableStateOf(false) }
    val actions = shortcuts.map { s ->
        val active = when {
            arranging -> true
            s.type == ShortcutType.KEY -> remoteEnabled
            s.type == ShortcutType.INTENT && ':' in s.value -> adb || wifiLinks
            else -> adb
        }
        Quick(if (arranging) Icons.drawable.ic_edit else s.type.icon, s.label, enabled = active) {
            if (arranging) {
                editing = s
                arranging = false
            } else graph.launch { graph.runShortcut(s) }
        }
    } + Quick(Icons.drawable.ic_add, t(R.string.add_shortcut), enabled = remoteEnabled) {
        editing = RemoteShortcut(label = "", type = if (adb) ShortcutType.APP else ShortcutType.INTENT, value = "")
    } + (if (shortcuts.isEmpty()) emptyList() else listOf(Quick(if (arranging) Icons.drawable.ic_check else Icons.drawable.ic_edit, t(if (arranging) R.string.done else R.string.edit_shortcuts), enabled = true) { arranging = !arranging }))
    QuickGrid(actions, adb)
    editing?.let { ShortcutSheet(it) { editing = null } }
}
