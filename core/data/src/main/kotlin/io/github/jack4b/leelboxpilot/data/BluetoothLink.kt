package io.github.jack4b.leelboxpilot.data

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothHidDevice
import android.bluetooth.BluetoothHidDeviceAppSdpSettings
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import io.github.jack4b.leelboxpilot.remote.HidRemote
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.IOException

data class BluetoothTv(val address: String, val name: String)

enum class BluetoothState {
    /** Telefon albo jego producent nie pozwala udawać klawiatury Bluetooth. */
    UNSUPPORTED, NO_PERMISSION, TURNED_OFF, IDLE, CONNECTING, CONNECTED,
}

/** Połączenie, przez które pilot wysyła raporty HID. */
interface HidOutput {
    val state: StateFlow<BluetoothState>
    suspend fun send(report: HidRemote.Report)
}

/**
 * Telefon przedstawia się TV jako zwykły pilot Bluetooth. Android pozwala na to tylko widocznej aplikacji
 * albo działającej usłudze pierwszoplanowej, dlatego rejestrację ponawiamy przy każdym otwarciu.
 */
@SuppressLint("MissingPermission") // Każde wejście sprawdza zgodę w refresh().
class BluetoothLink(private val context: Context) : HidOutput {
    private val adapter: BluetoothAdapter? = context.getSystemService(BluetoothManager::class.java)?.adapter
    private val _state = MutableStateFlow(BluetoothState.IDLE)
    override val state: StateFlow<BluetoothState> = _state.asStateFlow()

    private var service: BluetoothHidDevice? = null
    private var registered = false
    private var opening = false
    private var target: BluetoothDevice? = null
    @Volatile private var connected: BluetoothDevice? = null

    val isPermitted get() = context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

    /** Sprowadza stan do tego, na co pozwalają zgoda i włączony Bluetooth. Zwraca true, gdy można działać. */
    fun refresh(): Boolean {
        val blocked = when {
            adapter == null -> BluetoothState.UNSUPPORTED
            !isPermitted -> BluetoothState.NO_PERMISSION
            !adapter.isEnabled -> BluetoothState.TURNED_OFF
            else -> null
        }
        if (blocked != null) _state.value = blocked
        else if (_state.value == BluetoothState.NO_PERMISSION || _state.value == BluetoothState.TURNED_OFF) _state.value = BluetoothState.IDLE
        return blocked == null
    }

    /** Urządzenia sparowane z telefonem. TV zwykle przedstawia się jako urządzenie audio-wideo, ale nie zawsze. */
    fun bonded(): List<BluetoothTv> = if (refresh()) adapter!!.bondedDevices.map { BluetoothTv(it.address, it.name ?: it.address) }.sortedBy { it.name.lowercase() } else emptyList()

    fun connect(tv: BluetoothTv) {
        if (!refresh()) return
        val device = adapter!!.getRemoteDevice(tv.address)
        connected?.let { if (it != device) service?.disconnect(it) else return }
        target = device
        _state.value = BluetoothState.CONNECTING
        if (registered) reach() else register()
    }

    fun disconnect() {
        target = null
        if (!refresh()) return
        connected?.let { service?.disconnect(it) }
        service?.let { it.unregisterApp(); adapter!!.closeProfileProxy(BluetoothProfile.HID_DEVICE, it) }
        service = null
        registered = false
        connected = null
        _state.value = BluetoothState.IDLE
    }

    /** Pierwsze użycie rozpoczyna parowanie: na telefonie i na TV pojawia się pytanie o zgodę. */
    private fun reach() {
        val device = target ?: return
        val started = if (device.bondState == BluetoothDevice.BOND_NONE) device.createBond() else service?.connect(device) == true
        if (!started) _state.value = BluetoothState.IDLE
    }

    private fun register() {
        service?.let { return registerApp(it) }
        if (opening) return
        opening = adapter!!.getProfileProxy(
            context,
            object : BluetoothProfile.ServiceListener {
                override fun onServiceConnected(profile: Int, proxy: BluetoothProfile) {
                    opening = false
                    service = proxy as BluetoothHidDevice
                    registerApp(proxy)
                }

                override fun onServiceDisconnected(profile: Int) {
                    opening = false
                    service = null
                    registered = false
                    connected = null
                    _state.value = BluetoothState.IDLE
                    refresh()
                }
            },
            BluetoothProfile.HID_DEVICE,
        )
        if (!opening) _state.value = BluetoothState.UNSUPPORTED
    }

    private fun registerApp(hid: BluetoothHidDevice) {
        val description = BluetoothHidDeviceAppSdpSettings("Leelbox Pilot", "Pilot TV", "Jack4B", BluetoothHidDevice.SUBCLASS1_COMBO, HidRemote.DESCRIPTOR)
        if (!hid.registerApp(description, null, null, context.mainExecutor, callback)) _state.value = BluetoothState.UNSUPPORTED
    }

    private val callback = object : BluetoothHidDevice.Callback() {
        override fun onAppStatusChanged(device: BluetoothDevice?, isRegistered: Boolean) {
            registered = isRegistered
            if (isRegistered) reach() else {
                connected = null
                if (_state.value == BluetoothState.CONNECTED) _state.value = BluetoothState.IDLE
            }
        }

        override fun onConnectionStateChanged(device: BluetoothDevice, state: Int) {
            when (state) {
                BluetoothProfile.STATE_CONNECTED -> {
                    // Połączyć się może tylko sparowane urządzenie. Klawisze idą wyłącznie do wybranego.
                    if (target == null || device == target) { connected = device; _state.value = BluetoothState.CONNECTED }
                }
                BluetoothProfile.STATE_DISCONNECTED -> if (device == connected || device == target) { connected = null; _state.value = BluetoothState.IDLE }
                else -> Unit
            }
        }

        override fun onGetReport(device: BluetoothDevice, type: Byte, id: Byte, bufferSize: Int) {
            val size = when (id.toInt()) { HidRemote.KEYBOARD -> 8; HidRemote.CONSUMER -> 2; else -> 4 }
            service?.replyReport(device, type, id, ByteArray(size))
        }

        override fun onSetReport(device: BluetoothDevice, type: Byte, id: Byte, data: ByteArray) {
            service?.reportError(device, BluetoothHidDevice.ERROR_RSP_SUCCESS)
        }
    }

    /** Po zakończeniu parowania: dopiero teraz można otworzyć połączenie. */
    private val bonding = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val device = IntentCompat.getParcelableExtra(intent, BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
            if (device == null || device != target) return
            when (intent.getIntExtra(BluetoothDevice.EXTRA_BOND_STATE, BluetoothDevice.BOND_NONE)) {
                BluetoothDevice.BOND_BONDED -> if (registered) reach() else register()
                BluetoothDevice.BOND_NONE -> _state.value = BluetoothState.IDLE
            }
        }
    }

    init {
        // Nadaje to usługa Bluetooth, a nie sam system, więc odbiornik musi być otwarty. Takie zdarzenie wolno wysłać tylko jej.
        ContextCompat.registerReceiver(context, bonding, IntentFilter(BluetoothDevice.ACTION_BOND_STATE_CHANGED), ContextCompat.RECEIVER_EXPORTED)
    }

    override suspend fun send(report: HidRemote.Report) {
        val device = connected ?: throw IOException()
        // Kolejka Bluetooth bywa pełna przy szybkim ruchu myszy.
        repeat(20) {
            if (service?.sendReport(device, report.id, report.data) == true) return
            if (connected == null) throw IOException()
            delay(5)
        }
        throw IOException()
    }
}
