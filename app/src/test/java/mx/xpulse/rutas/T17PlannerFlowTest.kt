package mx.xpulse.rutas

import android.app.Dialog
import android.content.Context
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import mx.xpulse.rutas.navigation.RouteService
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h640dp-mdpi")
class T17PlannerFlowTest {
    private val app by lazy { RuntimeEnvironment.getApplication() }
    private val accountPrefs by lazy { app.getSharedPreferences(SupabaseAccount.PREFS, Context.MODE_PRIVATE) }

    @Before fun prepareSignedInUser() {
        accountPrefs.edit().clear().putString("user_id", "t17-verifier").commit()
    }

    @After fun clearSession() {
        accountPrefs.edit().clear().commit()
    }

    @Test fun currentLocationChoiceExitsMapOriginPickMode() {
        val activity = launchActivity()
        invoke(activity, "chooseOrigin")
        clickDialogAction("Elegir punto en el mapa")
        assertTrue(field<Boolean>(activity, "selectingOrigin"))

        invoke(activity, "chooseOrigin")
        clickDialogAction("Usar mi ubicación actual")

        assertFalse("current-location choice must cancel the prior map-pick mode", field(activity, "selectingOrigin"))
        activity.finish()
    }

    @Test fun plannerKeepsEveryProviderReturnedCandidate() {
        val activity = launchActivity()
        val options = listOf(
            RouteService.RouteOption(emptyList(), 10_000, 900, false),
            RouteService.RouteOption(emptyList(), 12_000, 1_000, false),
            RouteService.RouteOption(emptyList(), 13_000, 1_100, true),
            RouteService.RouteOption(emptyList(), 14_000, 1_200, true),
        )

        val result = invoke(activity, "plannedRoutes", options, "Prueba")

        assertTrue("planner conversion must retain a list of provider candidates", result is List<*>)
        val choices = result as List<*>
        assertEquals(4, choices.size)
        val flags = choices.map { choice ->
            choice!!.javaClass.getDeclaredField("unpaved").apply { isAccessible = true }.getBoolean(choice)
        }
        assertEquals(listOf(false, false, true, true), flags)
        val routes = choices.map { choice ->
            choice!!.javaClass.getDeclaredField("route").apply { isAccessible = true }.get(choice) as SavedRoute
        }
        assertEquals(4, routes.map { it.id }.distinct().size)
        val defaultChoice = invoke(activity, "preferredRouteChoice", choices, false)!!
        val dirtPreferredChoice = invoke(activity, "preferredRouteChoice", choices, true)!!
        assertEquals(routes.first().id, choiceRoute(defaultChoice).id)
        assertEquals(routes[2].id, choiceRoute(dirtPreferredChoice).id)
        setField(activity, "routeChoices", choices)
        setField(activity, "route", routes.first())
        setField(activity, "routeUsesDirt", false)
        invoke(activity, "renderRouteChoices")
        val panel = field<ViewGroup>(activity, "routeChoicesPanel")
        assertEquals("header, explanation and four provider rows", 6, panel.childCount)
        val renderedText = collectText(panel)
        assertTrue(renderedText.contains("Ruta principal"))
        assertTrue(renderedText.contains("Alternativa 1"))
        assertTrue(renderedText.contains("Alternativa 2 · sin pavimentar"))
        assertTrue(renderedText.contains("Alternativa 3 · sin pavimentar"))
        panel.getChildAt(3).performClick()
        assertEquals(routes[1].id, field<SavedRoute>(activity, "route").id)
        assertFalse(field(activity, "routeUsesDirt"))
        panel.getChildAt(4).performClick()
        assertEquals(routes[2].id, field<SavedRoute>(activity, "route").id)
        assertTrue(field(activity, "routeUsesDirt"))
        activity.finish()
    }

    @Test fun waypointEditRetainsTheSelectedSurfacePreference() {
        val activity = launchActivity()
        val options = listOf(
            RouteService.RouteOption(emptyList(), 10_000, 900, false),
            RouteService.RouteOption(emptyList(), 12_000, 1_000, false),
            RouteService.RouteOption(emptyList(), 13_000, 1_100, true),
            RouteService.RouteOption(emptyList(), 14_000, 1_200, true),
        )
        val choices = invoke(activity, "plannedRoutes", options, "Prueba") as List<*>
        val selected = choiceRoute(choices[3]!!)
        setField(activity, "routeChoices", choices)
        setField(activity, "route", selected)
        setField(activity, "routeUsesDirt", true)

        invoke(activity, "previewEditedRoutes", choices)

        assertEquals(choiceRoute(choices[2]!!).id, field<SavedRoute>(activity, "route").id)
        assertTrue(field(activity, "routeUsesDirt"))
        activity.finish()
    }

    @Test fun searchedAddressReplansAnExistingRouteFromTheExplicitOrigin() {
        val activity = launchActivity()
        val destination = mx.xpulse.rutas.navigation.Point(19.3, -99.1)
        val stop = mx.xpulse.rutas.navigation.Point(19.2, -99.1)
        val current = SavedRoute("existing", "Destino", emptyList())
        setField(activity, "route", current)
        setField(activity, "destinationPoint", destination)
        field<MutableList<mx.xpulse.rutas.navigation.Point>>(activity, "intermediatePoints").add(stop)
        field<MutableList<String>>(activity, "stopNames").add("Parada")
        setField(activity, "selectingOrigin", true)
        var replanned: List<Any>? = null
        val replan: (mx.xpulse.rutas.navigation.Point, String, List<mx.xpulse.rutas.navigation.Point>, List<String>) -> Unit =
            { target, title, stops, names -> replanned = listOf(target, title, stops, names) }
        val place = RouteService.Place("Origen buscado", mx.xpulse.rutas.navigation.Point(19.1, -99.1))

        invoke(activity, "applySearchedOrigin", place, replan)

        assertEquals(place.point, field<mx.xpulse.rutas.navigation.Point>(activity, "originPoint"))
        assertTrue(field(activity, "originChosen"))
        assertFalse(field(activity, "selectingOrigin"))
        assertEquals(listOf(destination, current.title, listOf(stop), listOf("Parada")), replanned)
        activity.finish()
    }

    @Test fun historyDetourRestoresEveryChoiceAndTheSelectedCandidate() {
        val activity = launchActivity()
        val options = listOf(
            RouteService.RouteOption(emptyList(), 10_000, 900, false),
            RouteService.RouteOption(emptyList(), 12_000, 1_000, false),
            RouteService.RouteOption(emptyList(), 13_000, 1_100, true),
            RouteService.RouteOption(emptyList(), 14_000, 1_200, true),
        )
        val choices = invoke(activity, "plannedRoutes", options, "Prueba") as List<*>
        val selected = choiceRoute(choices[2]!!)
        setField(activity, "routeChoices", choices)
        setField(activity, "route", selected)
        setField(activity, "routeUsesDirt", true)
        val trip = Trip("history-detour", 1L, 2L, 10_000, false, listOf(
            TrackSample(mx.xpulse.rutas.navigation.Point(19.3, -99.1), 1L),
            TrackSample(mx.xpulse.rutas.navigation.Point(19.4, -99.1), 2L),
        ))

        invoke(activity, "showHistoryDetail", trip, null)
        invoke(activity, "openPlanner")

        val restoredChoices = field<List<*>>(activity, "routeChoices")
        assertEquals(4, restoredChoices.size)
        assertEquals(selected.id, field<SavedRoute>(activity, "route").id)
        assertTrue(field(activity, "routeUsesDirt"))
        activity.finish()
    }

    @Test fun savedAndFavoriteStateUpdatesTheMatchingCandidateByIdentity() {
        val activity = launchActivity()
        val options = listOf(
            RouteService.RouteOption(emptyList(), 10_000, 900, false),
            RouteService.RouteOption(emptyList(), 12_000, 1_000, true),
        )
        val choices = invoke(activity, "plannedRoutes", options, "Prueba") as List<*>
        val routes = choices.map { choice ->
            choice!!.javaClass.getDeclaredField("route").apply { isAccessible = true }.get(choice) as SavedRoute
        }
        val marked = routes.first().copy(saved = true, favorite = true)
        setField(activity, "routeChoices", choices)

        invoke(activity, "replacePlannerRouteChoice", marked)

        val updated = field<List<*>>(activity, "routeChoices")
        val updatedRoutes = updated.map { choice ->
            choice!!.javaClass.getDeclaredField("route").apply { isAccessible = true }.get(choice) as SavedRoute
        }
        assertEquals(listOf(marked.id, routes[1].id), updatedRoutes.map { it.id })
        assertTrue(updatedRoutes[0].saved)
        assertTrue(updatedRoutes[0].favorite)
        assertEquals(routes[1], updatedRoutes[1])
        activity.finish()
    }

    private fun launchActivity() = Robolectric.buildActivity(MainActivity::class.java)
        .create().start().resume().visible().get()

    private fun clickDialogAction(text: String) {
        shadowOf(Looper.getMainLooper()).idle()
        val dialog: Dialog = ShadowDialog.getLatestDialog()
        val button = findText(dialog.window!!.decorView, text)
        assertNotNull("missing action: $text", button)
        button!!.performClick()
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun choiceRoute(choice: Any): SavedRoute =
        choice.javaClass.getDeclaredField("route").apply { isAccessible = true }.get(choice) as SavedRoute

    private fun collectText(root: View): List<String> = buildList {
        if (root is TextView) add(root.text.toString())
        if (root is ViewGroup) for (index in 0 until root.childCount) addAll(collectText(root.getChildAt(index)))
    }

    private fun findText(root: View, text: String): TextView? {
        if (root is TextView && root.text.toString() == text) return root
        if (root is ViewGroup) for (index in 0 until root.childCount) {
            findText(root.getChildAt(index), text)?.let { return it }
        }
        return null
    }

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
