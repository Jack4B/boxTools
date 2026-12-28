package io.github.jack4b.leelboxpilot

import android.app.Application
import io.github.jack4b.leelboxpilot.data.LinkState
import io.github.jack4b.leelboxpilot.system.LinkService
import io.github.jack4b.leelboxpilot.system.updateWidgets
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

open class PilotApp : Application() {
    /** Testy podstawiają bazę w pamięci i zwykły szyfr zamiast Keystore. */
    open val graph: AppGraph by lazy { AppGraph(this) }

    override fun onCreate() {
        super.onCreate()
        start()
    }

    protected open fun start() {
        graph.files.cleanCache()
        graph.scope.launch {
            combine(graph.link.state, graph.settings.settings.map { it.keepInBackground }) { state, keep -> keep && state is LinkState.Connected }
                .distinctUntilChanged().collect { if (it) LinkService.start(this@PilotApp) }
        }
        graph.scope.launch {
            graph.link.state.map { it is LinkState.Connected }.distinctUntilChanged().collect { updateWidgets(this@PilotApp) }
        }
    }
}
