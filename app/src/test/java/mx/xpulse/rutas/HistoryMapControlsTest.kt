package mx.xpulse.rutas

import android.content.Context
import android.view.View
import android.widget.TextView
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import mx.xpulse.rutas.navigation.Point

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h640dp-mdpi")
class HistoryMapControlsTest {
    private val app by lazy { RuntimeEnvironment.getApplication() }
    private val accountPrefs by lazy { app.getSharedPreferences(SupabaseAccount.PREFS, Context.MODE_PRIVATE) }

    @Before fun prepareSignedInUser() {
        accountPrefs.edit().clear().putString("user_id", "history-map-controls").commit()
    }

    @After fun clearSession() {
        accountPrefs.edit().clear().commit()
    }

    @Test fun noGeometryHistoryHidesZoomControls() {
        val activity = launchActivity()
        invoke(activity, "showHistoryDetail", Trip("no-geometry", 1L, 2L, 120, false, emptyList()), null)

        assertEquals(View.GONE, field<View>(activity, "mapZoom").visibility)
        activity.finish()
    }

    @Test fun recordedTraceHistoryKeepsZoomControlsAvailable() {
        val activity = launchActivity()
        val trip = Trip("trace", 1L, 2L, 120, false, listOf(
            TrackSample(Point(19.3, -99.1), 1L),
            TrackSample(Point(19.4, -99.1), 2L),
        ))
        invoke(activity, "showHistoryDetail", trip, null)

        assertEquals(View.VISIBLE, field<View>(activity, "mapZoom").visibility)
        activity.finish()
    }

    @Test fun collapsingPlannerDetailsResetsToggleLabel() {
        val activity = launchActivity()
        setField(activity, "route", SavedRoute("options", "Opciones", emptyList()))
        setField(activity, "plannerDetailsExpanded", true)
        field<TextView>(activity, "toggleMap").text = "Paradas y opciones  ·  Ocultar"

        invoke(activity, "refreshActions")

        assertEquals("Editar recorrido", field<TextView>(activity, "toggleMap").text.toString())
        assertEquals(View.GONE, field<View>(activity, "plannerDetails").visibility)
        activity.finish()
    }

    private fun launchActivity() = Robolectric.buildActivity(MainActivity::class.java)
        .create().start().resume().visible().get()

    private fun invoke(activity: MainActivity, name: String, vararg arguments: Any?): Any? =
        activity.javaClass.declaredMethods.first {
            it.name == name && it.parameterCount == arguments.size
        }.apply { isAccessible = true }.invoke(activity, *arguments)

    private fun setField(activity: MainActivity, name: String, value: Any?) {
        activity.javaClass.getDeclaredField(name).apply { isAccessible = true }.set(activity, value)
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> field(activity: MainActivity, name: String): T =
        activity.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(activity) as T
}
