package io.github.jack4b.leelboxpilot.system

import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import io.github.jack4b.leelboxpilot.R
import io.github.jack4b.leelboxpilot.data.LinkState
import io.github.jack4b.leelboxpilot.graph
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** Kafelek w szybkich ustawieniach: łączy z ostatnią przystawką i otwiera mały pilot. */
class RemoteTile : TileService() {
    private var watching: Job? = null

    override fun onStartListening() {
        watching = CoroutineScope(Dispatchers.Main.immediate).launch {
            graph.link.state.collect { state ->
                qsTile?.apply {
                    this.state = if (state is LinkState.Connected) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
                    label = getString(R.string.tile_label)
                    subtitle = when (state) {
                        is LinkState.Connected -> state.profile.name
                        is LinkState.Connecting -> getString(R.string.state_connecting)
                        is LinkState.Disconnected -> getString(R.string.state_disconnected)
                    }
                    updateTile()
                }
            }
        }
    }

    override fun onStopListening() {
        watching?.cancel()
    }

    override fun onClick() {
        graph.launch { graph.link.autoConnect() }
        val intent = Intent(this, CompactRemoteActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= 34) {
            startActivityAndCollapse(PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        } else {
            @Suppress("DEPRECATION", "StartActivityAndCollapseDeprecated")
            startActivityAndCollapse(intent)
        }
    }
}
