package mx.xpulse.rutas

import android.app.job.JobParameters
import android.app.job.JobService
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.FutureTask

/** Executes only the persisted local revision belonging to the current signed-in user. */
class RouteSyncJobService : JobService() {
    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "xpulse-route-sync").apply { isDaemon = true }
    }
    private val runs = mutableMapOf<Int, JobRun>()

    private data class ScheduleKey(val jobId: Int, val owner: String, val scheduleToken: String)
    private data class JobRun(
        val owner: String,
        val params: JobParameters,
        val scheduleToken: String,
        val token: String = UUID.randomUUID().toString(),
        var task: FutureTask<Unit>? = null,
    )

    override fun onStartJob(params: JobParameters): Boolean {
        val owner = params.extras.getString(OWNER_KEY) ?: return false
        if (owner != SupabaseAccount.currentUserId(this)) return false
        val scheduleToken = params.extras.getString(RouteSyncScheduler.SCHEDULE_TOKEN_KEY)
            ?: "legacy-${params.jobId}-$owner"
        val key = ScheduleKey(params.jobId, owner, scheduleToken)
        val run = JobRun(owner, params, scheduleToken)
        synchronized(this) {
            if (runs.containsKey(params.jobId)) return false
            synchronized(stopDecisions) { stopDecisions.remove(key) }
            runs[params.jobId] = run
        }
        RouteSyncScheduler.jobQueued(owner, params.jobId, run.token)
        if (synchronized(this) { runs[params.jobId]?.token != run.token }) {
            RouteSyncScheduler.jobStopped(this, owner, params.jobId, run.token) { false }
            return false
        }

        val library = runCatching { RouteLibrary(this, owner) }.getOrElse {
            removeRun(run)
            RouteSyncScheduler.jobStopped(this, owner, params.jobId, run.token) { false }
            return false
        }
        val task = FutureTask {
            val revisionRead = runCatching { library.pendingSyncRevision() }
            if (revisionRead.isFailure) {
                val retry = RouteSyncScheduler.jobStopped(this, owner, params.jobId, run.token) { false }
                if (removeRun(run)) jobFinished(params, retry)
                return@FutureTask Unit
            }
            val revision = revisionRead.getOrNull() ?: 0L
            if (!RouteSyncScheduler.jobStarted(this, owner, params.jobId, run.token, revision)) {
                removeRun(run)
                return@FutureTask Unit
            }
            val result = params.network?.let { network ->
                runCatching { SupabaseAccount(this).sync(library, pendingOnly = true, network = network) }
            } ?: Result.failure(RetryableAccountSyncFailure("JobScheduler no proporcionó la red validada."))
            RouteSyncScheduler.jobCompleted(this, owner, params.jobId, run.token,
                hasPendingRevision = { library.pendingSyncRevision() != null },
                failure = result.exceptionOrNull()) { retry ->
                rememberStopDecision(key, retry)
                if (removeRun(run)) jobFinished(params, retry)
            }
            Unit
        }
        val started = synchronized(this) {
            if (runs[params.jobId]?.token != run.token) false else {
                run.task = task
                executor.execute(task)
                true
            }
        }
        if (!started) {
            RouteSyncScheduler.jobStopped(this, owner, params.jobId, run.token) {
                runCatching { library.pendingSyncRevision() != null }.getOrDefault(false)
            }
            return false
        }
        return true
    }

    private fun removeRun(run: JobRun): Boolean = synchronized(this) {
        if (runs[run.params.jobId]?.token != run.token) false else {
            runs.remove(run.params.jobId)
            true
        }
    }

    override fun onStopJob(params: JobParameters): Boolean {
        val owner = params.extras.getString(OWNER_KEY) ?: return false
        val scheduleToken = params.extras.getString(RouteSyncScheduler.SCHEDULE_TOKEN_KEY)
            ?: "legacy-${params.jobId}-$owner"
        val key = ScheduleKey(params.jobId, owner, scheduleToken)
        val run = synchronized(this) {
            runs[params.jobId]?.takeIf { it.owner == owner && it.scheduleToken == scheduleToken }
        } ?: return synchronized(stopDecisions) { stopDecisions[key] ?: false }
        // Claim retry ownership before removing the run. A completion decision is retained
        // because JobService.jobFinished posts to the framework and onStopJob can arrive first.
        val stoppedRetry = RouteSyncScheduler.jobStopped(this, owner, params.jobId, run.token) {
            runCatching { RouteLibrary(this, owner).pendingSyncRevision() != null }.getOrDefault(false)
        }
        val retry = effectiveStopRetry(stoppedRetry, synchronized(stopDecisions) { stopDecisions[key] })
        rememberStopDecision(key, retry)
        synchronized(this) {
            if (runs[params.jobId]?.token == run.token) runs.remove(params.jobId)
        }
        run.task?.cancel(true)
        return retry
    }

    private fun rememberStopDecision(key: ScheduleKey, retry: Boolean) = synchronized(stopDecisions) {
        stopDecisions[key] = retry
        while (stopDecisions.size > 64) stopDecisions.remove(stopDecisions.keys.first())
    }

    override fun onDestroy() {
        synchronized(this) {
            runs.values.forEach { it.task?.cancel(true) }
            runs.clear()
        }
        executor.shutdownNow()
        super.onDestroy()
    }

    companion object {
        private const val OWNER_KEY = "route_sync_owner"
        private val stopDecisions = LinkedHashMap<ScheduleKey, Boolean>()
    }
}

internal fun effectiveStopRetry(stoppedRetry: Boolean, completionRetry: Boolean?): Boolean =
    stoppedRetry || completionRetry == true

internal fun shouldRetryRouteSync(owner: String, currentOwner: String?, hasPendingRevision: Boolean, failure: Throwable?): Boolean =
    owner == currentOwner && hasPendingRevision && (failure == null ||
        failure is RetryableAccountSyncFailure || failure is InterruptedException)
