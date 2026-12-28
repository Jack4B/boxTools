package io.github.jack4b.leelboxpilot.feature

import android.Manifest
import android.content.Intent
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.jack4b.leelboxpilot.ActiveRemote
import io.github.jack4b.leelboxpilot.R
import io.github.jack4b.leelboxpilot.RemoteSource
import io.github.jack4b.leelboxpilot.data.BluetoothState
import io.github.jack4b.leelboxpilot.data.BluetoothTv
import io.github.jack4b.leelboxpilot.data.DiscoveredDevice
import io.github.jack4b.leelboxpilot.data.DiscoveryKind
import io.github.jack4b.leelboxpilot.data.LinkError
import io.github.jack4b.leelboxpilot.data.LinkState
import io.github.jack4b.leelboxpilot.data.WifiState
import io.github.jack4b.leelboxpilot.data.explain
import io.github.jack4b.leelboxpilot.design.*
import io.github.jack4b.leelboxpilot.remote.WifiPairing
import io.github.jack4b.leelboxpilot.remote.WrongCodeException
import io.github.jack4b.leelboxpilot.tools.SystemCommands
import io.github.jack4b.leelboxpilot.tools.batch
import io.github.jack4b.leelboxpilot.ui.*
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.scan
import kotlinx.coroutines.launch
import java.io.IOException
import io.github.jack4b.leelboxpilot.design.R as Icons

private val RemoteSource.icon get() = when (this) {
    RemoteSource.WIFI -> Icons.drawable.ic_wifi
    RemoteSource.BLUETOOTH -> Icons.drawable.ic_bluetooth
    RemoteSource.ADB -> Icons.drawable.ic_lan
}

private val RemoteSource.label get() = when (this) {
    RemoteSource.WIFI -> R.string.remote_wifi
    RemoteSource.BLUETOOTH -> R.string.remote_bluetooth
    RemoteSource.ADB -> R.string.remote_adb
}

@Composable
fun rememberRemote(): ActiveRemote? = LocalGraph.current.remote.collectAsStateWithLifecycle().value

/** Pokazuje, którą drogą idą klawisze, i pozwala ją zmienić. */
@Composable
fun RemoteChip(source: RemoteSource?, onClick: () -> Unit) =
    IconAction(source?.icon ?: Icons.drawable.ic_link_off, t(R.string.remote_source) + (source?.let { ": " + t(it.label) } ?: ""), onClick, tint = if (source == null) PilotColors.error else PilotColors.primary)

@Composable
fun RemoteOffline(onChoose: () -> Unit) {
    val graph = LocalGraph.current
    val wifi by graph.wifi.state.collectAsStateWithLifecycle()
    val adb by graph.link.state.collectAsStateWithLifecycle()
    val failed = wifi as? WifiState.Failed
    val busy = wifi is WifiState.Connecting || adb is LinkState.Connecting
    Banner(
        t(if (busy) R.string.state_connecting else R.string.remote_offline), tone = if (busy) Tone.INFO else Tone.WARNING,
        text = failed?.let { t(it.error.wifiText) } ?: if (busy) null else t(R.string.remote_offline_text),
        actions = {
            PillButton(t(R.string.remote_choose), onChoose, primary = true)
            if (failed != null || adb is LinkState.Disconnected && (adb as LinkState.Disconnected).retryInMs != null) PillButton(t(R.string.retry_now), { graph.wifi.retryNow(); graph.link.retryNow() })
        },
    )
}

private val LinkError.wifiText get() = when (this) {
    LinkError.NOT_PAIRED -> R.string.wifi_not_paired
    LinkError.UNREACHABLE -> R.string.wifi_unreachable
    else -> text
}

/** Wszystkie drogi sterowania w jednym miejscu, od zalecanej. */
@Composable
fun RemoteSourceSheet(onDismiss: () -> Unit, onAdb: () -> Unit) = PilotSheet(onDismiss, t(R.string.remote_source)) {
    val graph = LocalGraph.current
    val wifi by graph.wifi.state.collectAsStateWithLifecycle()
    val bluetooth by graph.bluetooth.state.collectAsStateWithLifecycle()
    val adb by graph.link.state.collectAsStateWithLifecycle()
    val settings by graph.appSettings.collectAsStateWithLifecycle()
    var pairing by remember { mutableStateOf(false) }
    var choosing by remember { mutableStateOf(false) }
    Text(t(R.string.remote_source_text), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        val tv = when (val w = wifi) {
            is WifiState.Connected -> w.tv
            is WifiState.Connecting -> w.tv
            is WifiState.Failed -> w.tv
            WifiState.Off -> null
        }
        val wifiText = when (val w = wifi) {
            is WifiState.Connected -> t(R.string.remote_connected_to, w.tv.name)
            is WifiState.Connecting -> t(R.string.state_connecting)
            is WifiState.Failed -> t(w.error.wifiText)
            WifiState.Off -> t(R.string.wifi_about)
        }
        ListRow(t(R.string.remote_wifi), subtitle = wifiText, subtitleLines = 4, shape = groupShape(0, 3), leading = { IconTile(Icons.drawable.ic_wifi) }, trailing = {
            if (tv != null && (wifi as? WifiState.Failed)?.error != LinkError.NOT_PAIRED) PillButton(t(R.string.forget), { graph.launch { graph.wifi.forget(tv) } })
            else PillButton(t(R.string.pair), { pairing = true }, primary = true)
        })
        val bluetoothText = when (bluetooth) {
            BluetoothState.CONNECTED -> t(R.string.remote_connected_to, settings?.bluetoothTv?.name.orEmpty())
            BluetoothState.CONNECTING -> t(R.string.state_connecting)
            BluetoothState.UNSUPPORTED -> t(R.string.bluetooth_unsupported)
            else -> t(R.string.bluetooth_about)
        }
        ListRow(t(R.string.remote_bluetooth), subtitle = bluetoothText, subtitleLines = 4, shape = groupShape(1, 3), leading = { IconTile(Icons.drawable.ic_bluetooth) }, trailing = {
            if (bluetooth == BluetoothState.CONNECTED || bluetooth == BluetoothState.CONNECTING) PillButton(t(R.string.disconnect), { graph.launch { graph.settings.setBluetoothTv(null) }; graph.bluetooth.disconnect() })
            else if (bluetooth != BluetoothState.UNSUPPORTED) PillButton(t(R.string.choose), { choosing = true })
        })
        val connected = (adb as? LinkState.Connected)?.link
        ListRow(t(R.string.remote_adb), subtitle = if (connected != null) t(R.string.remote_connected_to, connected.profile.name) + "\n" + t(R.string.adb_about) else t(R.string.adb_about), subtitleLines = 4, shape = groupShape(2, 3), leading = { IconTile(Icons.drawable.ic_lan) }, trailing = {
            if (connected == null) PillButton(t(R.string.connect), onAdb)
        })
    }
    if (pairing) WifiPairSheet { pairing = false }
    if (choosing) BluetoothSheet { choosing = false }
}

/** Dwa kroki: TV pokazuje kod, a użytkownik go przepisuje. */
@Composable
fun WifiPairSheet(onDismiss: () -> Unit) = PilotSheet(onDismiss, t(R.string.wifi_pair_title)) {
    val graph = LocalGraph.current
    val scope = rememberCoroutineScope()
    var host by remember { mutableStateOf(graph.link.state.value.profile?.host.orEmpty()) }
    var pairing by remember { mutableStateOf<WifiPairing?>(null) }
    var code by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var errorText by remember { mutableStateOf<Int?>(null) }
    val error = errorText?.let { t(it) }
    val found by remember {
        graph.lan.discover().catch { }.filter { it.kind == DiscoveryKind.TV }.scan(emptyList<DiscoveredDevice>()) { all, d -> all.filterNot { it.host == d.host } + d }
    }.collectAsStateWithLifecycle(emptyList())
    DisposableEffect(Unit) { onDispose { pairing?.close() } }

    fun attempt(block: suspend () -> Unit) {
        if (busy) return
        busy = true
        errorText = null
        scope.launch {
            try {
                block()
            } catch (_: WrongCodeException) {
                errorText = R.string.wifi_wrong_code
            } catch (e: IOException) {
                errorText = graph.lan.explain(e).wifiText
                // TV zamyka parowanie po chwili albo po błędnym kodzie. Trzeba poprosić o nowy.
                pairing?.close()
                pairing = null
                code = ""
            } finally {
                busy = false
            }
        }
    }
    val address = parseAddress(host, "1")?.first
    val current = pairing
    if (current == null) {
        val ask = { address?.let { attempt { pairing = graph.wifi.startPairing(it) } }; Unit }
        Text(t(R.string.wifi_pair_text), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            found.forEachIndexed { index, d ->
                ListRow(d.name.ifEmpty { d.host }, subtitle = d.host, shape = groupShape(index, found.size), selected = d.host == host, onClick = { host = d.host }, leading = { IconTile(Icons.drawable.ic_tv_fill) })
            }
        }
        Field(host, { host = it }, t(R.string.ip_address), Modifier.fillMaxWidth(), "192.168.1.40", KeyboardType.Decimal, ImeAction.Go, ask, error)
        PillButton(t(if (busy) R.string.state_connecting else R.string.wifi_show_code), ask, Modifier.fillMaxWidth(), Icons.drawable.ic_tv_fill, address != null && !busy, primary = true)
    } else {
        val finish = {
            attempt {
                graph.wifi.finishPairing(address!!, current, code)
                graph.settings.setWifiOfferSeen()
                graph.message(R.string.paired)
                onDismiss()
            }
        }
        val focus = remember { FocusRequester() }
        LaunchedEffect(Unit) { focus.requestFocus() }
        Text(t(R.string.wifi_code_text), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Field(code, { value -> code = value.uppercase().filter { it in '0'..'9' || it in 'A'..'F' }.take(6) }, t(R.string.wifi_code), Modifier.fillMaxWidth().focusRequester(focus), "A1B2C3", KeyboardType.Password, ImeAction.Done, { if (code.length == 6) finish() }, error, mono = true)
        PillButton(t(if (busy) R.string.pairing else R.string.pair), finish, Modifier.fillMaxWidth(), enabled = code.length == 6 && !busy, primary = true)
    }
}

@Composable
private fun BluetoothSheet(onDismiss: () -> Unit) = PilotSheet(onDismiss, t(R.string.remote_bluetooth)) {
    val graph = LocalGraph.current
    val context = LocalContext.current
    val link = rememberLink()
    val state by graph.bluetooth.state.collectAsStateWithLifecycle()
    var devices by remember { mutableStateOf(emptyList<BluetoothTv>()) }
    // Wracamy tu z ustawień Bluetooth, gdzie lista mogła się zmienić.
    LifecycleResumeEffect(state) {
        devices = graph.bluetooth.bonded()
        onPauseOrDispose { }
    }
    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { devices = graph.bluetooth.bonded() }
    fun use(tv: BluetoothTv) {
        graph.launch { graph.settings.setBluetoothTv(tv) }
        graph.bluetooth.connect(tv)
        onDismiss()
    }
    val openSettings = { runCatching { context.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) }; Unit }
    when (state) {
        BluetoothState.NO_PERMISSION -> {
            Text(t(R.string.bluetooth_permission), style = MaterialTheme.typography.bodyLarge)
            PillButton(t(R.string.allow), { request.launch(Manifest.permission.BLUETOOTH_CONNECT) }, Modifier.fillMaxWidth(), primary = true)
        }
        BluetoothState.TURNED_OFF -> {
            Text(t(R.string.bluetooth_off), style = MaterialTheme.typography.bodyLarge)
            PillButton(t(R.string.system_settings), openSettings, Modifier.fillMaxWidth(), primary = true)
        }
        else -> {
            if (link != null) {
                // Znając adres z ADB, nie trzeba szukać TV na liście ani włączać na nim widoczności.
                PillButton(t(R.string.bluetooth_this_tv, link.profile.name), {
                    graph.launch {
                        val address = link.connection.batch(SystemCommands.BLUETOOTH_ADDRESS).first().trim().uppercase()
                        if (Regex("([0-9A-F]{2}:){5}[0-9A-F]{2}").matches(address)) use(BluetoothTv(address, link.profile.name)) else graph.message(R.string.bluetooth_no_address)
                    }
                }, Modifier.fillMaxWidth(), Icons.drawable.ic_bluetooth, primary = true)
            }
            Text(t(R.string.bluetooth_pair_text), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                devices.forEachIndexed { index, tv -> ListRow(tv.name, shape = groupShape(index, devices.size), onClick = { use(tv) }, leading = { IconTile(Icons.drawable.ic_bluetooth) }) }
            }
            PillButton(t(R.string.bluetooth_settings), openSettings, Modifier.fillMaxWidth())
        }
    }
}
