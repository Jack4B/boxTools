package io.github.jack4b.leelboxpilot

import android.app.Application
import android.content.Context
import android.net.ssl.SSLSockets
import androidx.annotation.StringRes
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import io.github.jack4b.leelboxpilot.adb.AdbTls
import io.github.jack4b.leelboxpilot.adb.ShellResult
import io.github.jack4b.leelboxpilot.adb.shell
import io.github.jack4b.leelboxpilot.data.AppSettings
import io.github.jack4b.leelboxpilot.data.EventRecord
import io.github.jack4b.leelboxpilot.data.HelperDriver
import io.github.jack4b.leelboxpilot.data.HelperState
import io.github.jack4b.leelboxpilot.data.InputDriver
import io.github.jack4b.leelboxpilot.data.MissingKeyException
import io.github.jack4b.leelboxpilot.data.KeyVault
import io.github.jack4b.leelboxpilot.data.KeystoreSealer
import io.github.jack4b.leelboxpilot.data.Lan
import io.github.jack4b.leelboxpilot.data.LanAccess
import io.github.jack4b.leelboxpilot.data.LinkManager
import io.github.jack4b.leelboxpilot.data.LinkState
import io.github.jack4b.leelboxpilot.data.PilotDatabase
import io.github.jack4b.leelboxpilot.data.RemoteInput
import io.github.jack4b.leelboxpilot.data.Sealer
import io.github.jack4b.leelboxpilot.data.SettingsStore
import io.github.jack4b.leelboxpilot.data.ShellDriver
import io.github.jack4b.leelboxpilot.data.BluetoothDriver
import io.github.jack4b.leelboxpilot.data.BluetoothLink
import io.github.jack4b.leelboxpilot.data.BluetoothState
import io.github.jack4b.leelboxpilot.data.WifiDriver
import io.github.jack4b.leelboxpilot.data.WifiLink
import io.github.jack4b.leelboxpilot.data.WifiState
import io.github.jack4b.leelboxpilot.remote.WifiPairing
import io.github.jack4b.leelboxpilot.remote.WifiRemote
import io.github.jack4b.leelboxpilot.data.TvLink
import io.github.jack4b.leelboxpilot.tools.Backdoor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.IOException
import javax.net.ssl.SSLContext

enum class RemoteSource { WIFI, BLUETOOTH, ADB }

/** Droga, którą teraz idą klawisze. */
class ActiveRemote(val source: RemoteSource, val driver: InputDriver)

data class UiMessage(val text: String, val isError: Boolean = false)

/** Zdarzenia na pulpicie. Zapisujemy rodzaj, nie gotowe zdanie, żeby język dało się zmienić. */
enum class EventKind { CONNECTED, INSTALLED, SNAPSHOT, DEBLOAT, ROLLBACK, CACHE, REPORT, MACRO, BACKUP, GUARD }

/** Ręczne wstrzykiwanie zależności: jeden obiekt na proces (ADR-008). */
class AppGraph(
    val app: Application,
    val database: PilotDatabase = PilotDatabase.open(app),
    sealer: Sealer = KeystoreSealer(app),
    val lan: LanAccess = Lan(app),
    /** Port pilota i port parowania; inne tylko w testach. */
    wifiPorts: Pair<Int, Int> = WifiRemote.PORT to WifiPairing.PORT,
    castPort: Int = io.github.jack4b.leelboxpilot.remote.CastClient.PORT,
    val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
) {
    private val context: Context get() = app

    /** Czy widać któryś ekran aplikacji. Aktualizacja w tle wtedy czeka, a odpytywanie TV działa tylko wtedy. */
    val visible = MutableStateFlow(false)
    val isVisible get() = visible.value
    val settings = SettingsStore(PreferenceDataStoreFactory.create(scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)) { File(app.filesDir, "settings.preferences_pb") })
    val appSettings: StateFlow<AppSettings?> = settings.settings.stateIn(scope, SharingStarted.Eagerly, null)

    val vault = KeyVault(app.noBackupFilesDir, sealer)
    private val tls = AdbTls({ SSLContext.getInstance("TLSv1.3") }) { socket, label, length -> SSLSockets.exportKeyingMaterial(socket, label, null, length) ?: throw IOException("TLS") }

    val link = LinkManager(
        scope, vault, lan, database.profiles(), settings.settings, tls,
        helperBinary = { runInterruptible(Dispatchers.IO) { app.assets.open("tv-helper.apk").use { it.readBytes() } } },
    )

    val wifi = WifiLink(
        scope, vault, lan, database.wifiTvs(), link.state.map { it.profile?.host }.distinctUntilChanged(),
        app.getString(R.string.app_name), wifiPorts.first, wifiPorts.second,
    )
    val bluetooth = BluetoothLink(app)

    private val adbDriver: StateFlow<InputDriver?> = combine(link.state, link.helper) { state, helper ->
        val current = (state as? LinkState.Connected)?.link
        when {
            current == null -> null
            helper is HelperState.Ready -> HelperDriver(helper.helper, current.connection)
            else -> ShellDriver(current.connection, scope)
        }
    }.stateIn(scope, SharingStarted.Eagerly, null)

    /**
     * Klawisze idą drogą zwykłych pilotów: Wi-Fi, potem Bluetooth. ADB zastępuje je tylko wtedy, gdy nic innego nie działa.
     * Sterownik jest wspólny dla całego połączenia, bo pamięta przytrzymane klawisze.
     */
    val remote: StateFlow<ActiveRemote?> = combine(wifi.state, bluetooth.state, adbDriver) { wifi, bluetoothState, adb ->
        when {
            wifi is WifiState.Connected -> ActiveRemote(RemoteSource.WIFI, WifiDriver(wifi.remote, adb))
            bluetoothState == BluetoothState.CONNECTED -> ActiveRemote(RemoteSource.BLUETOOTH, BluetoothDriver(bluetooth, adb))
            adb != null -> ActiveRemote(RemoteSource.ADB, adb)
            else -> null
        }
    }.stateIn(scope, SharingStarted.Eagerly, null)
    val input = RemoteInput(scope) { remote.value?.driver }

    /** Łączy wszystko, co użytkownik wcześniej sparował. */
    suspend fun autoConnect() {
        val current = settings.settings.first()
        if (current.autoConnect) {
            wifi.start()
            current.bluetoothTv?.let(bluetooth::connect)
        } else wifi.retryNow()
        link.autoConnect()
    }

    suspend fun disconnect() {
        mediaCast.stop()
        nowPlaying.clear()
        wifi.stop()
        bluetooth.disconnect()
        link.disconnect()
    }

    private val _messages = MutableSharedFlow<UiMessage>(extraBufferCapacity = 8)
    val messages: SharedFlow<UiMessage> = _messages.asSharedFlow()

    val files = PhoneFiles(app)
    val transfers = Transfers(files)
    val operations = Operations(scope, ::report)
    val labels = AppLabels(scope, File(app.cacheDir, "icons"), link.helper)
    val installer = Installer(app, files, operations, database.tools(), settings, { link.link }) { packageName ->
        labels.refresh()
        event(EventKind.INSTALLED, labels.name(packageName))
    }
    /** Prośby o uruchomienie makra z dowolnego ekranu; potwierdzenie pokazuje wspólny arkusz. */
    val macroRequests = MutableSharedFlow<Long>(extraBufferCapacity = 1)
    val snapshots = Snapshots(this)
    val macros = MacroCenter(this)
    val capture = Capture(this)
    val mediaCast = MediaCastManager(this, castPort)
    val nowPlaying = NowPlayingMonitor(this)
    val elevated by lazy { Elevated(app) }
    val updates = Updates(this)

    /** Znane backdoory na połączonym boxie. Pulpit i ekran bezpieczeństwa pokazują ten sam wynik. */
    val threats = MutableStateFlow<List<Backdoor.Finding>>(emptyList())

    init {
        // Utratę połączenia widać na ekranie pilota, a brakujący klawisz po prostu nic by nie zrobił.
        scope.launch {
            link.state.map { (it as? LinkState.Connected)?.link }.distinctUntilChanged().collectLatest { link ->
                threats.value = emptyList()
                try {
                    if (link != null) guard(link)
                } catch (_: IOException) {
                    // Zerwane połączenie: sprawdzimy po następnym.
                }
            }
        }
        scope.launch { input.failures.filterIsInstance<MissingKeyException>().collect { message(R.string.key_missing) } }
    }

    fun message(@StringRes text: Int, vararg args: Any) {
        _messages.tryEmit(UiMessage(app.getString(text, *args)))
    }

    fun report(error: Throwable) {
        if (error is CancellationException) return
        _messages.tryEmit(UiMessage(error.message?.takeIf(String::isNotBlank) ?: app.getString(R.string.error_unknown, error.javaClass.simpleName), isError = true))
    }

    /** Zadanie, którego wynik nie zależy od ekranu. Błąd trafia do paska komunikatów. */
    fun launch(block: suspend CoroutineScope.() -> Unit) = scope.launch {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            report(e)
        }
    }

    fun requireLink(): TvLink = link.link ?: throw IOException(app.getString(R.string.error_no_link))

    suspend fun shell(command: String, timeoutMs: Long = 30_000): ShellResult = requireLink().connection.shell(command, timeoutMs)

    /** Jak [shell], ale niepowodzenie polecenia to błąd z jego treścią. */
    suspend fun run(command: String, timeoutMs: Long = 30_000): String {
        val result = shell(command, timeoutMs)
        // `pm` i `am` potrafią zwrócić kod 0 mimo błędu.
        val failed = !result.isSuccess || result.stdout.startsWith("Failure") || result.stderr.startsWith("Error") || result.stdout.startsWith("Error:")
        if (failed) throw IOException(result.message.ifBlank { app.getString(R.string.error_exit_code, result.exitCode) })
        return result.stdout
    }

    /** Restart zrywa połączenie, zanim polecenie zdąży odpowiedzieć, więc brak odpowiedzi nie jest błędem. */
    fun power(command: String) = launch {
        try {
            run(command, 8_000)
        } catch (_: IOException) {
        }
    }

    /** Strażnik: sprawdza box i ponownie wyłącza to, co ktoś już zabezpieczył, a co się włączyło. Niczego nowego nie rusza sam. */
    private suspend fun guard(link: TvLink) {
        val device = link.specs.identity + "|"
        val guarded = settings.settings.first().guarded.filter { it.startsWith(device) }.map { it.removePrefix(device) }.toSet()
        val found = Backdoor.quick(link.connection, Backdoor.PACKAGES + guarded)
        threats.value = found
        val returned = found.filter { it.packageName in guarded && it.state == Backdoor.State.ACTIVE }
        if (returned.isEmpty()) return
        returned.forEach { Backdoor.secure(link.connection, it.packageName) }
        threats.value = Backdoor.quick(link.connection, Backdoor.PACKAGES + guarded)
        val names = returned.joinToString { it.packageName }
        event(EventKind.GUARD, names)
        message(R.string.event_guard, names)
    }

    suspend fun event(kind: EventKind, subject: String = "") {
        database.tools().addEvent(EventRecord(kind = kind.name, subject = subject, time = System.currentTimeMillis()))
        database.tools().trimEvents()
    }

    /** Dla widżetu: łączy pilota z ostatnim TV, jeśli trzeba. */
    suspend fun ensureRemote(timeoutMs: Long = 8_000): Boolean {
        if (remote.value != null) return true
        autoConnect()
        return withTimeoutOrNull(timeoutMs) { remote.filterNotNull().first() } != null
    }

    /** Dla treści z „Udostępnij”: czeka na połączenie, którym da się coś otworzyć na TV, czyli Wi-Fi albo ADB. */
    suspend fun ensureTv(timeoutMs: Long = 8_000): Boolean {
        fun ready(wifi: WifiState, adb: LinkState) = wifi is WifiState.Connected || adb is LinkState.Connected
        if (ready(wifi.state.value, link.state.value)) return true
        message(R.string.share_connecting)
        autoConnect()
        return withTimeoutOrNull(timeoutMs) { combine(wifi.state, link.state, ::ready).first { it } } != null
    }

    /** Dla kafelka i makr: łączy przez ADB z ostatnią przystawką, jeśli trzeba. */
    suspend fun ensureLink(timeoutMs: Long = 8_000): Boolean {
        if (link.link != null) return true
        link.autoConnect()
        return withTimeoutOrNull(timeoutMs) { link.state.filterIsInstance<LinkState.Connected>().first() } != null
    }

    /**
     * Otwiera link (np. YouTube, Spotify, Twitch) bezpośrednio na TV: najpierw po Wi-Fi (`RemoteAppLinkLaunchRequest`,
     * bez potrzeby ADB), a jeśli pilot Wi-Fi jest niedostępny — przez ADB `ACTION_VIEW`.
     */
    suspend fun openOnTv(url: String): Boolean {
        val trimmed = url.trim()
        if (trimmed.isEmpty() || trimmed.any { it.isISOControl() }) return false
        val wifiRemote = (wifi.state.value as? WifiState.Connected)?.remote
        if (wifiRemote != null && wifiRemote.supportsAppLinks) {
            try {
                wifiRemote.openLink(trimmed)
                return true
            } catch (_: IOException) {
                // Zostaje ADB.
            }
        }
        val adbLink = link.link ?: return false
        val out = try {
            adbLink.connection.shell("am start -a android.intent.action.VIEW -d ${io.github.jack4b.leelboxpilot.tools.Shell.quote(trimmed)}")
        } catch (_: IOException) {
            return false
        }
        val combined = "${out.stdout}\n${out.stderr}"
        return out.isSuccess && !combined.contains("Error:", ignoreCase = true)
    }
}

val Context.graph: AppGraph get() = (applicationContext as PilotApp).graph
