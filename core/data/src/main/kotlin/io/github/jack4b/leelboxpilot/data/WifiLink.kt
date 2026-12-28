package io.github.jack4b.leelboxpilot.data

import io.github.jack4b.leelboxpilot.adb.PublicAddressException
import io.github.jack4b.leelboxpilot.remote.RemoteException
import io.github.jack4b.leelboxpilot.remote.RemoteNotPairedException
import io.github.jack4b.leelboxpilot.remote.WifiPairing
import io.github.jack4b.leelboxpilot.remote.WifiRemote
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException

sealed interface WifiState {
    /** Nie ma sparowanego TV albo użytkownik nie chce się łączyć. */
    data object Off : WifiState
    data class Connecting(val tv: WifiTv) : WifiState
    class Connected(val tv: WifiTv, val remote: WifiRemote) : WifiState

    /** [LinkError.NOT_PAIRED] wymaga ponownego parowania, po innych błędach próba powtarza się sama. */
    data class Failed(val tv: WifiTv, val error: LinkError) : WifiState
}

/** Pilot przez Wi-Fi do sparowanego TV. Działa bez ADB i wraca sam po uśpieniu TV albo zerwaniu sieci. */
class WifiLink(
    private val scope: CoroutineScope,
    private val vault: KeyVault,
    private val lan: LanAccess,
    private val remotes: WifiTvDao,
    /** Adres TV, z którym aplikacja łączy się przez ADB. Oba połączenia mają dotyczyć tego samego urządzenia. */
    target: Flow<String?>,
    private val phoneName: String,
    private val port: Int = WifiRemote.PORT,
    private val pairingPort: Int = WifiPairing.PORT,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val _state = MutableStateFlow<WifiState>(WifiState.Off)
    val state: StateFlow<WifiState> = _state.asStateFlow()
    val paired: Flow<List<WifiTv>> = remotes.all()
    private val wanted = MutableStateFlow(false)
    private val wake = Channel<Unit>(Channel.CONFLATED)

    init {
        scope.launch { lan.changes.collect { available -> if (available) retryNow() } }
        scope.launch {
            combine(paired, target, wanted) { all, host, on -> if (on) choose(all, host) else null }
                .distinctUntilChanged { a, b -> a?.host == b?.host && a?.pin == b?.pin }
                .collectLatest { tv -> if (tv == null) _state.value = WifiState.Off else run(tv) }
        }
    }

    /** Klawisze nigdy nie mogą trafić do innego TV niż to, które widać w aplikacji. */
    private fun choose(all: List<WifiTv>, host: String?) = if (host != null) all.firstOrNull { it.host == host } else all.maxByOrNull { it.lastUsed }

    fun start() {
        wanted.value = true
        retryNow()
    }

    fun stop() {
        wanted.value = false
    }

    fun retryNow() {
        wake.trySend(Unit)
    }

    /** Po powrocie z tej funkcji na TV widać kod. */
    suspend fun startPairing(host: String): WifiPairing = WifiPairing.start(host.trim(), vault.key(), phoneName, lan::newSocket, pairingPort)

    suspend fun finishPairing(host: String, pairing: WifiPairing, code: String) {
        val pin = pairing.finish(code)
        remotes.save(WifiTv(host.trim(), pairing.tvName.ifBlank { host.trim() }, pin, now()))
        start()
    }

    suspend fun forget(tv: WifiTv) = remotes.delete(tv)

    private suspend fun run(tv: WifiTv) {
        var attempt = 0
        while (true) {
            _state.value = WifiState.Connecting(tv)
            try {
                val remote = WifiRemote.connect(tv.host, vault.key(), tv.pin, lan::newSocket, port)
                remote.use {
                    attempt = 0
                    _state.value = WifiState.Connected(tv, remote)
                    remotes.save(tv.copy(lastUsed = now()))
                    remote.closed.await()
                }
                _state.value = WifiState.Failed(tv, LinkError.UNREACHABLE)
            } catch (e: IOException) {
                val error = lan.explain(e)
                _state.value = WifiState.Failed(tv, error)
                // Tuż po sparowaniu usługa na TV restartuje się i przez chwilę może nie znać telefonu.
                if (error == LinkError.NOT_PAIRED && attempt >= 2 || error == LinkError.PUBLIC_ADDRESS) awaitCancellation()
            }
            while (wake.tryReceive().isSuccess) Unit
            withTimeoutOrNull(BACKOFF_MS[attempt.coerceAtMost(BACKOFF_MS.lastIndex)]) { wake.receive() }
            attempt++
        }
    }

    private companion object {
        val BACKOFF_MS = longArrayOf(500, 1_000, 2_000, 5_000, 10_000, 30_000)
    }
}

/** Przyczyna niepowodzenia zrozumiała dla człowieka. */
fun LanAccess.explain(error: IOException): LinkError = when {
    error is PublicAddressException -> LinkError.PUBLIC_ADDRESS
    error is RemoteNotPairedException -> LinkError.NOT_PAIRED
    !isPermitted -> LinkError.NO_PERMISSION
    !isAvailable -> LinkError.NO_LAN
    error is RemoteException -> LinkError.PROTOCOL
    else -> LinkError.UNREACHABLE
}
