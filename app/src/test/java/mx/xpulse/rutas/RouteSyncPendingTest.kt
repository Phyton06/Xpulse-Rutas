package mx.xpulse.rutas

import android.app.job.JobScheduler
import android.content.Context
import android.content.ContextWrapper
import mx.xpulse.rutas.navigation.LegStep
import mx.xpulse.rutas.navigation.Point
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35])
class RouteSyncPendingTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private fun route(id: String, title: String) = SavedRoute(id, title, listOf(
        LegStep(listOf(Point(20.0,-105.0), Point(20.1,-105.1)), 300.0, null, "Camino")))

    @Test fun localPlanChangesPersistPerOwnerAndOnlyExactLatestRevisionCanBeAcknowledged() {
        val alice = RouteLibrary(app, "sync-alice")
        assertNull(alice.pendingSyncRevision())
        alice.save(route("plan", "Primer destino"))
        val first = requireNotNull(alice.pendingSyncRevision())
        assertTrue(first > 0)
        val syncPayload = alice.snapshot()
        assertFalse(syncPayload.has("_localSyncRevision"))
        assertFalse(syncPayload.has("_acknowledgedSyncRevision"))
        assertEquals(first, RouteLibrary(app, "sync-alice").pendingSyncRevision())
        assertNull(RouteLibrary(app, "sync-bob").pendingSyncRevision())

        alice.save(route("plan", "Destino actualizado"))
        val latest = requireNotNull(alice.pendingSyncRevision())
        assertTrue(latest > first)
        assertFalse("old upload must not clear a newer local plan", alice.acknowledgeSync(first))
        assertEquals(latest, alice.pendingSyncRevision())
        assertTrue(alice.acknowledgeSync(latest))
        assertNull(alice.pendingSyncRevision())
    }

    @Test fun remoteMergeDoesNotManufacturePendingLocalChanges() {
        val source = RouteLibrary(app, "sync-source")
        source.save(route("remote-plan", "Ruta remota"))
        val destination = RouteLibrary(app, "sync-destination")
        destination.mergeSnapshot(source.snapshot())
        assertEquals("remote merge itself is not a local unsynced edit", null, destination.pendingSyncRevision())
        assertEquals("Ruta remota", destination.route("remote-plan")!!.title)
        assertEquals("reopening a downloaded library must not manufacture local dirtiness", null,
            RouteLibrary(app, "sync-destination").pendingSyncRevision())
    }

    @Test fun localPendingMutationQueuesOnePersistedValidatedNetworkJobForOnlyTheCurrentOwner() {
        val scheduler = app.getSystemService(JobScheduler::class.java)
        RouteSyncScheduler.cancel(app)
        app.getSharedPreferences(SupabaseAccount.PREFS, Context.MODE_PRIVATE).edit()
            .putString("user_id", "sync-owner").commit()
        val library = RouteLibrary(app, "sync-owner")
        library.save(route("pending", "Destino"))
        val job = scheduler.allPendingJobs.single { it.id == RouteSyncScheduler.JOB_ID }
        assertFalse("successful primary scheduling retires the pre-commit arm",
            scheduler.allPendingJobs.any(RouteSyncScheduler::isRecoveryArm))
        assertTrue(job.isPersisted)
        assertEquals("sync-owner", RouteSyncScheduler.ownerFrom(job))
        val network = requireNotNull(job.requiredNetwork)
        assertTrue(network.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET))
        assertTrue(network.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED))
        assertFalse(library.pendingSyncRevision()?.let { RouteSyncScheduler.enqueue(app, "different-owner", it) } ?: true)
        val original = scheduler.getPendingJob(RouteSyncScheduler.JOB_ID)
        val firstRevision = requireNotNull(library.pendingSyncRevision())
        RouteSyncScheduler.jobQueued("sync-owner", RouteSyncScheduler.JOB_ID, "run-one")
        assertTrue(RouteSyncScheduler.jobStarted(app, "sync-owner", RouteSyncScheduler.JOB_ID, "run-one", firstRevision))
        assertTrue(RouteSyncScheduler.enqueue(app, "sync-owner", firstRevision))
        assertNull(scheduler.getPendingJob(RouteSyncScheduler.FOLLOWUP_JOB_ID))
        library.save(route("pending-again", "Otro destino"))
        val followup = scheduler.getPendingJob(RouteSyncScheduler.FOLLOWUP_JOB_ID)
        library.save(route("pending-third", "Un destino más"))
        RouteSyncScheduler.jobStopped(app, "sync-owner", RouteSyncScheduler.JOB_ID, "run-one") { false }
        assertEquals(original, scheduler.getPendingJob(RouteSyncScheduler.JOB_ID))
        assertEquals(followup, scheduler.getPendingJob(RouteSyncScheduler.FOLLOWUP_JOB_ID))
        assertEquals("sync-owner", RouteSyncScheduler.ownerFrom(scheduler.getPendingJob(RouteSyncScheduler.FOLLOWUP_JOB_ID)))
        assertEquals(1, scheduler.allPendingJobs.count { it.id == RouteSyncScheduler.JOB_ID })
        assertEquals(1, scheduler.allPendingJobs.count { it.id == RouteSyncScheduler.FOLLOWUP_JOB_ID })
        RouteSyncScheduler.cancel(app)
    }

    @Test fun persistedRecoveryArmIsScheduledBeforeAtomicRouteCommit() {
        RouteSyncScheduler.cancel(app)
        val owner = "precommit-${UUID.randomUUID()}"
        app.getSharedPreferences(SupabaseAccount.PREFS, Context.MODE_PRIVATE).edit().putString("user_id", owner).commit()
        val blocker = File(app.cacheDir, "not-a-directory-${UUID.randomUUID()}").apply { writeText("block") }
        val isolated = object : ContextWrapper(app) { override fun getFilesDir(): File = blocker }

        assertTrue("the route write should fail against a regular file", runCatching {
            RouteLibrary(isolated, owner).save(route("cannot-commit", "No se guarda"))
        }.isFailure)
        val arm = requireNotNull(app.getSystemService(JobScheduler::class.java).allPendingJobs
            .singleOrNull { RouteSyncScheduler.isRecoveryArm(it) && RouteSyncScheduler.ownerFrom(it) == owner })
        assertEquals(owner, RouteSyncScheduler.ownerFrom(arm))
        assertEquals(1L, arm.extras.getLong("route_sync_revision"))
        assertTrue(arm.isPersisted)
        RouteSyncScheduler.cancel(app)
    }

    @Test fun staleAcknowledgmentCannotCancelNewRevisionRecoveryArm() {
        RouteSyncScheduler.cancel(app)
        val owner = "arm-retirement-${UUID.randomUUID()}"
        app.getSharedPreferences(SupabaseAccount.PREFS, Context.MODE_PRIVATE).edit().putString("user_id", owner).commit()
        val scheduler = app.getSystemService(JobScheduler::class.java)
        try {
            assertTrue(RouteSyncScheduler.armBeforeCommit(app, owner, 2L))
            RouteSyncScheduler.disarmThrough(app, owner, 1L)
            assertTrue("older acknowledgment must not retire a future revision's reservation",
                scheduler.allPendingJobs.any {
                    RouteSyncScheduler.isRecoveryArm(it) && RouteSyncScheduler.ownerFrom(it) == owner &&
                        it.extras.getLong("route_sync_revision") == 2L
                })
        } finally {
            RouteSyncScheduler.cancel(app)
        }
    }

    @Test fun preFeatureLocalLibraryIsQueuedOnceButRemoteOnlyLibraryRemainsCleanAfterReopen() {
        val owner = "legacy-local-${java.util.UUID.randomUUID()}"
        val source = RouteLibrary(app, "legacy-fixture-source")
        source.save(route("old-plan", "Ruta existente"))
        app.getFileStreamPath("route-library-$owner.json").writeText(source.snapshot().toString())
        app.getSharedPreferences(SupabaseAccount.PREFS, Context.MODE_PRIVATE).edit().putString("user_id", owner).commit()
        val legacy = RouteLibrary(app, owner)
        val revision = requireNotNull(legacy.pendingSyncRevision())
        assertEquals("Ruta existente", legacy.route("old-plan")!!.title)
        assertTrue(legacy.acknowledgeSync(revision))
        assertNull(RouteLibrary(app, owner).pendingSyncRevision())

        val remoteSource = RouteLibrary(app, "remote-seed")
        remoteSource.save(route("downloaded", "Plan remoto"))
        val remoteOwner = "remote-only-${java.util.UUID.randomUUID()}"
        app.getSharedPreferences(SupabaseAccount.PREFS, Context.MODE_PRIVATE).edit().putString("user_id", remoteOwner).commit()
        val remote = RouteLibrary(app, remoteOwner)
        remote.mergeSnapshot(remoteSource.snapshot())
        assertNull(RouteLibrary(app, remoteOwner).pendingSyncRevision())
    }

    @Test fun unlockRequeuesDirtyOwnerWhenNoPlatformJobSurvived() {
        val owner = "unlock-recovery-${java.util.UUID.randomUUID()}"
        app.getSharedPreferences(SupabaseAccount.PREFS, Context.MODE_PRIVATE).edit().putString("user_id", owner).commit()
        val scheduler = app.getSystemService(JobScheduler::class.java)
        RouteSyncScheduler.cancel(app)
        val library = RouteLibrary(app, owner)
        library.save(route("offline-plan", "Ruta sin conexión"))
        scheduler.cancel(RouteSyncScheduler.JOB_ID)
        assertNotNull(library.pendingSyncRevision())

        DashboardBootReceiver().onReceive(app,
            android.content.Intent(android.content.Intent.ACTION_USER_UNLOCKED))

        val job = scheduler.allPendingJobs.single { it.id == RouteSyncScheduler.JOB_ID }
        assertEquals(owner, RouteSyncScheduler.ownerFrom(job))
        assertTrue(job.isPersisted)
    }

    @Test fun editAfterJobFinishedQueuesFollowupInsteadOfCoalescingFinishingPlatformJob() {
        val owner = "finishing-${java.util.UUID.randomUUID()}"
        val scheduler = app.getSystemService(JobScheduler::class.java)
        RouteSyncScheduler.cancel(app)
        app.getSharedPreferences(SupabaseAccount.PREFS, Context.MODE_PRIVATE).edit().putString("user_id", owner).commit()
        val library = RouteLibrary(app, owner)
        library.save(route("first", "Primer destino"))
        val finishing = requireNotNull(scheduler.getPendingJob(RouteSyncScheduler.JOB_ID))
        val firstRevision = requireNotNull(library.pendingSyncRevision())
        RouteSyncScheduler.jobQueued(owner, RouteSyncScheduler.JOB_ID, "primary-run")
        assertTrue(RouteSyncScheduler.jobStarted(app, owner, RouteSyncScheduler.JOB_ID, "primary-run", firstRevision))
        assertTrue(library.acknowledgeSync(firstRevision))

        var retry: Boolean? = null
        RouteSyncScheduler.jobCompleted(app, owner, RouteSyncScheduler.JOB_ID, "primary-run",
            { library.pendingSyncRevision() != null }, null) { retry = it }
        assertFalse(requireNotNull(retry))

        library.save(route("second", "Segundo destino"))
        assertEquals(finishing, scheduler.getPendingJob(RouteSyncScheduler.JOB_ID))
        assertEquals(owner, RouteSyncScheduler.ownerFrom(scheduler.getPendingJob(RouteSyncScheduler.FOLLOWUP_JOB_ID)))
        assertNotNull(library.pendingSyncRevision())
        RouteSyncScheduler.jobQueued(owner, RouteSyncScheduler.FOLLOWUP_JOB_ID, "followup-run")
        assertTrue(RouteSyncScheduler.jobStarted(app, owner, RouteSyncScheduler.FOLLOWUP_JOB_ID, "followup-run",
            requireNotNull(library.pendingSyncRevision())))
        assertNull("starting the follow-up clears the stale finishing job", scheduler.getPendingJob(RouteSyncScheduler.JOB_ID))
        RouteSyncScheduler.jobStopped(app, owner, RouteSyncScheduler.FOLLOWUP_JOB_ID, "followup-run") { false }
        RouteSyncScheduler.cancel(app)
    }

    @Test fun pendingEditDoesNotReplaceEitherFinishingJobId() {
        val owner = "both-finishing-${UUID.randomUUID()}"
        val scheduler = app.getSystemService(JobScheduler::class.java)
        RouteSyncScheduler.cancel(app)
        app.getSharedPreferences(SupabaseAccount.PREFS, Context.MODE_PRIVATE).edit().putString("user_id", owner).commit()
        val library = RouteLibrary(app, owner)
        try {
            library.save(route("first", "Primera"))
            val primaryRevision = requireNotNull(library.pendingSyncRevision())
            RouteSyncScheduler.jobQueued(owner, RouteSyncScheduler.JOB_ID, "primary")
            assertTrue(RouteSyncScheduler.jobStarted(app, owner, RouteSyncScheduler.JOB_ID, "primary", primaryRevision))
            library.save(route("second", "Segunda"))
            val followupId = RouteSyncScheduler.FOLLOWUP_JOB_ID
            val followupRevision = requireNotNull(library.pendingSyncRevision())
            RouteSyncScheduler.jobQueued(owner, followupId, "followup")
            assertTrue(RouteSyncScheduler.jobStarted(app, owner, followupId, "followup", followupRevision))
            val primaryBefore = requireNotNull(scheduler.getPendingJob(RouteSyncScheduler.JOB_ID))
            val followupBefore = requireNotNull(scheduler.getPendingJob(followupId))
            RouteSyncScheduler.jobCompleted(app, owner, RouteSyncScheduler.JOB_ID, "primary",
                { library.pendingSyncRevision() != null }, IllegalStateException("auth rejected")) {}
            RouteSyncScheduler.jobCompleted(app, owner, followupId, "followup",
                { library.pendingSyncRevision() != null }, IllegalStateException("auth rejected")) {}

            library.save(route("third", "Tercera"))

            assertEquals("do not replace the primary slot while Android is finishing it", primaryBefore,
                scheduler.getPendingJob(RouteSyncScheduler.JOB_ID))
            assertEquals("do not replace the follow-up slot while Android is finishing it", followupBefore,
                scheduler.getPendingJob(followupId))
            assertTrue("use a distinct persisted overflow job instead",
                scheduler.allPendingJobs.any { RouteSyncScheduler.isOverflowJob(it) && RouteSyncScheduler.ownerFrom(it) == owner })
            val overflowBefore = scheduler.allPendingJobs.single {
                RouteSyncScheduler.isOverflowJob(it) && RouteSyncScheduler.ownerFrom(it) == owner
            }
            library.save(route("fourth", "Cuarta"))
            val overflowAfter = scheduler.allPendingJobs.single {
                RouteSyncScheduler.isOverflowJob(it) && RouteSyncScheduler.ownerFrom(it) == owner
            }
            assertEquals("coalesce edits into the already-pending overflow job", overflowBefore.id, overflowAfter.id)
            assertEquals(overflowBefore.extras.getString(RouteSyncScheduler.SCHEDULE_TOKEN_KEY),
                overflowAfter.extras.getString(RouteSyncScheduler.SCHEDULE_TOKEN_KEY))
        } finally {
            RouteSyncScheduler.cancel(app)
        }
    }

    @Test fun editBetweenCleanStartAndCompletionSchedulesPendingFollowup() {
        val owner = "clean-start-${java.util.UUID.randomUUID()}"
        val scheduler = app.getSystemService(JobScheduler::class.java)
        RouteSyncScheduler.cancel(app)
        app.getSharedPreferences(SupabaseAccount.PREFS, Context.MODE_PRIVATE).edit().putString("user_id", owner).commit()
        val library = RouteLibrary(app, owner)
        RouteSyncScheduler.jobQueued(owner, RouteSyncScheduler.JOB_ID, "clean-run")
        library.save(route("arrived-late", "Cambio tras lectura limpia"))
        assertNull(scheduler.getPendingJob(RouteSyncScheduler.FOLLOWUP_JOB_ID))
        val revision = requireNotNull(library.pendingSyncRevision())
        assertTrue(RouteSyncScheduler.jobStarted(app, owner, RouteSyncScheduler.JOB_ID, "clean-run", revision))
        assertTrue(library.acknowledgeSync(revision))
        var retry: Boolean? = null
        RouteSyncScheduler.jobCompleted(app, owner, RouteSyncScheduler.JOB_ID, "clean-run",
            { library.pendingSyncRevision() != null }, null) { retry = it }

        assertFalse(requireNotNull(retry))
        assertNull(scheduler.getPendingJob(RouteSyncScheduler.FOLLOWUP_JOB_ID))
        assertNull(library.pendingSyncRevision())
        RouteSyncScheduler.cancel(app)
    }

    @Test fun startingFollowupDoesNotCancelQueuedRetryOfPrimary() {
        val owner = "queued-retry-${UUID.randomUUID()}"
        val scheduler = app.getSystemService(JobScheduler::class.java)
        val primary = RouteSyncScheduler.JOB_ID
        val followup = RouteSyncScheduler.FOLLOWUP_JOB_ID
        RouteSyncScheduler.cancel(app)
        app.getSharedPreferences(SupabaseAccount.PREFS, Context.MODE_PRIVATE).edit()
            .putString("user_id", owner).commit()
        try {
            val library = RouteLibrary(app, owner)
            library.save(route("first", "Primera"))
            val firstRevision = requireNotNull(library.pendingSyncRevision())
            val original = requireNotNull(scheduler.getPendingJob(primary))
            RouteSyncScheduler.jobQueued(owner, primary, "primary-first-run")
            assertTrue(RouteSyncScheduler.jobStarted(app, owner, primary, "primary-first-run", firstRevision))

            library.save(route("second", "Segunda"))
            val secondRevision = requireNotNull(library.pendingSyncRevision())
            assertNotNull(scheduler.getPendingJob(followup))
            assertTrue(RouteSyncScheduler.jobStopped(app, owner, primary, "primary-first-run") {
                library.pendingSyncRevision() != null
            })

            RouteSyncScheduler.jobQueued(owner, followup, "followup-run")
            RouteSyncScheduler.jobQueued(owner, primary, "primary-retry")
            assertTrue(RouteSyncScheduler.jobStarted(app, owner, followup, "followup-run", secondRevision))
            assertEquals("a queued retry is not a stale finishing registration", original,
                scheduler.getPendingJob(primary))
        } finally {
            RouteSyncScheduler.cancel(app)
        }
    }

    @Test fun startingFollowupPreservesPrimaryStillInBackoff() {
        val owner = "backoff-${UUID.randomUUID()}"
        val scheduler = app.getSystemService(JobScheduler::class.java)
        val primary = RouteSyncScheduler.JOB_ID
        val followup = RouteSyncScheduler.FOLLOWUP_JOB_ID
        RouteSyncScheduler.cancel(app)
        app.getSharedPreferences(SupabaseAccount.PREFS, Context.MODE_PRIVATE)
            .edit().putString("user_id", owner).commit()
        try {
            val library = RouteLibrary(app, owner)
            library.save(route("first", "Primera"))
            val original = requireNotNull(scheduler.getPendingJob(primary))
            RouteSyncScheduler.jobQueued(owner, primary, "first-run")
            assertTrue(RouteSyncScheduler.jobStarted(
                app, owner, primary, "first-run", requireNotNull(library.pendingSyncRevision())))
            library.save(route("second", "Segunda"))
            assertNotNull(scheduler.getPendingJob(followup))
            assertTrue(RouteSyncScheduler.jobStopped(app, owner, primary, "first-run") {
                library.pendingSyncRevision() != null
            })

            RouteSyncScheduler.jobQueued(owner, followup, "followup-run")
            assertTrue(RouteSyncScheduler.jobStarted(
                app, owner, followup, "followup-run", requireNotNull(library.pendingSyncRevision())))
            library.save(route("third", "Tercera"))

            val preserved = requireNotNull(scheduler.getPendingJob(primary))
            assertEquals(original.extras.getString(RouteSyncScheduler.SCHEDULE_TOKEN_KEY),
                preserved.extras.getString(RouteSyncScheduler.SCHEDULE_TOKEN_KEY))
            assertFalse(scheduler.allPendingJobs.any(RouteSyncScheduler::isOverflowJob))
        } finally {
            RouteSyncScheduler.cancel(app)
        }
    }

    @Test fun lateStoppedRunCannotFinishReplacementWithSameJobId() {
        val owner = "run-token-${java.util.UUID.randomUUID()}"
        val scheduler = app.getSystemService(JobScheduler::class.java)
        RouteSyncScheduler.cancel(app)
        app.getSharedPreferences(SupabaseAccount.PREFS, Context.MODE_PRIVATE).edit().putString("user_id", owner).commit()
        val library = RouteLibrary(app, owner)
        library.save(route("current", "Ruta pendiente"))
        val revision = requireNotNull(library.pendingSyncRevision())
        RouteSyncScheduler.jobQueued(owner, RouteSyncScheduler.JOB_ID, "old-run")
        assertTrue(RouteSyncScheduler.jobStarted(app, owner, RouteSyncScheduler.JOB_ID, "old-run", revision))
        assertTrue(RouteSyncScheduler.jobStopped(app, owner, RouteSyncScheduler.JOB_ID, "old-run") {
            library.pendingSyncRevision() != null
        })
        RouteSyncScheduler.jobQueued(owner, RouteSyncScheduler.JOB_ID, "new-run")
        assertTrue(RouteSyncScheduler.jobStarted(app, owner, RouteSyncScheduler.JOB_ID, "new-run", revision))
        var staleFinishCalled = false
        RouteSyncScheduler.jobCompleted(app, owner, RouteSyncScheduler.JOB_ID, "old-run",
            { library.pendingSyncRevision() != null }, null) { staleFinishCalled = true }

        assertFalse(staleFinishCalled)
        assertTrue(RouteSyncScheduler.enqueue(app, owner, revision))
        assertNull(scheduler.getPendingJob(RouteSyncScheduler.FOLLOWUP_JOB_ID))
        RouteSyncScheduler.cancel(app)
    }

    @Test fun stopCallbackPreservesRetryWhenWorkerAlreadyPostedCompletion() {
        assertTrue(effectiveStopRetry(stoppedRetry = false, completionRetry = true))
        assertFalse(effectiveStopRetry(stoppedRetry = false, completionRetry = false))
        assertTrue(effectiveStopRetry(stoppedRetry = true, completionRetry = false))
        assertFalse(effectiveStopRetry(stoppedRetry = false, completionRetry = null))
    }

    @Test fun workerRetriesOnlyTransientFailureForSameOwnerWithPendingRevision() {
        assertTrue(shouldRetryRouteSync("alice", "alice", true, RetryableAccountSyncFailure("offline")))
        assertTrue(shouldRetryRouteSync("alice", "alice", true, null))
        assertTrue(shouldRetryRouteSync("alice", "alice", true, InterruptedException("stopped by scheduler")))
        assertFalse(shouldRetryRouteSync("alice", "alice", true, java.io.IOException("local storage failed")))
        assertFalse(shouldRetryRouteSync("alice", "bob", true, RetryableAccountSyncFailure("offline")))
        assertFalse(shouldRetryRouteSync("alice", "alice", false, RetryableAccountSyncFailure("offline")))
        assertFalse(shouldRetryRouteSync("alice", "alice", true, IllegalStateException("auth rejected")))
    }

    @Test fun cleanAutomaticMergeNeverPostsButManualSyncCanExplicitlyUploadCleanSnapshot() {
        assertFalse(shouldUploadRouteSnapshot(null, pendingOnly = false, forceUpload = false))
        assertFalse(shouldUploadRouteSnapshot(null, pendingOnly = true, forceUpload = true))
        assertTrue(shouldUploadRouteSnapshot(7L, pendingOnly = false, forceUpload = false))
        assertTrue(shouldUploadRouteSnapshot(7L, pendingOnly = true, forceUpload = false))
        assertTrue(shouldUploadRouteSnapshot(null, pendingOnly = false, forceUpload = true))
        assertFalse(shouldUploadRouteSnapshot(7L, pendingOnly = false, forceUpload = false, pullOnly = true))
    }

    @Test fun sessionFenceRejectsAccountSwitchAndSameOwnerReloginGeneration() {
        assertTrue(syncSessionMatches("alice", "alice", "login-1", "login-1"))
        assertFalse(syncSessionMatches("alice", "bob", "login-1", "login-1"))
        assertFalse(syncSessionMatches("alice", "alice", "login-1", "login-2"))
        assertFalse(syncSessionMatches("alice", null, "login-1", null))
    }

    @Test fun replayingAcknowledgedConfirmedTripLeavesLibraryCleanAndUnchanged() {
        val owner = "replay-${java.util.UUID.randomUUID()}"
        val library = RouteLibrary(app, owner)
        val saved = route("gps-replay", "Viaje confirmado")
        val trip = Trip(saved.id, 10L, 20L, 120, true, emptyList())
        assertTrue(library.recordConfirmed(saved, trip))
        assertTrue(library.acknowledgeSync(requireNotNull(library.pendingSyncRevision())))
        val file = app.getFileStreamPath("route-library-$owner.json")
        val before = file.readBytes()

        assertTrue(RouteLibrary(app, owner).recordConfirmed(saved, trip))
        val reopened = RouteLibrary(app, owner)
        assertEquals(listOf(trip), reopened.history())
        assertNull(reopened.pendingSyncRevision())
        assertArrayEquals(before, file.readBytes())
    }

    @Test fun confirmedTripRecordIsAnOwnerScopedPendingChange() {
        val library = RouteLibrary(app, "sync-trip-owner")
        val saved = route("gps-route", "Conducción")
        val trip = Trip("gps-route", 10L, 20L, 900, true, listOf(
            TrackSample(Point(20.0,-105.0), 10L), TrackSample(Point(20.01,-105.01), 20L)))
        assertTrue(library.recordConfirmed(saved, trip))
        assertNotNull("confirmed trip and its route must be queued for sync", library.pendingSyncRevision())
        assertEquals(1, library.history().size)
    }
}
