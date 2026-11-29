package mx.xpulse.rutas

import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.content.ComponentName
import android.content.Context

internal object BetaUpdateScheduler {
    private const val CHECK_JOB_ID = 41_081
    private const val PERIODIC_JOB_ID = 41_082
    private const val DAY_MS = 24L * 60 * 60 * 1_000
    private const val PERIODIC_FLEX_MS = 6L * 60 * 60 * 1_000
    private const val RETRY_BACKOFF_MS = 30L * 60 * 1_000

    fun scheduleIfNeeded(context: Context) {
        val scheduler = context.getSystemService(JobScheduler::class.java) ?: return
        val service = ComponentName(context, BetaUpdateJobService::class.java)

        if (scheduler.getPendingJob(CHECK_JOB_ID) == null) {
            val check = JobInfo.Builder(CHECK_JOB_ID, service)
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setPersisted(true)
                .setBackoffCriteria(RETRY_BACKOFF_MS, JobInfo.BACKOFF_POLICY_EXPONENTIAL)
                .setOverrideDeadline(60L * 60 * 1_000)
                .build()
            scheduler.schedule(check)
        }

        if (scheduler.getPendingJob(PERIODIC_JOB_ID) == null) {
            val periodic = JobInfo.Builder(PERIODIC_JOB_ID, service)
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setPersisted(true)
                .setPeriodic(DAY_MS, PERIODIC_FLEX_MS)
                .build()
            scheduler.schedule(periodic)
        }
    }
}
