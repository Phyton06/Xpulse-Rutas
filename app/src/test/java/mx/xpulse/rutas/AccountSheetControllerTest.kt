package mx.xpulse.rutas

import android.widget.TextView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AccountSheetControllerTest {
    @Test fun requestDisablesDuplicateAndFailureRestoresRetry() {
        val context = RuntimeEnvironment.getApplication()
        val message = TextView(context)
        val syncButton = TextView(context)
        val controller = AccountSheetController(message, syncButton)
        controller.setState(AccountSyncState.READY)

        var starts = 0
        controller.requestSync { starts++ }
        controller.requestSync { starts++ }

        assertEquals(1, starts)
        assertEquals(AccountSyncState.SYNCING, controller.state)
        assertEquals("Sincronizando…", syncButton.text.toString())
        assertFalse(syncButton.isEnabled)

        controller.setState(AccountSyncState.FAILED)
        assertTrue(syncButton.isEnabled)
        assertEquals("Reintentar", syncButton.text.toString())
        assertTrue(message.text.toString().contains("guardadas en este teléfono"))
    }
}
