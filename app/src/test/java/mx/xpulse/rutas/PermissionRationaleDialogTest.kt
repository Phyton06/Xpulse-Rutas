package mx.xpulse.rutas

import android.app.Activity
import android.app.AlertDialog
import android.os.Looper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PermissionRationaleDialogTest {
    @Test fun continuingRunsOnlyTheActionThatMayOpenAndroidSettingsOrPrompt() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        var continued = 0
        var deferred = 0
        val dialog = PermissionRationaleDialog.show(
            activity,
            PermissionReason.PRECISE_LOCATION,
            onPrimary = { continued++ },
            onSecondary = { deferred++ },
        )
        assertEquals("Continuar", dialog.getButton(AlertDialog.BUTTON_POSITIVE).text.toString())
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(1, continued)
        assertEquals(0, deferred)
    }

    @Test fun choosingNowNotRunsOnlyTheDeferActionAndBackDismissalRunsNeither() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        var continued = 0
        var deferred = 0
        val skipped = PermissionRationaleDialog.show(
            activity,
            PermissionReason.CONNECTION_NOTIFICATIONS,
            onPrimary = { continued++ },
            onSecondary = { deferred++ },
        )
        assertEquals("Ahora no", skipped.getButton(AlertDialog.BUTTON_NEGATIVE).text.toString())
        skipped.getButton(AlertDialog.BUTTON_NEGATIVE).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(0, continued)
        assertEquals(1, deferred)

        val dismissed = PermissionRationaleDialog.show(
            activity,
            PermissionReason.BACKGROUND_LOCATION,
            onPrimary = { continued++ },
            onSecondary = { deferred++ },
        )
        dismissed.cancel()
        assertFalse(dismissed.isShowing)
        assertEquals(0, continued)
        assertEquals(1, deferred)
    }
}
