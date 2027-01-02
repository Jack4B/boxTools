package io.github.jack4b.leelboxpilot.feature

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import io.github.jack4b.leelboxpilot.AppGraph
import io.github.jack4b.leelboxpilot.EventKind
import io.github.jack4b.leelboxpilot.R
import io.github.jack4b.leelboxpilot.adb.shell
import io.github.jack4b.leelboxpilot.data.LinkState
import io.github.jack4b.leelboxpilot.data.TvLink
import io.github.jack4b.leelboxpilot.design.*
import io.github.jack4b.leelboxpilot.redeploy
import io.github.jack4b.leelboxpilot.tools.AppCommands
import io.github.jack4b.leelboxpilot.tools.DiskSpace
import io.github.jack4b.leelboxpilot.tools.Backdoor
import io.github.jack4b.leelboxpilot.tools.DeviceModule
import io.github.jack4b.leelboxpilot.tools.LiveStats
import io.github.jack4b.leelboxpilot.tools.StatsSample
import io.github.jack4b.leelboxpilot.ui.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.IOException
import java.text.NumberFormat
import io.github.jack4b.leelboxpilot.design.R as Icons

data class DashboardState(
    val stats: LiveStats? = null,
    /** Ostatnie 5 minut, pomiar co 2 s. `null` to przerwa w połączeniu. */
    val history: List<LiveStats?> = emptyList(),
    val needsSnapshot: Boolean = false,
)

class DashboardViewModel(graph: AppGraph) : PilotViewModel(graph) {
    val state = MutableStateFlow(DashboardState())
    val events = graph.database.tools().events().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val macros = graph.macros.macros.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    init {
        onLink { link ->
            if (link != null) {
                state.value = state.value.copy(needsSnapshot = graph.snapshots.base(link) == null)
            }
        }
        viewModelScope.launch {
            // Czytamy tylko wtedy, gdy ktoś patrzy na pulpit.
            combine(state.subscriptionCount.map { it > 0 }, graph.link.state) { visible, link -> (link as? LinkState.Connected)?.link.takeIf { visible } }
                .distinctUntilChanged().collectLatest { link ->
                    while (link != null && !link.connection.isClosed) {
                        try {
                            poll(link)
                        } catch (_: IOException) {
                            delay(PERIOD_MS)
                        }
                    }
                }
        }
    }

    private suspend fun poll(link: TvLink) {
        var previous = StatsSample.read(link.connection)
        if (state.value.history.isNotEmpty()) push(null)
        while (true) {
            delay(PERIOD_MS)
            val current = StatsSample.read(link.connection)
            val stats = LiveStats.between(previous, current)
            previous = current
            push(stats)
        }
    }

    private fun push(stats: LiveStats?) {
        state.value = state.value.let { it.copy(stats = stats ?: it.stats, history = (it.history + stats).takeLast(HISTORY)) }
    }

    fun takeSnapshot() = act {
        graph.snapshots.take()
        state.value = state.value.copy(needsSnapshot = false)
        graph.message(R.string.snapshot_done)
    }

    fun clearCache() = graph.operations.start(graph.app.getString(R.string.op_clearing_cache)) {
        val connection = graph.requireLink().connection
        fun free(text: String) = DiskSpace.parse(text)?.free ?: 0
        val before = free(connection.shell("df -k /data").stdout)
        graph.run(AppCommands.TRIM_CACHES, 120_000)
        val freed = (free(connection.shell("sync; df -k /data").stdout) - before).coerceAtLeast(0)
        val text = graph.app.bytes(freed)
        graph.event(EventKind.CACHE, text)
        if (freed > 0) graph.message(R.string.cache_freed, text) else graph.message(R.string.cache_already_clean)
    }

    fun redeploy() = act { graph.redeploy(grantPermissions = false) }

    companion object {
        const val PERIOD_MS = 2_000L
        const val HISTORY = 150
    }
}

/** Karty Pulpitu, które można schować. Ostrzeżenia i propozycje pokazują się zawsze. */
enum class DashboardCard(val label: Int) { STATS(R.string.card_stats), TILES(R.string.card_tiles), ACTIONS(R.string.quick_actions), EVENTS(R.string.recent_events) }

@Composable
fun DashboardScreen(navigator: Navigator, onInstall: () -> Unit) {
    val graph = LocalGraph.current
    val link by graph.link.state.collectAsStateWithLifecycle()
    val settings by graph.appSettings.collectAsStateWithLifecycle()
    // Bez zapamiętanej przystawki pierwszym ekranem jest wyszukiwanie.
    if (link.profile == null) {
        ConnectScreen(null) { navigator.open(Route.Settings) }
        return
    }
    val model = pilotViewModel { DashboardViewModel(it) }
    val state by model.state.collectAsStateWithLifecycle()
    val events by model.events.collectAsStateWithLifecycle()
    val macros by model.macros.collectAsStateWithLifecycle()
    val connected = link as? LinkState.Connected
    val threats by graph.threats.collectAsStateWithLifecycle()
    val nowPlaying by graph.nowPlaying.state.collectAsStateWithLifecycle()
    val context = LocalContext.current

    Column(Modifier.fillMaxSize()) {
        ScreenHeader(t(R.string.tab_dashboard)) { IconAction(Icons.drawable.ic_settings, t(R.string.settings), { navigator.open(Route.Settings) }) }
        ScreenList {
            item("device") { DeviceCard(link) { navigator.open(Route.Connect) } }
            if (connected == null) item("offline") { OfflineBanner({ navigator.open(Route.Connect) }) }
            val activeSession = nowPlaying?.takeIf { settings?.nowPlaying?.showOnDashboard == true }
            if (connected != null && activeSession != null) {
                item("now-playing") {
                    NowPlayingDashboardCard(
                        session = activeSession,
                        onOpen = graph.nowPlaying::openSheet,
                        onTogglePlay = {
                            graph.input.click(io.github.jack4b.leelboxpilot.tools.Keys.PLAY_PAUSE)
                            graph.nowPlaying.refreshSoon()
                        },
                    )
                }
            }
            val active = threats.filter { it.state == Backdoor.State.ACTIVE }
            if (connected != null && active.isNotEmpty()) item("threat") {
                val confirmed = active.any { it.sample != null }
                Banner(t(if (confirmed) R.string.threat_title else R.string.threat_maybe_title), text = t(R.string.threat_text, active.first().packageName), tone = Tone.ERROR, icon = Icons.drawable.ic_shield, actions = {
                    PillButton(t(R.string.threat_open), { navigator.openOn(Tab.TOOLS, Route.Security) }, primary = true)
                })
            }
            if (connected != null && state.needsSnapshot) {
                item("snapshot") {
                    Banner(t(R.string.snapshot_offer_title), text = t(R.string.snapshot_offer_text), icon = Icons.drawable.ic_shield, actions = {
                        PillButton(t(R.string.snapshot_create), { model.takeSnapshot() }, primary = true)
                    })
                }
            }
            if (connected != null && settings?.helperAllowed == null) item("helper") { HelperOffer() }
            if (connected != null) DeviceModule.entries.filter { it.id in settings?.modules.orEmpty() }.forEach { module ->
                item(module.id) {
                    val matches = module.matches(connected.link.specs)
                    Banner(t(if (matches) R.string.module_ok else R.string.module_mismatch, module.device), text = t(if (matches) module.hint else R.string.module_mismatch_text), icon = Icons.drawable.ic_info, actions = {
                        PillButton(t(R.string.tool_security), { navigator.openOn(Tab.TOOLS, Route.Security) })
                        PillButton(t(R.string.developer_options), { navigator.openOn(Tab.TOOLS, Route.System) })
                    })
                }
            }
            state.stats?.let { stats ->
                if (stats.memory.total > 0 && stats.memory.available < stats.memory.total / 8) {
                    item("memory") {
                        Banner(t(R.string.low_memory_title), text = t(R.string.low_memory_text, bytes(stats.memory.available)), tone = Tone.WARNING, actions = {
                            PillButton(t(R.string.see_what), { navigator.openOn(Tab.TOOLS, Route.Memory) })
                        })
                    }
                }
            }
            fun shows(card: DashboardCard) = card.name !in settings?.layout?.hiddenCards.orEmpty()
            if (shows(DashboardCard.STATS)) item("stats") { StatsCard(state) }
            if (shows(DashboardCard.TILES)) item("tiles") { StatTiles(state.stats) }
            if (shows(DashboardCard.ACTIONS)) item("quick") { SectionTitle(t(R.string.quick_actions)) }
            if (shows(DashboardCard.ACTIONS)) item("actions") {
                val pinned = macros.filter { it.onDashboard }.take(6)
                val actions = buildList {
                    add(Quick(Icons.drawable.ic_cast, t(R.string.media_short), enabled = true) { navigator.open(Route.MediaCast) })
                    add(Quick(Icons.drawable.ic_photo_camera, t(R.string.screenshot)) { graph.capture.screenshot() })
                    add(Quick(Icons.drawable.ic_videocam, t(R.string.record)) { graph.capture.record() })
                    add(Quick(Icons.drawable.ic_cleaning_services, t(R.string.clear_cache)) { model.clearCache() })
                    add(Quick(Icons.drawable.ic_replay, t(R.string.redeploy)) { model.redeploy() })
                    add(Quick(Icons.drawable.ic_download, t(R.string.install)) { onInstall() })
                    add(Quick(Icons.drawable.ic_bug_report, t(R.string.qa_report)) { navigator.openOn(Tab.TOOLS, Route.Qa()) })
                    pinned.forEach { m -> add(Quick(macroIcon(m.macro.icon), m.macro.name) { graph.macroRequests.tryEmit(m.id) }) }
                }
                QuickGrid(actions, connected != null)
            }
            if (events.isNotEmpty() && shows(DashboardCard.EVENTS)) {
                item("events-title") { SectionTitle(t(R.string.recent_events)) }
                item("events") {
                    PilotCard(padding = PaddingValues(horizontal = 20.dp, vertical = 12.dp)) {
                        events.forEach { event ->
                            val kind = EventKind.entries.firstOrNull { it.name == event.kind } ?: return@forEach
                            Row(Modifier.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(t(kind.text, event.subject), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                                Spacer(Modifier.width(12.dp))
                                Text(context.ago(event.time), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DeviceCard(state: LinkState, onClick: () -> Unit) {
    val profile = state.profile ?: return
    val specs = (state as? LinkState.Connected)?.link?.specs
    val scheme = MaterialTheme.colorScheme
    PilotCard(color = scheme.primaryContainer, contentColor = scheme.onPrimaryContainer, onClick = onClick) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            ProfileIcon(profile, Modifier.size(60.dp))
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text(profile.name.ifEmpty { profile.host }, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    if (specs != null) t(R.string.device_line, specs.androidRelease, specs.sdk, t(if (specs.is32Bit) R.string.bits_32 else R.string.bits_64)) else "${profile.host}:${profile.port}",
                    style = MaterialTheme.typography.bodyMedium, color = scheme.onPrimaryContainer.copy(alpha = 0.8f),
                )
            }
            PilotIcon(if (specs != null) Icons.drawable.ic_check else Icons.drawable.ic_link_off, t(if (specs != null) R.string.state_connected else R.string.state_disconnected))
        }
        if (specs != null) {
            val tag = scheme.surface.copy(alpha = 0.28f)
            FlowRow(Modifier.padding(top = 16.dp), Arrangement.spacedBy(8.dp), Arrangement.spacedBy(8.dp)) {
                listOf(specs.abis.firstOrNull().orEmpty(), t(R.string.ram_amount, "${roundRam(specs.ramBytes)} GB"), "${profile.host}:${profile.port}").filter { it.isNotEmpty() }
                    .forEach { Tag(it, container = tag, content = scheme.onPrimaryContainer) }
            }
        }
    }
}

/** Jądro rezerwuje część pamięci, więc 3,7 GB w systemie to kość 4 GB. */
private fun roundRam(value: Long): Long {
    val gigabyte = 1_000_000_000L
    return ((value + gigabyte * 6 / 10) / gigabyte).coerceAtLeast(1)
}

private val oneDecimal get() = NumberFormat.getNumberInstance().apply { maximumFractionDigits = 1; minimumFractionDigits = 1 }

@Composable
private fun StatsCard(state: DashboardState) = PilotCard {
    val stats = state.stats
    val scheme = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth()) {
        BigNumber(t(R.string.processor), stats?.let { NumberFormat.getIntegerInstance().format(it.cpuPercent) }, "%", scheme.primary, Modifier.weight(1f))
        BigNumber(
            t(R.string.memory), stats?.let { oneDecimal.format(it.memory.used / 1e9) }, stats?.let { t(R.string.of_gigabytes, oneDecimal.format(it.memory.total / 1e9)) }.orEmpty(),
            scheme.accent, Modifier.weight(1.4f),
        )
    }
    Spacer(Modifier.height(16.dp))
    TimeChart(
        listOf(
            Series(state.history.map { it?.let { s -> 100f * s.memory.used / s.memory.total.coerceAtLeast(1) } }, scheme.accent),
            Series(state.history.map { it?.cpuPercent }, scheme.primary, filled = true),
        ),
        100f, DashboardViewModel.HISTORY, t(R.string.chart_description),
    )
    Row(Modifier.fillMaxWidth().padding(top = 6.dp), Arrangement.SpaceBetween) {
        Text(t(R.string.five_minutes_ago), style = MaterialTheme.typography.labelMedium, color = scheme.onSurfaceVariant)
        Text(t(R.string.now), style = MaterialTheme.typography.labelMedium, color = scheme.onSurfaceVariant)
    }
    if (stats != null && stats.coresPercent.isNotEmpty()) {
        Text(t(R.string.cores), Modifier.padding(top = 14.dp, bottom = 8.dp), style = MaterialTheme.typography.labelMedium, color = scheme.onSurfaceVariant)
        CoreBars(stats.coresPercent.map { it / 100 }, stats.coresPercent.mapIndexed { i, v -> "${i + 1}: ${v.toInt()}%" }.joinToString())
    }
}

@Composable
private fun BigNumber(label: String, value: String?, unit: String, color: Color, modifier: Modifier) = Column(modifier) {
    Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    if (value == null) {
        Box(Modifier.padding(vertical = 8.dp).size(96.dp, 34.dp).shimmer())
    } else {
        Text(
            buildAnnotatedString {
                append(value)
                withStyle(SpanStyle(fontSize = 16.sp)) { append(unit) }
            },
            color = color, style = MaterialTheme.typography.displaySmall, maxLines = 1,
        )
    }
}

@Composable
private fun StatTiles(stats: LiveStats?) {
    val scheme = MaterialTheme.colorScheme
    val disk = stats?.disk
    val temperature = stats?.temperature
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(Modifier.height(IntrinsicSize.Min), Arrangement.spacedBy(12.dp)) {
            StatTile(t(R.string.storage), disk?.let { t(R.string.progress_of, bytes(it.used), bytes(it.total)) }, stats == null, Modifier.weight(1f)) {
                if (disk != null) Meter(disk.used.toFloat() / disk.total.coerceAtLeast(1), scheme.primary)
            }
            StatTile(t(R.string.temperature), temperature?.let { t(R.string.degrees, it.celsius.toInt()) }, stats == null, Modifier.weight(1f)) {
                if (temperature != null) Meter((temperature.celsius - 20) / 75, if (temperature.celsius >= 85) scheme.error else scheme.accent)
            }
        }
        Row(Modifier.height(IntrinsicSize.Min), Arrangement.spacedBy(12.dp)) {
            StatTile(t(R.string.network), stats?.let { t(R.string.traffic, speed(it.receivedPerSecond), speed(it.sentPerSecond)) }, stats == null, Modifier.weight(1f))
            StatTile(t(R.string.uptime), stats?.let { duration(it.uptimeSeconds) }, stats == null, Modifier.weight(1f))
        }
    }
}

@Composable
private fun StatTile(label: String, value: String?, loading: Boolean, modifier: Modifier, meter: @Composable () -> Unit = {}) =
    PilotCard(modifier.fillMaxHeight(), padding = PaddingValues(18.dp)) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (loading) Box(Modifier.padding(vertical = 5.dp).size(90.dp, 16.dp).shimmer())
        else Text(value ?: t(R.string.not_available), Modifier.padding(bottom = 10.dp), style = MaterialTheme.typography.titleMedium)
        meter()
    }

class Quick(val icon: Int, val label: String, val enabled: Boolean? = null, val onClick: () -> Unit)

@Composable
fun QuickGrid(actions: List<Quick>, enabled: Boolean, columns: Int = 3) = Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    actions.chunked(columns).forEach { row ->
        Row(Modifier.height(IntrinsicSize.Min), Arrangement.spacedBy(8.dp)) {
            row.forEach { action ->
                val active = action.enabled ?: enabled
                Surface(
                    action.onClick, Modifier.weight(1f).fillMaxHeight().heightIn(min = 84.dp), active, MaterialTheme.shapes.large,
                    MaterialTheme.colorScheme.surfaceContainer, MaterialTheme.colorScheme.onSurface.copy(alpha = if (active) 1f else 0.4f),
                ) {
                    Column(Modifier.padding(horizontal = 8.dp, vertical = 14.dp), Arrangement.spacedBy(6.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
                        PilotIcon(action.icon, null, tint = MaterialTheme.colorScheme.primary.copy(alpha = if (active) 1f else 0.4f))
                        Text(action.label, style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
        }
    }
}

/** Zgoda na program działający na TV. Bez niej aplikacja działa dalej, tylko skromniej. */
@Composable
fun HelperOffer(modifier: Modifier = Modifier) {
    var details by remember { mutableStateOf(false) }
    val graph = LocalGraph.current
    Banner(t(R.string.helper_offer_title), modifier, t(R.string.helper_offer_text), icon = Icons.drawable.ic_keyboard, actions = {
        PillButton(t(R.string.helper_see), { details = true }, primary = true)
        PillButton(t(R.string.not_now), { graph.launch { graph.settings.setHelperAllowed(false) } })
    })
    if (details) HelperSheet { details = false }
}

@Composable
fun HelperSheet(onDismiss: () -> Unit) = PilotSheet(onDismiss, t(R.string.helper_title)) {
    val graph = LocalGraph.current
    Text(t(R.string.helper_what), style = MaterialTheme.typography.bodyLarge)
    PilotCard {
        listOf(R.string.helper_gain_1, R.string.helper_gain_2, R.string.helper_gain_3, R.string.helper_gain_4).forEach { Bullet(Icons.drawable.ic_check, t(it)) }
    }
    PilotCard {
        listOf(R.string.helper_fact_1, R.string.helper_fact_2, R.string.helper_fact_3).forEach { Bullet(Icons.drawable.ic_info, t(it)) }
    }
    ButtonRow(Modifier.fillMaxWidth()) {
        PillButton(t(R.string.no_thanks), { graph.launch { graph.settings.setHelperAllowed(false) }; onDismiss() }, Modifier.weight(1f))
        PillButton(t(R.string.turn_on), { graph.launch { graph.settings.setHelperAllowed(true) }; onDismiss() }, Modifier.weight(1f), primary = true)
    }
}

@Composable
fun Bullet(icon: Int, text: String) = Row(Modifier.padding(vertical = 6.dp)) {
    PilotIcon(icon, null, Modifier.size(22.dp), MaterialTheme.colorScheme.primary)
    Spacer(Modifier.width(12.dp))
    Text(text, style = MaterialTheme.typography.bodyMedium)
}
