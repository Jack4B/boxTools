package io.github.jack4b.leelboxpilot.system

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import androidx.core.app.NotificationCompat
import androidx.core.content.IntentCompat
import io.github.jack4b.leelboxpilot.R
import io.github.jack4b.leelboxpilot.UpdateState
import io.github.jack4b.leelboxpilot.graph

/** Wynik instalacji aktualizacji. Po sukcesie Android zamyka aplikację, więc trafiają tu pytania o zgodę i błędy. */
class UpdateReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val graph = context.graph
        val version = (graph.updates.state.value as? UpdateState.Installing)?.version.orEmpty()
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_SUCCESS -> graph.updates.state.value = UpdateState.Current
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirm = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java) ?: return
                confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                graph.updates.state.value = UpdateState.NeedsConsent(version)
                if (graph.isVisible) context.startActivity(confirm) else notify(context, confirm, version)
            }
            else -> graph.updates.state.value = UpdateState.Failed(intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: context.getString(R.string.update_failed))
        }
    }

    private fun notify(context: Context, confirm: Intent, version: String) {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, context.getString(R.string.updates), NotificationManager.IMPORTANCE_DEFAULT))
        val open = PendingIntent.getActivity(context, 3, confirm, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        manager.notify(
            ID,
            NotificationCompat.Builder(context, CHANNEL).setSmallIcon(R.drawable.ic_tile).setContentTitle(context.getString(R.string.update_ready, version))
                .setContentText(context.getString(R.string.update_ready_text)).setContentIntent(open).setAutoCancel(true).build(),
        )
    }

    private companion object {
        const val CHANNEL = "updates"
        const val ID = 2
    }
}
