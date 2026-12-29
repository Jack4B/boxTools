package io.github.jack4b.leelboxpilot.guard

import android.app.Activity
import android.os.Bundle
import android.widget.Button
import android.widget.TextView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/** Jedyny ekran: stan strażnika i ponowna próba. */
class Main : Activity() {
    // Bez Dispatchers.Main: wymagałby osobnej biblioteki, a do pokazania wyniku wystarczy runOnUiThread.
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var check: Job? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.main)
        findViewById<Button>(R.id.again).setOnClickListener { run() }
        findViewById<Button>(R.id.close).apply { setOnClickListener { finish() }; requestFocus() }
        run()
    }

    private fun run() {
        if (check?.isActive == true) return
        val status = findViewById<TextView>(R.id.status)
        status.setText(R.string.checking)
        check = scope.launch {
            val result = Guard.check(this@Main, force = true, ask = true)
            if (result != Guard.Result.IDLE) CheckJob.schedule(this@Main, now = false)
            val text = when (result) {
                Guard.Result.OK -> R.string.ok
                Guard.Result.IDLE -> R.string.idle
                Guard.Result.NO_ADB -> R.string.no_adb
                Guard.Result.NOT_ALLOWED -> R.string.not_allowed
                Guard.Result.NOT_REMEMBERED -> R.string.not_remembered
                Guard.Result.FAILED -> R.string.failed
            }
            runOnUiThread { status.setText(text) }
        }
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}
