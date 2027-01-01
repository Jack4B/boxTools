package io.github.jack4b.leelboxpilot.data

import io.github.jack4b.leelboxpilot.adb.AdbAuthException
import io.github.jack4b.leelboxpilot.adb.AdbConnection
import io.github.jack4b.leelboxpilot.adb.AdbException
import io.github.jack4b.leelboxpilot.adb.PublicAddressException
import io.github.jack4b.leelboxpilot.adb.AdbPairing
import io.github.jack4b.leelboxpilot.adb.AdbTls
import io.github.jack4b.leelboxpilot.adb.shell
import io.github.jack4b.leelboxpilot.tools.DeviceSpecs
import io.github.jack4b.leelboxpilot.tools.TvHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.net.Socket

enum class LinkError { UNREACHABLE, NOT_APPROVED, NOT_PAIRED, PUBLIC_ADDRESS, NO_LAN, NO_PERMISSION, DIFFERENT_DEVICE, PROTOCOL }

/** Połączone urządzenie. Nowy obiekt powstaje przy każdym połączeniu. */
class TvLink(val connection: AdbConnection, val specs: DeviceSpecs, val profile: DeviceProfile)

sealed interface LinkState {
    val profile: DeviceProfile?

    /** [retryInMs] oznacza, że kolejna próba ruszy sama. */
    data class Disconnected(override val profile: DeviceProfile? = null, val error: LinkError? = null, val retryInMs: Long? = null) : LinkState
    data class Connecting(override val profile: DeviceProfile, val awaitingApproval: Boolean = false) : LinkState
    class Connected(val link: TvLink) : LinkState {
        override val profile get() = link.profile
    }
}

sealed interface HelperState {
    data object Off : HelperState
    data object Starting : HelperState
    class Ready(val helper: TvHelper) : HelperState
    data class Failed(val message: String) : HelperState
}

/** To, czego menedżer potrzebuje od sieci telefonu. */
interface LanAccess {
    val isAvailable: Boolean
    val isPermitted: Boolean
    val changes: Flow<Boolean>
    fun newSocket(): Socket
    fun discover(): Flow<DiscoveredDevice>
    fun scan(): Flow<ScanProgress>

    /** Lokalny adres IPv4 telefonu w sieci LAN (z preferencją podsieci [peerHost]). */
    fun localIpv4(peerHost: String? = null): String? = null
}

/**
 * Jedno połączenie na całą aplikację. Adres przystawki jest stały, więc po pierwszym razie wystarczy
 * otworzyć aplikację. Zerwane połączenie wraca samo: po powrocie Wi-Fi, po restarcie TV, po uśpieniu telefonu.
 */
class LinkManager(
    private val scope: CoroutineScope,
    private val vault: KeyVault,
    private val lan: LanAccess,
    private val profiles: ProfileDao,
    private val settings: Flow<AppSettings>,
    private val tls: AdbTls,
    private val helperBinary: suspend () -> ByteArray,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val _state = MutableStateFlow<LinkState>(LinkState.Disconnected())
    val state: StateFlow<LinkState> = _state.asStateFlow()

    private val _helper = MutableStateFlow<HelperState>(HelperState.Off)
    val helper: StateFlow<HelperState> = _helper.asStateFlow()

    val link: TvLink? get() = (_state.value as? LinkState.Connected)?.link

    private val wake = Channel<Unit>(Channel.CONFLATED)
    private var session: Job? = null

    init {
        scope.launch { lan.changes.collect { available -> if (available) retryNow() } }
        scope.launch {
            combine(state, settings.map { it.helperAllowed == true }.distinctUntilChanged()) { state, allowed ->
                (state as? LinkState.Connected)?.link.takeIf { allowed }
            }.distinctUntilChanged().collectLatest { link ->
                if (link == null) _helper.value = HelperState.Off else runHelper(link)
            }
        }
    }

    /** Łączy z ostatnio używanym urządzeniem, jeśli użytkownik tego chce i nic innego się nie dzieje. */
    suspend fun autoConnect() {
        if (session?.isActive == true) return retryNow()
        if (!settings.first().autoConnect) return
        profiles.last()?.let { start(it, persistent = true) }
    }

    /** Pomija oczekiwanie na kolejną próbę. */
    fun retryNow() {
        wake.trySend(Unit)
    }

    /** Ręczne połączenie. Przy pierwszym niepowodzeniu zatrzymuje się i pokazuje przyczynę. */
    suspend fun connect(host: String, port: Int = AdbConnection.DEFAULT_PORT, name: String = "") {
        val clean = host.trim()
        val profile = profiles.find(clean, port) ?: DeviceProfile(name = name, host = clean, port = port)
        start(profile, persistent = false)
    }

    fun connect(profile: DeviceProfile) = start(profile, persistent = false)

    /** Użytkownik potwierdził, że pod znanym adresem jest teraz inne urządzenie. */
    fun acceptDifferentDevice(profile: DeviceProfile) = start(profile.copy(identity = null), persistent = false)

    suspend fun disconnect() {
        session?.cancelAndJoin()
        _state.value = LinkState.Disconnected(_state.value.profile)
    }

    /** Parowanie kodem z „Debugowania bezprzewodowego”. Potem można łączyć się z portem ADB. */
    suspend fun pair(host: String, port: Int, code: String) {
        AdbPairing.pair(host.trim(), port, code.trim(), vault.key(), tls, vault.keyName, lan::newSocket)
    }

    /** Usuwa pomocnika z TV. Wyłączenie w ustawieniach należy do wywołującego. */
    suspend fun removeHelper() {
        _helper.value = HelperState.Off
        link?.let { TvHelper.remove(it.connection) }
    }

    private fun start(profile: DeviceProfile, persistent: Boolean) {
        val previous = session
        _state.value = LinkState.Connecting(profile)
        session = scope.launch {
            previous?.cancelAndJoin()
            run(profile, persistent)
        }
    }

    private suspend fun run(initial: DeviceProfile, persistent: Boolean) = coroutineScope {
        var profile = initial
        var keepTrying = persistent
        var attempt = 0
        while (isActive) {
            _state.value = LinkState.Connecting(profile)
            val error = try {
                val link = open(profile)
                profile = link.profile
                keepTrying = true
                attempt = 0
                hold(link)
                null
            } catch (e: IOException) {
                classify(e)
            } catch (_: DifferentDeviceException) {
                LinkError.DIFFERENT_DEVICE
            }
            val temporary = error == null || error == LinkError.UNREACHABLE || error == LinkError.NO_LAN || error == LinkError.PROTOCOL
            if (!keepTrying || !temporary) {
                _state.value = LinkState.Disconnected(profile, error)
                return@coroutineScope
            }
            val pause = BACKOFF_MS[attempt.coerceAtMost(BACKOFF_MS.lastIndex)]
            attempt++
            while (wake.tryReceive().isSuccess) Unit
            _state.value = LinkState.Disconnected(profile, error ?: LinkError.UNREACHABLE, pause)
            withTimeoutOrNull(pause) { wake.receive() }
        }
    }

    private class DifferentDeviceException : Exception()

    private suspend fun open(profile: DeviceProfile): TvLink {
        val connection = AdbConnection.connect(
            host = profile.host,
            port = profile.port,
            key = vault.key(),
            tls = tls,
            keyName = vault.keyName,
            onApprovalNeeded = { _state.value = LinkState.Connecting(profile, awaitingApproval = true) },
            newSocket = lan::newSocket,
        )
        try {
            val specs = DeviceSpecs.read(connection)
            if (profile.identity != null && profile.identity != specs.identity) throw DifferentDeviceException()
            val updated = profile.copy(
                name = profile.name.ifBlank { specs.model.ifBlank { profile.host } },
                identity = specs.identity,
                summary = "Android ${specs.androidRelease} · ${specs.abis.firstOrNull().orEmpty()}",
                lastConnected = now(),
            )
            val id = profiles.save(updated)
            return TvLink(connection, specs, if (updated.id == 0L) updated.copy(id = id) else updated)
        } catch (e: Throwable) {
            connection.close()
            throw e
        }
    }

    /** Trzyma połączenie i pilnuje, czy żyje. TCP nie zauważy, że TV zniknął z sieci. */
    private suspend fun hold(link: TvLink) = coroutineScope {
        val connection = link.connection
        try {
            _state.value = LinkState.Connected(link)
            val heartbeat = launch {
                while (true) {
                    delay(HEARTBEAT_MS)
                    try {
                        connection.shell("true", HEARTBEAT_TIMEOUT_MS)
                    } catch (_: IOException) {
                        connection.close()
                    }
                }
            }
            connection.closed.await()
            heartbeat.cancel()
        } finally {
            connection.close()
        }
    }

    private suspend fun runHelper(link: TvLink) {
        var failures = 0
        while (!link.connection.isClosed) {
            _helper.value = HelperState.Starting
            var helper: TvHelper? = null
            try {
                helper = TvHelper.start(link.connection, helperBinary())
                _helper.value = HelperState.Ready(helper)
                val started = now()
                helper.closed.await()
                // System TV może ubić proces przy braku pamięci. Wtedy uruchamiamy go ponownie.
                if (now() - started > 60_000) failures = 0
                failures++
                _helper.value = HelperState.Failed("")
            } catch (e: IOException) {
                failures++
                _helper.value = HelperState.Failed(e.message.orEmpty())
            } finally {
                helper?.close()
            }
            if (failures >= 3) return
            delay(2_000L * failures)
        }
    }

    private fun classify(error: IOException): LinkError = when {
        error is AdbAuthException -> when (error.reason) {
            AdbAuthException.Reason.NOT_APPROVED -> LinkError.NOT_APPROVED
            AdbAuthException.Reason.NOT_PAIRED -> LinkError.NOT_PAIRED
        }
        error is AdbException && error !is PublicAddressException && lan.isPermitted && lan.isAvailable -> LinkError.PROTOCOL
        else -> lan.explain(error)
    }

    private companion object {
        val BACKOFF_MS = longArrayOf(1_000, 2_000, 4_000, 8_000, 15_000, 30_000)
        const val HEARTBEAT_MS = 15_000L
        const val HEARTBEAT_TIMEOUT_MS = 10_000L
    }
}
