package io.github.jack4b.leelboxpilot

import io.github.jack4b.leelboxpilot.data.DiscoveredDevice
import io.github.jack4b.leelboxpilot.data.DiscoveryKind
import io.github.jack4b.leelboxpilot.data.LanAccess
import io.github.jack4b.leelboxpilot.data.LinkState
import io.github.jack4b.leelboxpilot.data.PilotDatabase
import io.github.jack4b.leelboxpilot.data.ScanProgress
import io.github.jack4b.leelboxpilot.data.Sealer
import io.github.jack4b.leelboxpilot.remote.FakeTvRemote
import io.github.jack4b.leelboxpilot.tools.FakeTv
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.net.Socket

class FakeLan(override var isPermitted: Boolean = true, override var isAvailable: Boolean = true) : LanAccess {
    override val changes = emptyFlow<Boolean>()
    override fun newSocket() = Socket()
    var found: List<DiscoveredDevice> = listOf(DiscoveredDevice("Salon", "192.168.1.50", 5555, DiscoveryKind.ADB))
    override fun discover(): Flow<DiscoveredDevice> = flowOf(*found.toTypedArray())
    override fun scan(): Flow<ScanProgress> = flowOf(ScanProgress(254, 254, found))
    override fun localIpv4(peerHost: String?): String = "127.0.0.1"
}

object PlainSealer : Sealer {
    override fun seal(plain: ByteArray) = plain
    override fun open(sealed: ByteArray) = sealed
}

/** Aplikacja z bazą w pamięci, bez Keystore i usługi w tle. */
class TestApp : PilotApp() {
    val lan = FakeLan()
    private val lazyRemote = lazy { FakeTvRemote() }
    private val lazyCast = lazy { io.github.jack4b.leelboxpilot.remote.FakeCastTv() }

    /** Usługa pilota Wi-Fi pod tym samym adresem co [FakeTv]. */
    val remote by lazyRemote
    val castTv by lazyCast
    override val graph: AppGraph by lazy {
        AppGraph(this, PilotDatabase.inMemory(this), PlainSealer, lan, wifiPorts = remote.port to remote.pairingPort, castPort = castTv.port)
    }
    override fun start() = Unit
    fun closeCast() {
        if (lazyCast.isInitialized()) lazyCast.value.close()
    }

    fun pairWifi() = runBlocking {
        graph.settings.setWelcomed()
        graph.wifi.finishPairing("127.0.0.1", graph.wifi.startPairing("127.0.0.1"), remote.code!!)
        withTimeout(10_000) { graph.remote.first { it?.source == RemoteSource.WIFI } }
        Unit
    }

    fun connect(tv: FakeTv, name: String = "Salon") = runBlocking {
        graph.settings.setWelcomed()
        graph.link.connect("127.0.0.1", tv.adbd.port, name)
        withTimeout(10_000) { graph.link.state.first { it is LinkState.Connected } }
        Unit
    }
}
