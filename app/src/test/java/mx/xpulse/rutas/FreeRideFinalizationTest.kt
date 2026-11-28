package mx.xpulse.rutas

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FreeRideFinalizationTest {
    @Test fun failedLocalCommitRetainsRecoveryAndNeverStartsSync() {
        val decision = freeRideFinalization(meters = 240, samples = 3, localWriteSucceeded = false)
        assertTrue(decision.qualified)
        assertTrue(decision.retainRecovery)
        assertFalse(decision.syncAfterLocalCommit)
    }

    @Test fun onlyAConfirmedLocalCommitCanSyncAndClearRecovery() {
        val saved = freeRideFinalization(meters = 100, samples = 2, localWriteSucceeded = true)
        assertTrue(saved.qualified)
        assertFalse(saved.retainRecovery)
        assertTrue(saved.syncAfterLocalCommit)

        val tooShort = freeRideFinalization(meters = 99, samples = 2, localWriteSucceeded = true)
        val tooFewSamples = freeRideFinalization(meters = 100, samples = 1, localWriteSucceeded = true)
        assertFalse(tooShort.qualified)
        assertFalse(tooShort.syncAfterLocalCommit)
        assertFalse(tooFewSamples.qualified)
        assertFalse(tooFewSamples.syncAfterLocalCommit)
    }
}
