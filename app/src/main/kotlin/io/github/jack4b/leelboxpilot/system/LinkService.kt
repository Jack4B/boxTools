package io.github.jack4b.leelboxpilot.system

import android.app.ForegroundServiceStartNotAllowedException
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import io.github.jack4b.leelboxpilot.MainActivity
import io.github.jack4b.leelboxpilot.Operation
import io.github.jack4b.leelboxpilot.R
import io.github.jack4b.leelboxpilot.data.LinkError
import io.github.jack4b.leelboxpilot.data.LinkState
import io.github.jack4b.leelboxpilot.data.WifiState
import io.github.jack4b.leelboxpilot.graph
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** Trzyma połączenie i transfery, gdy aplikacja jest w tle. Bez niej ColorOS ubija proces po chwili. */
class LinkService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val cpuLock by lazy { getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "kanapilot:pokaz").apply { setReferenceCounted(false) } }

    @Suppress("DEPRECATION") // Następca działa tylko przy włączonym ekranie.
    private val wifiLock by lazy { getSystemService(WifiManager::class.java).createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "kanapilot:pokaz").apply { setReferenceCounted(false) } }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.notification_channel), NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) },
        )
        ServiceCompat.startForeground(this, ID, notification(graph.link.state.value, null), ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        scope.launch {
            val waiting = combine(graph.link.state, graph.wifi.state, graph.remote, graph.mediaCast.state) { adb, wifi, remote, cast ->
                cast.isActive || remote != null || adb is LinkState.Connected || adb is LinkState.Connecting || (adb as? LinkState.Disconnected)?.retryInMs != null ||
                    wifi is WifiState.Connecting || (wifi as? WifiState.Failed)?.let { it.error != LinkError.NOT_PAIRED } == true
            }.distinctUntilChanged()
            // Treść powiadomienia zależy też od pilota i nazwy TV, więc ich zmiana musi je odświeżyć.
            val remotes = combine(graph.link.state, graph.remote, graph.wifi.state) { state, _, _ -> state }
            combine(
                remotes,
                graph.operations.active.map { it.firstOrNull() },
                graph.settings.settings.map { it.keepInBackground },
                waiting,
                graph.mediaCast.state.map { it.isActive to it.current?.name }.distinctUntilChanged(),
            ) { state, operation, keep, wait, (casting, _) ->
                Triple(state, operation, (keep && wait) || casting)
            }.collectLatest { (state, operation, keep) ->
                getSystemService(NotificationManager::class.java).notify(ID, notification(state, operation))
                if (!keep) stopSelf()
                // Powiadomienie najwyżej raz na pół sekundy, resztę postępu pomijamy.
                if (operation != null) delay(500)
            }
        }
        scope.launch { graph.mediaCast.state.map { it.needsAwake }.distinctUntilChanged().collect(::keepAwake) }
        scope.launch {
            // TV bywa wyłączone na noc. Po kwadransie bez połączenia nie ma sensu trzymać usługi.
            combine(graph.link.state, graph.remote, graph.mediaCast.state) { state, remote, cast ->
                state is LinkState.Connected || remote != null || cast.isActive
            }.distinctUntilChanged().collectLatest { connected ->
                if (!connected) {
                    delay(15 * 60_000L)
                    graph.disconnect()
                    stopSelf()
                }
            }
        }
    }

    /** Pokaz slajdów odlicza czas i wysyła pliki także przy zgaszonym ekranie, więc telefon nie może wtedy zasnąć. */
    private fun keepAwake(on: Boolean) {
        if (on) {
            cpuLock.acquire(AWAKE_LIMIT_MS)
            wifiLock.acquire()
        } else {
            if (cpuLock.isHeld) cpuLock.release()
            if (wifiLock.isHeld) wifiLock.release()
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_DISCONNECT) graph.launch { graph.disconnect() }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        keepAwake(false)
        super.onDestroy()
    }

    private fun notification(state: LinkState, operation: Operation?): Notification {
        val cast = graph.mediaCast.state.value
        val name = state.profile?.name.orEmpty().ifEmpty { (graph.wifi.state.value as? WifiState.Connected)?.tv?.name ?: getString(R.string.app_name) }
        val text = when {
            operation != null -> operation.title
            cast.isActive && cast.current != null -> getString(R.string.media_notification, cast.current!!.name)
            state is LinkState.Connected || graph.remote.value != null -> getString(R.string.state_connected)
            else -> getString(R.string.state_reconnecting)
        }
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val remote = PendingIntent.getActivity(this, 1, Intent(this, CompactRemoteActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE)
        val disconnect = PendingIntent.getService(this, 2, Intent(this, LinkService::class.java).setAction(ACTION_DISCONNECT), PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_tile).setContentTitle(name).setContentText(text).setContentIntent(open)
            .setOngoing(true).setOnlyAlertOnce(true).setShowWhen(false)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_DEFERRED)
            .apply { operation?.progress?.let { setProgress(100, (it * 100).toInt(), false) } }
            .addAction(0, getString(R.string.tab_remote), remote)
            .addAction(0, getString(R.string.disconnect), disconnect)
            .build()
    }

    companion object {
        private const val CHANNEL = "link"
        private const val ID = 1

        /** Zapomniany pokaz nie rozładuje telefonu do końca. */
        private const val AWAKE_LIMIT_MS = 12 * 3_600_000L
        private const val ACTION_DISCONNECT = "disconnect"

        fun start(context: Context) {
            try {
                context.startForegroundService(Intent(context, LinkService::class.java))
            } catch (_: ForegroundServiceStartNotAllowedException) {
                // Połączenie wróciło, gdy aplikacja była w tle. Usługa ruszy po jej otwarciu.
            }
        }
    }
}
