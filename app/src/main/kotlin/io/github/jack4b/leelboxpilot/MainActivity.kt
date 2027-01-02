package io.github.jack4b.leelboxpilot

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import io.github.jack4b.leelboxpilot.data.AppSettings
import io.github.jack4b.leelboxpilot.data.ThemeMode
import io.github.jack4b.leelboxpilot.design.KanapilotTheme
import io.github.jack4b.leelboxpilot.design.PilotAccent
import io.github.jack4b.leelboxpilot.design.PilotTheme
import io.github.jack4b.leelboxpilot.system.Incoming
import io.github.jack4b.leelboxpilot.ui.LocalGraph
import io.github.jack4b.leelboxpilot.ui.PilotUi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val incoming = Channel<Incoming>(Channel.BUFFERED)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        window.isNavigationBarContrastEnforced = false
        if (savedInstanceState == null) receive(intent)
        lifecycleScope.launch {
            // Przy każdym powrocie do aplikacji połączenie ma być gotowe, zanim użytkownik po nie sięgnie.
            repeatOnLifecycle(Lifecycle.State.STARTED) { graph.autoConnect() }
        }
        setContent { PilotRoot(graph) { PilotUi(incoming.receiveAsFlow()) } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        receive(intent)
    }

    private fun receive(intent: Intent) {
        lifecycleScope.launch {
            Incoming.parse(intent, graph.files)?.let { incoming.send(it) }
        }
    }
}

/** Motyw i zależności wspólne dla głównego okna i małego pilota. */
@Composable
fun PilotRoot(graph: AppGraph, content: @Composable () -> Unit) {
    val settings by graph.appSettings.collectAsStateWithLifecycle()
    val current = settings ?: AppSettings()
    val theme = when (current.theme) {
        ThemeMode.SYSTEM -> PilotTheme.SYSTEM
        ThemeMode.LIGHT -> PilotTheme.LIGHT
        ThemeMode.DARK -> PilotTheme.DARK
        ThemeMode.AMOLED -> PilotTheme.AMOLED
    }
    CompositionLocalProvider(LocalGraph provides graph) {
        KanapilotTheme(theme, current.dynamicColor, current.haptics, PilotAccent.entries.first { it.name == current.accent.name }, content)
    }
}
