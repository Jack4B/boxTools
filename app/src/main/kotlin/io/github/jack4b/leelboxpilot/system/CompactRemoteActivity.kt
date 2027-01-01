package io.github.jack4b.leelboxpilot.system

import android.content.Intent
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import io.github.jack4b.leelboxpilot.MainActivity
import io.github.jack4b.leelboxpilot.PilotRoot
import io.github.jack4b.leelboxpilot.R
import io.github.jack4b.leelboxpilot.design.*
import io.github.jack4b.leelboxpilot.feature.Dpad
import io.github.jack4b.leelboxpilot.feature.NavigationKeys
import io.github.jack4b.leelboxpilot.feature.PowerKey
import io.github.jack4b.leelboxpilot.feature.RemoteOffline
import io.github.jack4b.leelboxpilot.feature.VoiceSheet
import io.github.jack4b.leelboxpilot.feature.rememberRemote
import io.github.jack4b.leelboxpilot.feature.rememberVoiceController
import io.github.jack4b.leelboxpilot.graph
import io.github.jack4b.leelboxpilot.tools.Keys
import io.github.jack4b.leelboxpilot.ui.*
import kotlinx.coroutines.launch
import io.github.jack4b.leelboxpilot.design.R as Icons

/** Mały pilot nad innymi aplikacjami, otwierany z kafelka i powiadomienia. Klawisze głośności telefonu sterują TV. */
class CompactRemoteActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        window.isNavigationBarContrastEnforced = false
        lifecycleScope.launch { graph.autoConnect() }
        setContent { PilotRoot(graph) { Panel(::finish) { startActivity(Intent(this, MainActivity::class.java)); finish() } } }
    }

    private var held: Int? = null

    private fun volumeKey(code: Int) = when (code) {
        KeyEvent.KEYCODE_VOLUME_UP -> Keys.VOLUME_UP
        KeyEvent.KEYCODE_VOLUME_DOWN -> Keys.VOLUME_DOWN
        else -> null
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        val key = volumeKey(keyCode) ?: return super.onKeyDown(keyCode, event)
        if (event.repeatCount == 0) {
            held = key
            graph.input.press(key)
        }
        return true
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        val key = volumeKey(keyCode) ?: return super.onKeyUp(keyCode, event)
        held = null
        graph.input.release(key)
        return true
    }

    override fun onStop() {
        // Puszczenia klawisza po zamknięciu okna już nie zobaczymy, a głośność nie może rosnąć bez końca.
        held?.let(graph.input::release)
        held = null
        super.onStop()
    }
}

@Composable
private fun Panel(onClose: () -> Unit, onOpen: () -> Unit) {
    val graph = LocalGraph.current
    val link = rememberLink()
    val input = graph.input
    val enabled = rememberRemote() != null
    val voice = rememberVoiceController()
    Box(Modifier.fillMaxSize().clickable(remember { MutableInteractionSource() }, null, onClickLabel = t(R.string.close), onClick = onClose), Alignment.BottomCenter) {
        Column(
            Modifier.widthIn(max = 480.dp).fillMaxWidth().clip(RoundedCornerShape(topStart = 32.dp, topEnd = 32.dp)).background(PilotColors.background)
                .clickable(remember { MutableInteractionSource() }, null, onClick = {}).navigationBarsPadding().padding(16.dp),
            Arrangement.spacedBy(12.dp), Alignment.CenterHorizontally,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(link?.profile?.name ?: t(R.string.app_name), Modifier.weight(1f).padding(start = 8.dp), style = MaterialTheme.typography.titleLarge, color = PilotColors.onBackground)
                PowerKey(enabled)
                IconAction(Icons.drawable.ic_open_in_new, t(R.string.open_app), onOpen, tint = PilotColors.onBackground)
                IconAction(Icons.drawable.ic_close, t(R.string.close), onClose, tint = PilotColors.onBackground)
            }
            if (!enabled) RemoteOffline(onOpen)
            Dpad(input, enabled, Modifier.widthIn(max = 300.dp))
            NavigationKeys(input, enabled, voice.start, voice.isActive)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(Triple(Icons.drawable.ic_volume_down, R.string.key_volume_down, Keys.VOLUME_DOWN), Triple(Icons.drawable.ic_play_pause, R.string.key_play, Keys.PLAY_PAUSE), Triple(Icons.drawable.ic_volume_up, R.string.key_volume_up, Keys.VOLUME_UP)).forEach { (icon, label, code) ->
                    RemoteKey(icon, t(label), { input.press(code) }, { input.release(code) }, Modifier.weight(1f).height(72.dp), enabled, iconSize = 34.dp)
                }
            }
        }
    }
    VoiceSheet(voice)
}
