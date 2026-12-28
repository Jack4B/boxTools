package io.github.jack4b.leelboxpilot.feature

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.jack4b.leelboxpilot.AppGraph
import io.github.jack4b.leelboxpilot.MacroCenter
import io.github.jack4b.leelboxpilot.R
import io.github.jack4b.leelboxpilot.design.*
import io.github.jack4b.leelboxpilot.tools.Codec
import io.github.jack4b.leelboxpilot.tools.DisplayReport
import io.github.jack4b.leelboxpilot.tools.HdrType
import io.github.jack4b.leelboxpilot.tools.LinkType
import io.github.jack4b.leelboxpilot.tools.Media
import io.github.jack4b.leelboxpilot.tools.NetworkReport
import io.github.jack4b.leelboxpilot.tools.batch
import io.github.jack4b.leelboxpilot.ui.*
import java.text.NumberFormat
import kotlinx.coroutines.flow.MutableStateFlow
import io.github.jack4b.leelboxpilot.design.R as Icons

class NetworkViewModel(graph: AppGraph) : PilotViewModel(graph) {
    val report = MutableStateFlow<NetworkReport?>(null)
    val previous = MutableStateFlow<NetworkReport?>(null)
    val isRunning = MutableStateFlow(false)

    init {
        onLink { link -> if (link != null && report.value == null) measure() }
    }

    fun measure() = act {
        isRunning.value = true
        try {
            val next = MacroCenter.readNetwork(graph.requireLink())
            // Po przepięciu kabla pokazujemy poprzedni wynik obok, bo o to porównanie chodzi.
            report.value?.takeIf { it.active != next.active }?.let { previous.value = it }
            report.value = next
        } finally {
            isRunning.value = false
        }
    }
}

@Composable
fun NetworkScreen(onBack: () -> Unit) {
    val model = pilotViewModel { NetworkViewModel(it) }
    val report by model.report.collectAsStateWithLifecycle()
    val previous by model.previous.collectAsStateWithLifecycle()
    val running by model.isRunning.collectAsStateWithLifecycle()
    val isOffline = rememberLink() == null
    Column(Modifier.fillMaxSize()) {
        ScreenHeader(t(R.string.tool_network), onBack = onBack, backLabel = t(R.string.key_back)) {
            IconAction(Icons.drawable.ic_refresh, t(R.string.measure_again), { model.measure() }, enabled = !running && !isOffline)
        }
        ScreenList {
            if (isOffline) item { OfflineBanner(onBack) }
            val current = report
            if (current == null) item { SkeletonRows(4) } else {
                item { NetworkCard(current) }
                item { Banner(t(networkAdvice(current)), tone = if (networkAdvice(current) == R.string.net_good) Tone.INFO else Tone.WARNING) }
                previous?.let { item { SectionTitle(t(R.string.previous_result)) }; item { NetworkCard(it) } }
                item { Text(t(R.string.net_compare_hint), Modifier.padding(8.dp), style = MaterialTheme.typography.bodyMedium, color = PilotColors.onSurfaceVariant) }
                item { PillButton(t(if (running) R.string.measuring else R.string.measure_again), { model.measure() }, Modifier.fillMaxWidth(), Icons.drawable.ic_speed, enabled = !running, primary = true) }
            }
        }
    }
}

/** Progi dla strumienia 4K: łącze ma mieć zapas, a sieć domowa opóźnienie w pojedynczych milisekundach. */
fun networkAdvice(r: NetworkReport): Int = when {
    (r.ping?.lossPercent ?: 0) >= 20 -> R.string.net_loss
    r.active == LinkType.ETHERNET && (r.ethernetMbps ?: 1000) <= 100 -> R.string.net_slow_cable
    r.active == LinkType.WIFI && r.wifi != null && r.wifi!!.frequencyMhz < 3_000 -> R.string.net_24ghz
    r.active == LinkType.WIFI && r.wifi != null && r.wifi!!.rssi < -70 -> R.string.net_weak
    (r.ping?.averageMs ?: 0f) > 30 -> R.string.net_latency
    else -> R.string.net_good
}

@Composable
private fun NetworkCard(r: NetworkReport) = PilotCard {
    val wifi = r.wifi
    Row(verticalAlignment = Alignment.CenterVertically) {
        IconTile(if (r.active == LinkType.WIFI) Icons.drawable.ic_wifi else Icons.drawable.ic_lan)
        Text(
            when (r.active) { LinkType.ETHERNET -> "Ethernet"; LinkType.WIFI -> wifi?.generation ?: "Wi-Fi"; LinkType.OTHER -> r.interfaceName.ifEmpty { t(R.string.not_available) } },
            Modifier.padding(start = 16.dp), style = MaterialTheme.typography.headlineSmall,
        )
    }
    Column(Modifier.padding(top = 12.dp)) {
        if (r.active == LinkType.ETHERNET) TableRow(t(R.string.link_speed), r.ethernetMbps?.let { "$it Mb/s" } ?: t(R.string.not_available), "")
        if (r.active == LinkType.WIFI && wifi != null) {
            TableRow(t(R.string.link_speed), "↓ ${wifi.rxMbps} · ↑ ${wifi.txMbps} Mb/s", "")
            TableRow(t(R.string.signal), "${wifi.rssi} dBm", "")
            TableRow(t(R.string.band), when { wifi.frequencyMhz >= 5_925 -> "6 GHz"; wifi.frequencyMhz >= 4_900 -> "5 GHz"; else -> "${NumberFormat.getNumberInstance().format(2.4)} GHz" }, "")
        }
        r.ping?.let {
            TableRow(t(R.string.router_latency), t(R.string.latency_value, it.averageMs, it.maxMs), "")
            TableRow(t(R.string.packet_loss), "${it.lossPercent}%", "")
        }
        TableRow(t(R.string.ip_address), r.address, "")
    }
}

class CodecsViewModel(graph: AppGraph) : PilotViewModel(graph) {
    val display = MutableStateFlow<DisplayReport?>(null)
    val codecs = MutableStateFlow<List<Codec>?>(null)

    init {
        onLink { link ->
            if (link != null) {
                val (d, c) = link.connection.batch(Media.DISPLAY, Media.CODECS)
                display.value = Media.parseDisplay(d)
                codecs.value = Media.parseCodecs(c)
            }
        }
    }
}

/** Formaty, o które pyta się najczęściej, z nazwą zrozumiałą bez znajomości typów MIME. */
private val VIDEO = listOf(
    "video/av01" to "AV1", "video/hevc" to "H.265 / HEVC", "video/avc" to "H.264 / AVC", "video/x-vnd.on2.vp9" to "VP9",
    "video/dolby-vision" to "Dolby Vision", "video/mpeg2" to "MPEG-2", "video/x-vnd.on2.vp8" to "VP8",
)
private val AUDIO = listOf(
    "audio/ac3" to "Dolby Digital (AC-3)", "audio/eac3" to "Dolby Digital Plus", "audio/eac3-joc" to "Dolby Atmos (DD+)", "audio/ac4" to "Dolby AC-4",
    "audio/vnd.dts" to "DTS", "audio/mp4a-latm" to "AAC", "audio/opus" to "Opus", "audio/flac" to "FLAC",
)

@Composable
fun CodecsScreen(onBack: () -> Unit) {
    val model = pilotViewModel { CodecsViewModel(it) }
    val display by model.display.collectAsStateWithLifecycle()
    val codecs by model.codecs.collectAsStateWithLifecycle()
    var all by rememberSaveable { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    val isOffline = rememberLink() == null
    Column(Modifier.fillMaxSize()) {
        ScreenHeader(t(R.string.tool_codecs), onBack = onBack, backLabel = t(R.string.key_back))
        Segments(listOf(false to t(R.string.summary), true to t(R.string.all_codecs)), all, { all = it }, Modifier.padding(16.dp, 4.dp, 16.dp, 8.dp))
        ScreenList(spacing = 3.dp) {
            if (isOffline) item { OfflineBanner(onBack) }
            val list = codecs
            val screen = display
            if (list == null || screen == null) {
                item { SkeletonRows(8) }
                return@ScreenList
            }
            // Android 9 i starsze nie podają listy. „Brak” przy każdym formacie byłby wtedy nieprawdą.
            if (list.isEmpty()) item("no-codecs") { Banner(t(R.string.codecs_unknown), text = t(R.string.codecs_unknown_text)) }
            if (all && list.isNotEmpty()) {
                item { Field(query, { query = it }, t(R.string.search), Modifier.fillMaxWidth().padding(bottom = 9.dp), "hevc") }
                val shown = list.filter { it.name.contains(query, true) || it.mime.contains(query, true) }
                itemsIndexed(shown) { index, codec ->
                    ListRow(
                        codec.mime, subtitle = listOfNotNull(codec.name, codec.maxSize.ifEmpty { null }?.let { t(R.string.up_to, it) }, codec.profiles.lastOrNull()).joinToString("\n"), subtitleMono = true, subtitleLines = 4,
                        shape = groupShape(index, shown.size), trailing = { HardwareTag(codec.isHardware, codec.isEncoder) },
                    )
                }
                return@ScreenList
            }
            item { SectionTitle(t(R.string.picture)) }
            item {
                PilotCard {
                    screen.active?.let { TableRow(t(R.string.current_mode), "${it.width} × ${it.height}, ${rate(it.refreshRate)} Hz", "") }
                    TableRow("HDR", HdrType.entries.filter { it in screen.hdr }.joinToString { it.label }.ifEmpty { t(R.string.no_hdr) }, "")
                    screen.maxLuminance?.takeIf { it > 0 }?.let { TableRow(t(R.string.max_luminance), "${it.toInt()} nit", "") }
                    TableRow(t(R.string.modes), screen.modes.groupBy { it.width to it.height }.map { (size, modes) -> "${size.first} × ${size.second}: ${modes.joinToString { rate(it.refreshRate) }} Hz" }.joinToString("\n"), "")
                }
            }
            if (list.isEmpty()) return@ScreenList
            listOf(R.string.video to VIDEO, R.string.audio to AUDIO).forEach { (title, formats) ->
                item { SectionTitle(t(title)) }
                itemsIndexed(formats) { index, (mime, name) ->
                    val decoders = list.filter { it.mime == mime && !it.isEncoder }
                    val best = decoders.firstOrNull { it.isHardware == true } ?: decoders.firstOrNull { it.isHardware == null } ?: decoders.firstOrNull()
                    ListRow(name, subtitle = best?.let { listOfNotNull(it.maxSize.ifEmpty { null }?.let { s -> t(R.string.up_to, s) }, it.profiles.lastOrNull()).joinToString(" · ") }?.ifEmpty { null }, shape = groupShape(index, formats.size), trailing = {
                        if (best == null) Tag(t(R.string.unsupported)) else HardwareTag(best.isHardware, false)
                    })
                }
            }
            item { Text(t(R.string.codecs_note), Modifier.padding(8.dp), style = MaterialTheme.typography.bodySmall, color = PilotColors.onSurfaceVariant) }
        }
    }
}

private fun rate(value: Float): String = if (value % 1f == 0f) value.toInt().toString() else "%.2f".format(value)

@Composable
private fun HardwareTag(hardware: Boolean?, encoder: Boolean) = Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
    if (encoder) Tag(t(R.string.encoder))
    when (hardware) {
        true -> Tag(t(R.string.hardware), container = PilotColors.primaryContainer, content = PilotColors.onPrimaryContainer)
        false -> Tag(t(R.string.software), container = PilotColors.tertiaryContainer, content = PilotColors.onTertiaryContainer)
        null -> Tag(t(R.string.supported))
    }
}
