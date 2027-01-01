package com.gsynk.app.core

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context

/**
 * Фоновая живая лента GSYNK.
 *
 * JobScheduler перезапускается после перезагрузки и не держит службу в фоне.
 * Сеть нужна только во время короткого обновления; кэш остаётся на телефоне.
 */
class PulseJobService : JobService() {

    override fun onStartJob(params: JobParameters?): Boolean {
        val thread = Thread {
            val ok = runCatching { PulseJobs.runRefresh(this) }.getOrDefault(false)
            jobFinished(params, !ok)
        }
        thread.name = "gsynk-pulse-job"
        thread.start()
        return true
    }

    override fun onStopJob(params: JobParameters?): Boolean = true
}

/** Планирование и одна итерация обновления живой ленты. */
object PulseJobs {

    const val JOB_ID = 4211
    const val INTERVAL_MS: Long = 30L * 60L * 1000L

    fun schedule(context: Context) {
        runCatching {
            val scheduler = context.getSystemService(Context.JOB_SCHEDULER_SERVICE) as? JobScheduler
                ?: return
            val component = ComponentName(context, PulseJobService::class.java)
            val info = JobInfo.Builder(JOB_ID, component)
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setPersisted(true)
                .setPeriodic(INTERVAL_MS)
                .build()
            scheduler.schedule(info)
        }
    }

    fun cancel(context: Context) {
        runCatching {
            val scheduler = context.getSystemService(Context.JOB_SCHEDULER_SERVICE) as? JobScheduler
                ?: return
            scheduler.cancel(JOB_ID)
        }
    }

    /** Возвращаем true даже при пустой ленте: periodic-задача не должна спамить повторами. */
    fun runRefresh(context: Context): Boolean {
        val result = PulseEngine.refresh(context, notify = true)
        AppLog.event("Pulse", "лента обновлена: материалов ${result.items.size}")
        return true
    }

    /** При запуске приложения подхватываем свежую ленту, если прошло много времени. */
    fun refreshIfStale(context: Context) {
        PulseEngine.refreshAsync(context, notify = true)
    }
}
