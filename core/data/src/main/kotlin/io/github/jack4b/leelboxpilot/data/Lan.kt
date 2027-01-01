package io.github.jack4b.leelboxpilot.data

import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import io.github.jack4b.leelboxpilot.adb.AdbConnection
import io.github.jack4b.leelboxpilot.adb.LanGuard
import java.net.NetworkInterface
import java.net.SocketException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import java.io.IOException
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.resume

enum class DiscoveryKind { ADB, WIRELESS_DEBUGGING, PAIRING, TV }

data class DiscoveredDevice(val name: String, val host: String, val port: Int, val kind: DiscoveryKind)

data class ScanProgress(val checked: Int, val total: Int, val found: List<DiscoveredDevice>)

/** Sieć lokalna telefonu: Wi-Fi albo Ethernet, nigdy dane komórkowe. */
class Lan(private val context: Context) : LanAccess {
    private val connectivity = context.getSystemService(ConnectivityManager::class.java)
    private val nsd = context.getSystemService(NsdManager::class.java)
    private val resolving = Mutex()

    @Suppress("DEPRECATION") // Jedyny sposób, by znaleźć Wi-Fi, gdy domyślną siecią są dane komórkowe.
    private fun network(): Network? = connectivity.allNetworks.firstOrNull { network ->
        val capabilities = connectivity.getNetworkCapabilities(network) ?: return@firstOrNull false
        LAN_TRANSPORTS.any(capabilities::hasTransport) && !capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
    }

    /** Od Androida 17 sieć lokalna wymaga osobnej zgody. */
    override val isPermitted: Boolean
        get() = Build.VERSION.SDK_INT < 37 || context.checkSelfPermission(LOCAL_NETWORK_PERMISSION) == PackageManager.PERMISSION_GRANTED

    override val isAvailable: Boolean get() = network() != null

    /**
     * Gniazdo związane z siecią lokalną. Bez tego Android przy Wi-Fi bez internetu wysłałby
     * połączenie przez dane komórkowe i przystawka byłaby nieosiągalna.
     */
    override fun newSocket(): Socket = Socket().also { socket ->
        try {
            network()?.bindSocket(socket)
        } catch (_: IOException) {
            // Np. VPN z blokadą obejścia. Zwykłe gniazdo to najlepsze, co zostaje.
        }
    }

    /** Sygnał, że warto spróbować połączyć się ponownie. */
    override val changes: Flow<Boolean> = callbackFlow {
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) { trySend(true) }
            override fun onLost(network: Network) { trySend(isAvailable) }
        }
        val request = NetworkRequest.Builder().removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        LAN_TRANSPORTS.forEach(request::addTransportType)
        connectivity.registerNetworkCallback(request.build(), callback)
        awaitClose { connectivity.unregisterNetworkCallback(callback) }
    }.conflate()

    /** Usługi ogłaszane w sieci. Android TV zwykle ogłasza pilota, nawet gdy ADB na 5555 milczy. */
    override fun discover(): Flow<DiscoveredDevice> = channelFlow {
        SERVICES.forEach { (type, kind) ->
            launch {
                services(type).collect { service ->
                    val address = resolve(service) ?: return@collect
                    val host = address.first
                    if (!LanGuard.isLocal(host) || isOwnAddress(host)) return@collect
                    val port = if (kind == DiscoveryKind.TV) AdbConnection.DEFAULT_PORT else address.second
                    host.hostAddress?.let { send(DiscoveredDevice(service.serviceName, it.substringBefore('%'), port, kind)) }
                }
            }
        }
    }

    private fun services(type: String): Flow<NsdServiceInfo> = callbackFlow {
        val listener = object : NsdManager.DiscoveryListener {
            override fun onServiceFound(info: NsdServiceInfo) { trySend(info) }
            override fun onServiceLost(info: NsdServiceInfo) = Unit
            override fun onDiscoveryStarted(type: String) = Unit
            override fun onDiscoveryStopped(type: String) = Unit
            override fun onStartDiscoveryFailed(type: String, code: Int) { close() }
            override fun onStopDiscoveryFailed(type: String, code: Int) = Unit
        }
        nsd.discoverServices(type, NsdManager.PROTOCOL_DNS_SD, listener)
        awaitClose { runCatching { nsd.stopServiceDiscovery(listener) } }
    }

    /** NsdManager do Androida 13 rozwiązuje tylko jedną nazwę naraz. */
    @Suppress("DEPRECATION")
    private suspend fun resolve(service: NsdServiceInfo): Pair<InetAddress, Int>? = resolving.withLock {
        suspendCancellableCoroutine { continuation ->
            nsd.resolveService(
                service,
                object : NsdManager.ResolveListener {
                    override fun onResolveFailed(info: NsdServiceInfo, code: Int) {
                        if (continuation.isActive) continuation.resume(null)
                    }

                    override fun onServiceResolved(info: NsdServiceInfo) {
                        if (continuation.isActive) continuation.resume(info.host?.let { it to info.port })
                    }
                },
            )
        }
    }

    /** Sprawdza port 5555 w podsieci telefonu. Ograniczona równoległość, by nie zalać routera. */
    override fun scan(): Flow<ScanProgress> = channelFlow {
        val link = network()?.let(connectivity::getLinkProperties)?.linkAddresses.orEmpty()
            .firstOrNull { it.address is Inet4Address && LanGuard.isLocal(it.address) } ?: throw IOException("Brak sieci lokalnej")
        val hosts = SubnetScan.hosts(link.address.address, link.prefixLength)
        val checked = AtomicInteger()
        val found = CopyOnWriteArrayList<DiscoveredDevice>()
        val limit = Semaphore(SCAN_PARALLELISM)
        send(ScanProgress(0, hosts.size, emptyList()))
        coroutineScope {
            hosts.forEach { address ->
                launch {
                    limit.withPermit {
                        if (isOpen(address)) found += DiscoveredDevice("", address.hostAddress!!, AdbConnection.DEFAULT_PORT, DiscoveryKind.ADB)
                    }
                    send(ScanProgress(checked.incrementAndGet(), hosts.size, found.toList()))
                }
            }
        }
    }.conflate().flowOn(Dispatchers.IO)

    override fun localIpv4(peerHost: String?): String? {
        val peer = peerHost?.trim()?.takeIf { it.isNotEmpty() }?.let { runCatching { LanGuard.resolve(it) }.getOrNull() }
        val candidates = network()?.let(connectivity::getLinkProperties)?.linkAddresses.orEmpty()
            .filter { it.address is Inet4Address && !it.address.isLoopbackAddress && LanGuard.isLocal(it.address) }
        if (peer is Inet4Address) {
            candidates.firstOrNull { sameSubnet(it.address.address, peer.address, it.prefixLength) }?.let {
                return it.address.hostAddress
            }
            // Gdy aktywna sieć ma inny interfejs (np. punkt dostępu / Ethernet), tabela routingu jądra wskaże właściwy IP.
            runCatching {
                java.net.DatagramSocket().use { probe ->
                    probe.connect(peer, 8009)
                    val local = probe.localAddress
                    if (local is Inet4Address && !local.isLoopbackAddress && LanGuard.isLocal(local)) {
                        return local.hostAddress
                    }
                }
            }.let {}
        }
        return candidates.firstOrNull()?.address?.hostAddress
    }

    private fun sameSubnet(a: ByteArray, b: ByteArray, prefixLength: Int): Boolean {
        if (a.size != 4 || b.size != 4 || prefixLength !in 0..32) return false
        val mask = if (prefixLength == 0) 0 else -1 shl (32 - prefixLength)
        fun toInt(x: ByteArray) = ((x[0].toInt() and 0xff) shl 24) or ((x[1].toInt() and 0xff) shl 16) or ((x[2].toInt() and 0xff) shl 8) or (x[3].toInt() and 0xff)
        return (toInt(a) and mask) == (toInt(b) and mask)
    }

    private suspend fun isOpen(address: InetAddress): Boolean = runInterruptible(Dispatchers.IO) {
        try {
            newSocket().use { it.connect(InetSocketAddress(address, AdbConnection.DEFAULT_PORT), SCAN_TIMEOUT_MS) }
            true
        } catch (_: IOException) {
            false
        }
    }

    companion object {
        const val LOCAL_NETWORK_PERMISSION = "android.permission.ACCESS_LOCAL_NETWORK"
        private const val SCAN_PARALLELISM = 32
        private const val SCAN_TIMEOUT_MS = 600
        private val LAN_TRANSPORTS = listOf(NetworkCapabilities.TRANSPORT_WIFI, NetworkCapabilities.TRANSPORT_ETHERNET)
        private val SERVICES = mapOf(
            "_adb-tls-connect._tcp" to DiscoveryKind.WIRELESS_DEBUGGING,
            "_adb-tls-pairing._tcp" to DiscoveryKind.PAIRING,
            "_adb._tcp" to DiscoveryKind.ADB,
            "_androidtvremote2._tcp" to DiscoveryKind.TV,
        )
    }
}

/** Telefon z włączonym debugowaniem bezprzewodowym też ogłasza ADB, a nie jest przystawką. */
internal fun isOwnAddress(address: InetAddress): Boolean = try {
    NetworkInterface.getByInetAddress(address) != null
} catch (_: SocketException) {
    false
}

internal object SubnetScan {
    /** Większe podsieci ograniczamy do /22 (1022 adresy) wokół telefonu, bo skan trwałby minutami. */
    fun hosts(own: ByteArray, prefixLength: Int): List<InetAddress> {
        val bits = 32 - prefixLength.coerceIn(22, 30)
        val address = own.fold(0L) { value, byte -> value shl 8 or (byte.toLong() and 0xff) }
        val network = address shr bits shl bits
        return (1 until (1L shl bits) - 1).map { network + it }.filter { it != address }.map { value ->
            InetAddress.getByAddress(ByteArray(4) { (value shr (24 - 8 * it)).toByte() })
        }
    }
}
