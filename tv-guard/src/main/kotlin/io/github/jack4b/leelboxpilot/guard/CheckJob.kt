package io.github.jack4b.leelboxpilot.guard

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Sprawdzenie po starcie TV i potem co kwadrans, bez stale działającej usługi. */
class CheckJob : JobService() {
    private val running = mutableMapOf<Int, Job>()

    override fun onStartJob(params: JobParameters): Boolean {
        running[params.jobId] = CoroutineScope(Dispatchers.Default).launch {
            val atBoot = params.jobId == NOW
            var result = Guard.check(this@CheckJob, force = atBoot, ask = false)
            // Zaraz po starcie systemu adbd może jeszcze nie przyjmować połączeń.
            repeat(if (atBoot) 10 else 0) {
                if (result == Guard.Result.NO_ADB) {
                    delay(15_000)
                    result = Guard.check(this@CheckJob, force = true, ask = false)
                }
            }
            if (result == Guard.Result.IDLE) getSystemService(JobScheduler::class.java).cancelAll()
            jobFinished(params, false)
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        running.remove(params.jobId)?.cancel()
        return false
    }

    companion object {
        private const val PERIODIC = 1
        private const val NOW = 2

        fun schedule(context: Context, now: Boolean) {
            val scheduler = context.getSystemService(JobScheduler::class.java)
            val job = ComponentName(context, CheckJob::class.java)
            if (scheduler.getPendingJob(PERIODIC) == null) scheduler.schedule(JobInfo.Builder(PERIODIC, job).setPeriodic(15 * 60_000L).setPersisted(true).build())
            if (now) scheduler.schedule(JobInfo.Builder(NOW, job).setOverrideDeadline(0).build())
        }
    }
}

class Boot : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED || intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) CheckJob.schedule(context, now = true)
    }
}
