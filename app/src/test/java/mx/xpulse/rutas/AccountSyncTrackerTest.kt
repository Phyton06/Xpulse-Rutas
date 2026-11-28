package mx.xpulse.rutas

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AccountSyncTrackerTest {
    @Test fun reopeningSheetForSameOwnerCannotStartDuplicateAndReceivesOutcome() {
        val tracker = AccountSyncTracker()
        assertEquals(AccountSyncState.READY, tracker.stateFor("owner-a"))
        assertTrue(tracker.tryBegin("owner-a"))
        assertEquals(AccountSyncState.SYNCING, tracker.stateFor("owner-a"))
        assertFalse(tracker.tryBegin("owner-a"))

        tracker.finish("owner-a", AccountSyncState.FAILED)
        assertEquals(AccountSyncState.FAILED, tracker.stateFor("owner-a"))
        assertTrue(tracker.tryBegin("owner-a"))
    }

    @Test fun staleOwnerCompletionCannotReplaceCurrentOwnersState() {
        val tracker = AccountSyncTracker()
        assertTrue(tracker.tryBegin("owner-a"))
        assertTrue(tracker.tryBegin("owner-b"))
        tracker.finish("owner-a", AccountSyncState.SUCCEEDED)
        assertEquals(AccountSyncState.SYNCING, tracker.stateFor("owner-b"))
    }
}
