package mx.xpulse.rutas

import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.content.ComponentName
import android.content.Context
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.PersistableBundle

/** Persisted, owner-scoped upload request; Android releases it only on validated Internet. */
internal object RouteSyncScheduler {
    const val JOB_ID = 0x5850
    const val FOLLOWUP_JOB_ID = 0x5851
    private const val OWNER_KEY = "route_sync_owner"
    private const val ARM_KEY = "route_sync_arm"
    private const val OVERFLOW_KEY = "route_sync_overflow"
    private const val REVISION_KEY = "route_sync_revision"
    const val SCHEDULE_TOKEN_KEY = "route_sync_schedule_token"
    private const val ARM_JOB_ID_START = 0x59000000
    private const val ARM_JOB_ID_MASK = 0x00FFFFFF
    private val jobIds = listOf(JOB_ID, FOLLOWUP_JOB_ID)
    private val armIdLock = Any()
    private val nextArmId = java.util.concurrent.atomic.AtomicInteger(
        ARM_JOB_ID_START + (System.currentTimeMillis().toInt() and ARM_JOB_ID_MASK))
    // Never reuse a dynamic id in this process, including after finish is posted but not acknowledged.
    private val allocatedDynamicIds = java.util.concurrent.ConcurrentHashMap.newKeySet<Int>()
    private val lock = Any()
    private val activeJobs = mutableMapOf<Int, String>()
    private val activeRevisions = mutableMapOf<Int, Long>()
    private val activeTokens = mutableMapOf<Int, String>()
    private val queuedJobs = mutableMapOf<Int, String>()
    private val queuedTokens = mutableMapOf<Int, String>()
    private val finishingJobs = mutableMapOf<Int, String>()
    private val retryingJobs = mutableMapOf<Int, String>()

    /** Persist a unique recovery trigger before the owner AtomicFile commits its dirty revision. */
    internal fun armBeforeCommit(context: Context, owner: String, revision: Long): Boolean {
        if (revision <= 0L || owner != SupabaseAccount.currentUserId(context)) return false
        return scheduleRecoveryArm(context, owner, revision)
    }

    internal fun disarmThrough(context: Context, owner: String, revision: Long) {
        runCatching {
            synchronized(lock) {
                val scheduler = context.getSystemService(JobScheduler::class.java)
                scheduler.allPendingJobs.filter { job ->
                    isRecoveryArm(job) && ownerFrom(job) == owner && job.extras.getLong(REVISION_KEY) <= revision &&
                        activeJobs[job.id] != owner && queuedJobs[job.id] != owner && finishingJobs[job.id] != owner
                }.forEach { scheduler.cancel(it.id) }
            }
        }
    }

    private fun scheduleRecoveryArm(context: Context, owner: String, revision: Long): Boolean =
        scheduleUniqueJob(context, owner, revision, arm = true, overflow = false)

    private fun scheduleUniqueJob(context: Context, owner: String, revision: Long, arm: Boolean, overflow: Boolean): Boolean {
        val scheduler = context.getSystemService(JobScheduler::class.java)
        return synchronized(armIdLock) {
            val occupied = scheduler.allPendingJobs.mapTo(mutableSetOf()) { it.id }
            occupied += allocatedDynamicIds
            var candidate: Int
            do {
                candidate = ARM_JOB_ID_START + (nextArmId.getAndIncrement() and ARM_JOB_ID_MASK)
            } while (candidate in occupied || candidate == JOB_ID || candidate == FOLLOWUP_JOB_ID)
            allocatedDynamicIds.add(candidate)
            scheduleJob(context, candidate, owner, arm, overflow, revision)
        }
    }

    private fun scheduleJob(context: Context, jobId: Int, owner: String, arm: Boolean, revision: Long): Boolean =
        scheduleJob(context, jobId, owner, arm, false, revision)

    private fun scheduleJob(context: Context, jobId: Int, owner: String, arm: Boolean, overflow: Boolean, revision: Long): Boolean {
        val request = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .addCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
            .build()
        val extras = PersistableBundle().apply {
            putString(OWNER_KEY, owner)
            putBoolean(ARM_KEY, arm)
            putBoolean(OVERFLOW_KEY, overflow)
            putLong(REVISION_KEY, revision)
            putString(SCHEDULE_TOKEN_KEY, java.util.UUID.randomUUID().toString())
        }
        val job = JobInfo.Builder(jobId, ComponentName(context, RouteSyncJobService::class.java))
            .setRequiredNetwork(request)
            .setPersisted(true)
            .setBackoffCriteria(30_000L, JobInfo.BACKOFF_POLICY_EXPONENTIAL)
            .setExtras(extras)
            .build()
        return runCatching {
            context.getSystemService(JobScheduler::class.java).schedule(job) == JobScheduler.RESULT_SUCCESS
        }.getOrDefault(false)
    }

    internal fun isRecoveryArm(job: JobInfo): Boolean = job.extras.getBoolean(ARM_KEY, false)
    internal fun isOverflowJob(job: JobInfo): Boolean = job.extras.getBoolean(OVERFLOW_KEY, false)

    fun enqueue(context: Context, owner: String, revision: Long): Boolean {
        if (revision <= 0L) return false
        return runCatching {
        var accepted = false
        val currentOwner = SupabaseAccount.withCurrentOwner(context, owner) {
            synchronized(lock) {
                val scheduler = context.getSystemService(JobScheduler::class.java)
                val pendingById = jobIds.associateWith { scheduler.getPendingJob(it) }
                jobIds.forEach { id ->
                    if (pendingById[id] == null && activeJobs[id] == null && queuedJobs[id] == null) {
                        finishingJobs.remove(id)
                        retryingJobs.remove(id)
                    }
                }
                val queuedSameOwner = queuedJobs.values.any { it == owner }
                val activeEntry = activeJobs.entries.firstOrNull { it.value == owner }
                val alreadyCovered = activeEntry != null && revision <= (activeRevisions[activeEntry.key] ?: 0L)
                val pendingSameOwner = scheduler.allPendingJobs.any { job ->
                    val id = job.id
                    ownerFrom(job) == owner && !isRecoveryArm(job) &&
                        activeJobs[id] != owner && queuedJobs[id] != owner &&
                        (finishingJobs[id] != owner || retryingJobs[id] == owner)
                }
                if (queuedSameOwner || alreadyCovered || pendingSameOwner) {
                    accepted = true
                } else {
                    val freeId = jobIds.firstOrNull { id -> pendingById[id] == null &&
                        activeJobs[id] == null && queuedJobs[id] == null && finishingJobs[id] == null }
                    accepted = if (freeId != null) scheduleJob(context, freeId, owner, arm = false, revision = revision)
                    else scheduleUniqueJob(context, owner, revision, arm = false, overflow = true)
                }
            }
        }
        if (currentOwner && accepted) disarmThrough(context, owner, revision)
        currentOwner && accepted
        }.getOrDefault(false)
    }

    internal fun jobQueued(owner: String, jobId: Int, runToken: String) = synchronized(lock) {
        queuedJobs[jobId] = owner
        queuedTokens[jobId] = runToken
        if (finishingJobs[jobId] == owner) {
            finishingJobs.remove(jobId)
            retryingJobs.remove(jobId)
        }
    }

    internal fun jobStarted(context: Context, owner: String, jobId: Int, runToken: String, revision: Long): Boolean = synchronized(lock) {
        if (queuedTokens[jobId] != runToken) return@synchronized false
        // Preserve finishing IDs that Android has retried/queued; only clean up completed
        // non-retry registrations, and tolerate a framework-side removal racing this callback.
        val staleIds = finishingJobs.filter { (id, finishedOwner) ->
            finishedOwner == owner && id != jobId && retryingJobs[id] != owner &&
                queuedJobs[id] != owner && activeJobs[id] != owner
        }.keys
        staleIds.forEach { id ->
            runCatching { context.getSystemService(JobScheduler::class.java).cancel(id) }
            finishingJobs.remove(id)
            retryingJobs.remove(id)
        }
        finishingJobs.remove(jobId)
        retryingJobs.remove(jobId)
        queuedJobs.remove(jobId)
        queuedTokens.remove(jobId)
        activeJobs[jobId] = owner
        activeRevisions[jobId] = revision
        activeTokens[jobId] = runToken
        true
    }

    internal fun jobCompleted(
        context: Context, owner: String, jobId: Int, runToken: String,
        hasPendingRevision: () -> Boolean, failure: Throwable?, finish: (Boolean) -> Unit,
    ) = synchronized(lock) {
        if (activeTokens[jobId] != runToken) return@synchronized
        val pending = runCatching(hasPendingRevision).getOrDefault(false)
        val retry = shouldRetryRouteSync(owner, SupabaseAccount.currentUserId(context), pending, failure)
        if (activeJobs[jobId] == owner) {
            activeJobs.remove(jobId)
            activeRevisions.remove(jobId)
            activeTokens.remove(jobId)
        }
        finishingJobs[jobId] = owner
        if (retry) retryingJobs[jobId] = owner else retryingJobs.remove(jobId)
        finish(retry)
    }

    internal fun jobStopped(
        context: Context, owner: String, jobId: Int, runToken: String, hasPendingRevision: () -> Boolean,
    ): Boolean = synchronized(lock) {
        if (activeTokens[jobId] != runToken && queuedTokens[jobId] != runToken) return@synchronized false
        val retry = owner == SupabaseAccount.currentUserId(context) && runCatching(hasPendingRevision).getOrDefault(false)
        if (activeTokens[jobId] == runToken) {
            activeJobs.remove(jobId)
            activeRevisions.remove(jobId)
            activeTokens.remove(jobId)
        }
        if (queuedTokens[jobId] == runToken) {
            queuedJobs.remove(jobId)
            queuedTokens.remove(jobId)
        }
        finishingJobs[jobId] = owner
        if (retry) retryingJobs[jobId] = owner else retryingJobs.remove(jobId)
        retry
    }

    fun cancel(context: Context) = synchronized(lock) {
        val scheduler = context.getSystemService(JobScheduler::class.java)
        jobIds.forEach(scheduler::cancel)
        scheduler.allPendingJobs.filter { isRecoveryArm(it) || isOverflowJob(it) }.forEach { scheduler.cancel(it.id) }
        activeJobs.clear()
        activeRevisions.clear()
        activeTokens.clear()
        queuedJobs.clear()
        queuedTokens.clear()
        finishingJobs.clear()
        retryingJobs.clear()
    }

    private fun isDynamicJobId(jobId: Int): Boolean =
        jobId in ARM_JOB_ID_START..(ARM_JOB_ID_START + ARM_JOB_ID_MASK)

    internal fun ownerFrom(job: JobInfo?): String? = job?.extras?.getString(OWNER_KEY)
}
