package mx.xpulse.rutas

import android.content.Context
import android.content.ContextWrapper
import mx.xpulse.rutas.navigation.LegStep
import mx.xpulse.rutas.navigation.Point
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class RouteLibraryCommitTest {
    private fun route(id: String) = SavedRoute(id, "Conducción libre", listOf(
        LegStep(listOf(Point(19.4, -99.1), Point(19.401, -99.1)), 0.0, null, "", "Conducción libre"),
    ))
    private fun trip(id: String) = Trip(id, 1000L, 2000L, 120, false, listOf(
        TrackSample(Point(19.4, -99.1), 1000L), TrackSample(Point(19.401, -99.1), 2000L),
    ))

    @Test fun confirmedCommitIsVisibleFromFreshPublicLibraryRead() {
        val context = RuntimeEnvironment.getApplication()
        val files = File(context.cacheDir, "route-library-${UUID.randomUUID()}").apply { mkdirs() }
        val isolated = object : ContextWrapper(context) { override fun getFilesDir(): File = files }
        val id = "free-${UUID.randomUUID()}"
        assertTrue(RouteLibrary(isolated, "owner-$id").recordConfirmed(route(id), trip(id)))
        assertTrue(RouteLibrary(isolated, "owner-$id").history().contains(trip(id)))
    }

    @Test fun failedStorageDoesNotReportAConfirmedHistoryCommit() {
        val context = RuntimeEnvironment.getApplication()
        val blocker = File(context.cacheDir, "not-a-directory-${UUID.randomUUID()}").apply { writeText("block") }
        val isolated = object : ContextWrapper(context) { override fun getFilesDir(): File = blocker }
        val id = "free-${UUID.randomUUID()}"
        assertFalse(RouteLibrary(isolated, "owner-$id").recordConfirmed(route(id), trip(id)))
    }

    @Test fun concurrentLegacyMigrationCannotOverwriteACommittedRoute() {
        val context = RuntimeEnvironment.getApplication()
        val owner = "migration-${UUID.randomUUID()}"
        val seed = RouteLibrary(context, "migration-seed-${UUID.randomUUID()}")
        seed.save(route("legacy").copy(title = "Ruta heredada"))
        context.getFileStreamPath("route-library-$owner.json").writeText(seed.snapshot().toString())

        val migrationEntered = CountDownLatch(1)
        val releaseMigration = CountDownLatch(1)
        val writerStarted = CountDownLatch(1)
        val failure = AtomicReference<Throwable?>()
        val migrationThread = Thread {
            runCatching {
                RouteLibrary(context, owner, beforeLegacyMetadataCommit = {
                    migrationEntered.countDown()
                    check(releaseMigration.await(5, TimeUnit.SECONDS))
                })
            }.onFailure(failure::set)
        }
        val writerThread = Thread {
            writerStarted.countDown()
            runCatching { RouteLibrary(context, owner).save(route("new").copy(title = "Ruta nueva")) }
                .onFailure(failure::set)
        }
        migrationThread.start()
        assertTrue(migrationEntered.await(5, TimeUnit.SECONDS))
        writerThread.start()
        assertTrue(writerStarted.await(5, TimeUnit.SECONDS))
        try {
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2)
            while (writerThread.state != Thread.State.BLOCKED && System.nanoTime() < deadline) Thread.yield()
            assertTrue("the concurrent writer must wait for migration's owner lock", writerThread.state == Thread.State.BLOCKED)
        } finally {
            releaseMigration.countDown()
        }
        migrationThread.join(5_000)
        writerThread.join(5_000)
        assertFalse(migrationThread.isAlive)
        assertFalse(writerThread.isAlive)
        failure.get()?.let { throw AssertionError("concurrent migration failed", it) }

        val reopened = RouteLibrary(context, owner)
        assertEquals(setOf("legacy", "new"), reopened.saved().map { it.id }.toSet())
        assertTrue(requireNotNull(reopened.pendingSyncRevision()) >= 2L)
    }

    @Test fun unreadableHistoryConstructionReturnsFailureWithoutThrowing() {
        val context = RuntimeEnvironment.getApplication()
        val files = File(context.cacheDir, "route-library-corrupt-${UUID.randomUUID()}").apply { mkdirs() }
        val isolated = object : ContextWrapper(context) { override fun getFilesDir(): File = files }
        val id = "free-${UUID.randomUUID()}"
        val owner = "owner-$id"
        File(files, "route-library-$owner.json").writeText("{")
        val saved = recordRideConfirmed(isolated, owner, route(id), trip(id))
        assertFalse(saved)
        assertTrue(freeRideFinalization(120, 2, saved).retainRecovery)
        assertFalse(freeRideFinalization(120, 2, saved).syncAfterLocalCommit)
    }
}
