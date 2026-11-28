package mx.xpulse.rutas

import android.content.Context
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DashboardServiceAccountStateTest {
    @Test fun serviceOwnedBikeRegistrationIsVisibleEvenWhenActivityStateIsMissing() {
        val context = RuntimeEnvironment.getApplication()
        val preferences = context.getSharedPreferences(DashboardService.PREFS, Context.MODE_PRIVATE)
        preferences.edit().remove(DashboardService.KEY_ADDRESS).commit()
        assertFalse(DashboardService.hasSavedMotorcycle(context))
        preferences.edit().putString(DashboardService.KEY_ADDRESS, "AA:BB:CC:DD:EE:FF").commit()
        assertTrue(DashboardService.hasSavedMotorcycle(context))
        preferences.edit().remove(DashboardService.KEY_ADDRESS).commit()
    }
}
