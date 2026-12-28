package io.github.jack4b.leelboxpilot.feature

import android.Manifest
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import io.github.jack4b.leelboxpilot.AppGraph
import io.github.jack4b.leelboxpilot.R
import io.github.jack4b.leelboxpilot.adb.AdbConnection
import io.github.jack4b.leelboxpilot.data.DeviceProfile
import io.github.jack4b.leelboxpilot.data.DiscoveredDevice
import io.github.jack4b.leelboxpilot.data.DiscoveryKind
import io.github.jack4b.leelboxpilot.data.Lan
import io.github.jack4b.leelboxpilot.data.LinkError
import io.github.jack4b.leelboxpilot.data.LinkState
import io.github.jack4b.leelboxpilot.data.ScanProgress
import io.github.jack4b.leelboxpilot.design.*
import io.github.jack4b.leelboxpilot.ui.*
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.scan
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import io.github.jack4b.leelboxpilot.design.R as Icons

/** Uprawnienia potrzebne do rozmowy z TV i do powiadomienia o połączeniu. */
val LINK_PERMISSIONS: Array<String> = buildList {
    if (Build.VERSION.SDK_INT >= 37) add(Lan.LOCAL_NETWORK_PERMISSION)
    if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
}.toTypedArray()

/** Jeden ekran przed startem: co aplikacja robi z danymi i o co zaraz zapyta Android. */
@Composable
fun WelcomeScreen() {
    val graph = LocalGraph.current
    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { graph.launch { graph.settings.setWelcomed() } }
    Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().safeDrawingPadding(), Alignment.TopCenter) {
            Column(Modifier.widthIn(max = 560.dp).fillMaxSize().padding(24.dp)) {
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), Arrangement.spacedBy(20.dp)) {
                    Spacer(Modifier.height(24.dp))
                    IconTile(Icons.drawable.ic_gamepad_fill, Modifier.size(80.dp), MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.onPrimary, 48.dp)
                    Text(t(R.string.welcome_title), style = MaterialTheme.typography.displaySmall)
                    Promise(Icons.drawable.ic_lan, R.string.welcome_lan_title, R.string.welcome_lan_text)
                    Promise(Icons.drawable.ic_visibility, R.string.welcome_privacy_title, R.string.welcome_privacy_text)
                    Promise(Icons.drawable.ic_key, R.string.welcome_key_title, R.string.welcome_key_text)
                }
                Text(t(R.string.welcome_permissions), Modifier.padding(vertical = 12.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                PillButton(t(R.string.welcome_start), {
                    if (LINK_PERMISSIONS.isEmpty()) graph.launch { graph.settings.setWelcomed() } else request.launch(LINK_PERMISSIONS)
                }, Modifier.fillMaxWidth(), primary = true)
            }
        }
    }
}

@Composable
private fun Promise(icon: Int, title: Int, text: Int) = Row {
    IconTile(icon)
    Spacer(Modifier.width(16.dp))
    Column {
        Text(t(title), style = MaterialTheme.typography.titleMedium)
        Text(t(text), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

data class ScanState(val progress: ScanProgress? = null, val isRunning: Boolean = false, val error: String? = null)

class ConnectViewModel(graph: AppGraph) : PilotViewModel(graph) {
    val profiles = graph.database.profiles().all().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    val discovered = graph.lan.discover().catch { }
        .scan(emptyList<DiscoveredDevice>()) { all, d -> all.filterNot { it.host == d.host && it.kind == d.kind } + d }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(1_000), emptyList())
    val scan = MutableStateFlow(ScanState())
    val pairing = MutableStateFlow(false)
    private var scanJob: Job? = null

    fun startScan() {
        scanJob?.cancel()
        scan.value = ScanState(isRunning = true)
        scanJob = viewModelScope.launch {
            graph.lan.scan().catch { e -> scan.value = ScanState(error = e.message) }.collect { scan.value = ScanState(it, it.checked < it.total) }
        }
    }

    fun stopScan() {
        scanJob?.cancel()
        scan.value = scan.value.copy(isRunning = false)
    }

    fun connect(host: String, port: Int, name: String = "") = act { graph.link.connect(host, port, name) }
    fun connect(profile: DeviceProfile) = graph.link.connect(profile)
    fun disconnect() = act { graph.link.disconnect() }
    fun save(profile: DeviceProfile) = act { graph.database.profiles().save(profile) }
    fun delete(profile: DeviceProfile) = act {
        if (graph.link.state.value.profile?.id == profile.id) graph.link.disconnect()
        graph.database.profiles().delete(profile)
    }

    /** Po sparowaniu TV ogłasza osobny port do połączeń. Jeśli go nie usłyszymy, zostaje port 5555. */
    fun pair(host: String, port: Int, code: String, onDone: () -> Unit) = act {
        pairing.value = true
        try {
            graph.link.pair(host, port, code)
            val service = withTimeoutOrNull(5_000) {
                graph.lan.discover().filter { it.host == host.trim() && it.kind == DiscoveryKind.WIRELESS_DEBUGGING }.first()
            }
            graph.message(R.string.paired)
            graph.link.connect(host, service?.port ?: AdbConnection.DEFAULT_PORT)
            onDone()
        } finally {
            pairing.value = false
        }
    }
}

@Composable
fun ConnectScreen(onBack: (() -> Unit)?, onSettings: () -> Unit) {
    var choosing by rememberSaveable { mutableStateOf(false) }
    val graph = LocalGraph.current
    val model = pilotViewModel { ConnectViewModel(it) }
    val profiles by model.profiles.collectAsStateWithLifecycle()
    val discovered by model.discovered.collectAsStateWithLifecycle()
    val scan by model.scan.collectAsStateWithLifecycle()
    val state by graph.link.state.collectAsStateWithLifecycle()
    var editing by remember { mutableStateOf<DeviceProfile?>(null) }
    var pairWith by remember { mutableStateOf<DiscoveredDevice?>(null) }
    var showAddress by rememberSaveable { mutableStateOf(false) }

    Column(Modifier.fillMaxSize()) {
        ScreenHeader(t(R.string.connect_title), onBack = onBack, backLabel = t(R.string.key_back)) {
            IconAction(Icons.drawable.ic_settings, t(R.string.settings), onSettings)
        }
        ScreenList {
            val saved = profiles.orEmpty()
            // Jeden element: lista trzyma się pierwszego widocznego, więc pole dodane nad nim byłoby poza ekranem.
            item("top") {
                Column(Modifier.fillMaxWidth().heightIn(min = 1.dp), Arrangement.spacedBy(12.dp)) {
                    PermissionBanner()
                    ConnectionStatus(state, model)
                    if (profiles != null && (saved.isEmpty() || showAddress)) AddressCard(saved.isEmpty(), model::connect)
                }
            }
            if (saved.isNotEmpty()) {
                item("saved") { SectionTitle(t(R.string.saved_devices)) }
                item("profiles") {
                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        saved.forEachIndexed { index, profile ->
                            val isCurrent = state.profile?.id == profile.id && state is LinkState.Connected
                            ListRow(
                                profile.name, shape = groupShape(index, saved.size), subtitle = "${profile.host}:${profile.port}", subtitleMono = true,
                                onClick = { if (!isCurrent) model.connect(profile) },
                                leading = { ProfileIcon(profile) },
                                trailing = {
                                    if (isCurrent) PillButton(t(R.string.disconnect), { model.disconnect() }) else PillButton(t(R.string.connect), { model.connect(profile) }, primary = true)
                                    IconAction(Icons.drawable.ic_more_vert, t(R.string.edit_device, profile.name), { editing = profile })
                                },
                            )
                        }
                    }
                }
            }
            item("buttons") {
                ButtonRow(Modifier.fillMaxWidth()) {
                    if (saved.isNotEmpty() && !showAddress) PillButton(t(R.string.enter_address), { showAddress = true }, Modifier.weight(1f), Icons.drawable.ic_edit)
                    PillButton(t(R.string.pair_with_code), { pairWith = DiscoveredDevice("", state.profile?.host.orEmpty(), 0, DiscoveryKind.PAIRING) }, Modifier.weight(1f), Icons.drawable.ic_password)
                }
            }
            val visible = (discovered + scan.progress?.found.orEmpty()).filter { d -> saved.none { it.host == d.host && d.kind != DiscoveryKind.PAIRING } }.distinctBy { it.host to (it.kind == DiscoveryKind.PAIRING) }
            item("network") { SectionTitle(t(R.string.found_in_network)) }
            if (visible.isEmpty()) {
                item("none") { Text(t(R.string.none_found_yet), Modifier.padding(horizontal = 8.dp), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium) }
            } else {
                item("discovered") {
                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        visible.forEachIndexed { index, d ->
                            val pairing = d.kind == DiscoveryKind.PAIRING
                            ListRow(
                                d.name.ifEmpty { d.host }, shape = groupShape(index, visible.size), subtitle = if (d.name.isEmpty()) t(R.string.port_open) else d.host,
                                leading = { IconTile(if (pairing) Icons.drawable.ic_password else Icons.drawable.ic_tv_fill) },
                                trailing = {
                                    if (pairing) PillButton(t(R.string.pair), { pairWith = d }) else PillButton(t(R.string.connect), { model.connect(d.host, d.port, "") }, primary = true)
                                },
                            )
                        }
                    }
                }
            }
            item("scan") {
                val progress = scan.progress
                if (scan.isRunning) {
                    ProgressCard(
                        t(R.string.scanning), progress?.let { it.checked.toFloat() / it.total }, detail = progress?.let { t(R.string.scan_progress, it.checked, it.total) },
                        cancel = t(R.string.stop) to model::stopScan,
                    )
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        PillButton(t(R.string.scan_network), model::startScan, Modifier.fillMaxWidth(), Icons.drawable.ic_radar)
                        if (scan.error != null) Text(t(R.string.link_no_lan), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
                        else if (progress != null) Text(plural(R.plurals.scan_found, progress.found.size), Modifier.padding(horizontal = 8.dp), style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
            // Dla tych, którzy chcą tylko pilota albo nie mogą włączyć debugowania.
            item("remote") {
                Banner(t(R.string.remote_only_title), text = t(R.string.remote_only_text), icon = Icons.drawable.ic_wifi, actions = {
                    PillButton(t(R.string.remote_choose), { choosing = true }, primary = true)
                })
            }
            item("help") {
                PilotCard {
                    Text(t(R.string.adb_help_title), style = MaterialTheme.typography.titleMedium)
                    Text(t(R.string.adb_help_text), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }

    editing?.let { ProfileSheet(it, model::save, model::delete) { editing = null } }
    pairWith?.let { PairSheet(it, model) { pairWith = null } }
    if (choosing) RemoteSourceSheet({ choosing = false }, { choosing = false })
}

@Composable
private fun PermissionBanner() {
    val graph = LocalGraph.current
    val context = LocalContext.current
    var permitted by remember { mutableStateOf(graph.lan.isPermitted) }
    LifecycleResumeEffect(Unit) {
        permitted = graph.lan.isPermitted
        onPauseOrDispose { }
    }
    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        permitted = graph.lan.isPermitted
        if (permitted) graph.link.retryNow()
    }
    if (!permitted) {
        Banner(t(R.string.link_no_permission), tone = Tone.WARNING, actions = {
            PillButton(t(R.string.allow), { request.launch(LINK_PERMISSIONS) }, primary = true)
            PillButton(t(R.string.system_settings), { context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, "package:${context.packageName}".toUri())) })
        })
    }
}

@Composable
private fun ConnectionStatus(state: LinkState, model: ConnectViewModel) {
    val graph = LocalGraph.current
    when (state) {
        is LinkState.Connected -> Unit
        is LinkState.Connecting ->
            if (state.awaitingApproval) Banner(t(R.string.approval_title), text = t(R.string.approval_text), icon = Icons.drawable.ic_tv_fill, actions = { PillButton(t(R.string.cancel), { model.disconnect() }) })
            else ProgressCard(t(R.string.connecting_to, state.profile.name.ifEmpty { state.profile.host }), null, cancel = t(R.string.cancel) to { model.disconnect() })
        is LinkState.Disconnected -> {
            val error = state.error ?: return
            val profile = state.profile
            Banner(t(error.text), tone = if (state.retryInMs != null) Tone.INFO else Tone.ERROR, text = if (state.retryInMs != null) t(R.string.state_reconnecting) else null, actions = {
                if (profile != null && error == LinkError.DIFFERENT_DEVICE) PillButton(t(R.string.connect_anyway), { graph.link.acceptDifferentDevice(profile) })
                else if (state.retryInMs != null) PillButton(t(R.string.retry_now), graph.link::retryNow, primary = true)
                else if (profile != null && error != LinkError.PUBLIC_ADDRESS) PillButton(t(R.string.retry), { model.connect(profile) }, primary = true)
                if (state.retryInMs != null) PillButton(t(R.string.stop), { model.disconnect() })
            })
        }
    }
}

@Composable
private fun AddressCard(first: Boolean, onConnect: (String, Int) -> Unit) {
    var host by rememberSaveable { mutableStateOf("") }
    var port by rememberSaveable { mutableStateOf(AdbConnection.DEFAULT_PORT.toString()) }
    val address = parseAddress(host, port)
    val submit = { address?.let { (h, p) -> onConnect(h, p) }; Unit }
    PilotCard(color = MaterialTheme.colorScheme.primaryContainer, contentColor = MaterialTheme.colorScheme.onPrimaryContainer) {
        Text(t(if (first) R.string.address_title_first else R.string.address_title), style = MaterialTheme.typography.titleLarge)
        Text(t(R.string.address_text), style = MaterialTheme.typography.bodyMedium)
        Row(Modifier.padding(top = 12.dp), Arrangement.spacedBy(8.dp)) {
            Field(host, { host = it }, t(R.string.ip_address), Modifier.weight(1f), "192.168.1.40", KeyboardType.Decimal, ImeAction.Go, submit)
            Field(port, { port = it.filter(Char::isDigit).take(5) }, t(R.string.port), Modifier.width(96.dp), keyboard = KeyboardType.Number, ime = ImeAction.Go, onDone = submit)
        }
        PillButton(t(R.string.connect), submit, Modifier.fillMaxWidth().padding(top = 12.dp), primary = true, enabled = address != null)
    }
}

/** Przyjmuje też „192.168.1.40:5555” wklejone w całości oraz przecinki z klawiatury numerycznej. */
fun parseAddress(host: String, port: String): Pair<String, Int>? {
    val clean = host.trim().replace(',', '.').removePrefix("http://").trimEnd('/')
    val hasPort = clean.count { it == ':' } == 1
    val name = if (hasPort) clean.substringBefore(':') else clean
    val number = (if (hasPort) clean.substringAfter(':') else port).toIntOrNull()?.takeIf { it in 1..65535 } ?: return null
    val isIpv4 = Regex("(\\d{1,3})(\\.\\d{1,3}){3}").matches(name) && name.split('.').all { it.toInt() <= 255 }
    val isName = Regex("[A-Za-z][A-Za-z0-9.-]*").matches(name) || ':' in name && Regex("[0-9A-Fa-f:.%a-z]+").matches(name)
    return if (isIpv4 || isName) name to number else null
}

val PROFILE_COLORS = listOf(0xFF7FDCC6, 0xFFF4BF6B, 0xFF9CC9FF, 0xFFFFB0C8, 0xFFC7B9FF, 0xFFB7DB8A)

@Composable
fun ProfileIcon(profile: DeviceProfile, modifier: Modifier = Modifier) =
    IconTile(Icons.drawable.ic_tv_fill, modifier, androidx.compose.ui.graphics.Color(PROFILE_COLORS[profile.color.mod(PROFILE_COLORS.size)]), androidx.compose.ui.graphics.Color(0xFF10211D))

@Composable
private fun ProfileSheet(profile: DeviceProfile, onSave: (DeviceProfile) -> Unit, onDelete: (DeviceProfile) -> Unit, onDismiss: () -> Unit) = PilotSheet(onDismiss, t(R.string.edit_device_title)) {
    var name by remember { mutableStateOf(profile.name) }
    var host by remember { mutableStateOf(profile.host) }
    var port by remember { mutableStateOf(profile.port.toString()) }
    var color by remember { mutableStateOf(profile.color) }
    val address = parseAddress(host, port)
    Field(name, { name = it }, t(R.string.name), Modifier.fillMaxWidth())
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Field(host, { host = it }, t(R.string.ip_address), Modifier.weight(1f), keyboard = KeyboardType.Decimal)
        Field(port, { port = it.filter(Char::isDigit).take(5) }, t(R.string.port), Modifier.width(96.dp), keyboard = KeyboardType.Number)
    }
    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
        PROFILE_COLORS.forEachIndexed { index, value ->
            val label = t(R.string.color_number, index + 1)
            Surface(
                onClick = { color = index }, Modifier.size(48.dp), shape = if (index == color) RoundedCornerShape(14.dp) else CircleShape,
                color = androidx.compose.ui.graphics.Color(value), contentColor = androidx.compose.ui.graphics.Color(0xFF10211D),
            ) { Box(contentAlignment = Alignment.Center) { PilotIcon(if (index == color) Icons.drawable.ic_check else Icons.drawable.ic_tv_fill, label) } }
        }
    }
    ButtonRow(Modifier.fillMaxWidth()) {
        PillButton(t(R.string.delete), { onDelete(profile); onDismiss() }, Modifier.weight(1f), danger = true)
        PillButton(t(R.string.save), {
            address?.let { (h, p) -> onSave(profile.copy(name = name.ifBlank { h }, host = h, port = p, color = color)) }
            onDismiss()
        }, Modifier.weight(1f), primary = true, enabled = address != null)
    }
}

@Composable
private fun PairSheet(device: DiscoveredDevice, model: ConnectViewModel, onDismiss: () -> Unit) = PilotSheet(onDismiss, t(R.string.pair_title)) {
    var host by remember { mutableStateOf(device.host) }
    var port by remember { mutableStateOf(if (device.port > 0) device.port.toString() else "") }
    var code by remember { mutableStateOf("") }
    val busy by model.pairing.collectAsStateWithLifecycle()
    val address = parseAddress(host, port)
    val ready = address != null && code.length == 6 && !busy
    Text(t(R.string.pair_text), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Field(host, { host = it }, t(R.string.ip_address), Modifier.weight(1f), keyboard = KeyboardType.Decimal, ime = ImeAction.Next)
        Field(port, { port = it.filter(Char::isDigit).take(5) }, t(R.string.pairing_port), Modifier.width(132.dp), keyboard = KeyboardType.Number, ime = ImeAction.Next)
    }
    Field(code, { code = it.filter(Char::isDigit).take(6) }, t(R.string.pairing_code), Modifier.fillMaxWidth(), keyboard = KeyboardType.NumberPassword)
    PillButton(t(if (busy) R.string.pairing else R.string.pair), { address?.let { (h, p) -> model.pair(h, p, code, onDismiss) } }, Modifier.fillMaxWidth(), primary = true, enabled = ready)
}
