package io.github.jack4b.leelboxpilot

import android.app.Activity
import android.app.Application
import android.os.Bundle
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
        registerActivityLifecycleCallbacks(Visibility())
        start()
    }

    /** Liczy widoczne ekrany. */
    private inner class Visibility : ActivityLifecycleCallbacks {
        private var started = 0
        override fun onActivityStarted(activity: Activity) { started++; graph.visible.value = true }
        override fun onActivityStopped(activity: Activity) { started--; graph.visible.value = started > 0 }
        override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
        override fun onActivityResumed(activity: Activity) = Unit
        override fun onActivityPaused(activity: Activity) = Unit
        override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
        override fun onActivityDestroyed(activity: Activity) = Unit
    }

    protected open fun start() {
        graph.scope.launch { graph.settings.settings.map { it.updates }.distinctUntilChanged().collect { Updates.schedule(this@PilotApp, it) } }
        graph.files.cleanCache()
        graph.scope.launch {
            combine(
                graph.remote,
                graph.settings.settings.map { it.keepInBackground },
                graph.mediaCast.state.map { it.isActive },
            ) { remote, keep, casting -> (keep && remote != null) || casting }
                .distinctUntilChanged().collect { if (it) LinkService.start(this@PilotApp) }
        }
        graph.scope.launch {
            graph.remote.map { it != null }.distinctUntilChanged().collect { updateWidgets(this@PilotApp) }
        }
    }
}
