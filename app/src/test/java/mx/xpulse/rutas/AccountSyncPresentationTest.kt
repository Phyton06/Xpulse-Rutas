package mx.xpulse.rutas

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AccountSyncPresentationTest {
    @Test fun offlineAndFailedSyncNeverClaimBackupAndCanBeRetried() {
        val offline = accountSyncContent(AccountSyncState.OFFLINE)
        assertTrue(offline.message.contains("Sin conexión"))
        assertTrue(offline.message.contains("guardadas en este teléfono"))
        assertTrue(offline.canRetry)

        val failed = accountSyncContent(AccountSyncState.FAILED)
        assertTrue(failed.message.contains("No se pudo sincronizar"))
        assertTrue(failed.message.contains("guardadas en este teléfono"))
        assertTrue(failed.canRetry)
        assertFalse(failed.message.contains("sincronización completada", ignoreCase = true))
    }

    @Test fun signOutIsBlockedUntilServiceStateIsKnownAndWhileAnyRideIsActive() {
        assertFalse(accountSignOutAllowed(serviceStateKnown = false, serviceRecording = false, guidedActive = false, activityRecording = false))
        assertFalse(accountSignOutAllowed(serviceStateKnown = true, serviceRecording = true, guidedActive = false, activityRecording = false))
        assertFalse(accountSignOutAllowed(serviceStateKnown = true, serviceRecording = false, guidedActive = true, activityRecording = false))
        assertTrue(accountSignOutAllowed(serviceStateKnown = true, serviceRecording = false, guidedActive = false, activityRecording = false))
    }

    @Test fun inFlightSyncPreventsDuplicatesAndSuccessIsExplicit() {
        val running = accountSyncContent(AccountSyncState.SYNCING)
        assertEquals("Sincronizando…", running.actionLabel)
        assertFalse(running.canRetry)

        val success = accountSyncContent(AccountSyncState.SUCCEEDED)
        assertTrue(success.message.contains("Sincronización completada"))
        assertTrue(success.canRetry)
    }
}
