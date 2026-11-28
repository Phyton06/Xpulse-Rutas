package mx.xpulse.rutas

import android.app.Activity
import android.app.AlertDialog
import android.os.Looper
import android.content.Context
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ConnectionNotificationRationaleTest {
    @Test fun passiveDismissalDoesNotConsumePromptButContinueDoes() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val preferences = activity.getSharedPreferences("notification-rationale-test", Context.MODE_PRIVATE)
        preferences.edit().clear().commit()
        var requested = 0
        var deferred = 0

        showConnectionNotificationRationale(activity, preferences,
            onContinue = { requested++ }, onSkip = { deferred++ }).cancel()

        assertFalse(preferences.getBoolean(CONNECTION_NOTIFICATION_PROMPTED_KEY, false))
        assertFalse(requested > 0)
        assertFalse(deferred > 0)

        val dialog = showConnectionNotificationRationale(activity, preferences,
            onContinue = { requested++ }, onSkip = { deferred++ })
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(preferences.getBoolean(CONNECTION_NOTIFICATION_PROMPTED_KEY, false))
        assertTrue(requested == 1)
        assertFalse(deferred > 0)
    }

    @Test fun explicitSkipConsumesPromptAndAdvancesWithoutRequestingAndroidPermission() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val preferences = activity.getSharedPreferences("notification-rationale-skip-test", Context.MODE_PRIVATE)
        preferences.edit().clear().commit()
        var requested = 0
        var deferred = 0
        val dialog = showConnectionNotificationRationale(activity, preferences,
            onContinue = { requested++ }, onSkip = { deferred++ })
        dialog.getButton(AlertDialog.BUTTON_NEGATIVE).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(preferences.getBoolean(CONNECTION_NOTIFICATION_PROMPTED_KEY, false))
        assertFalse(requested > 0)
        assertTrue(deferred == 1)
    }
}
