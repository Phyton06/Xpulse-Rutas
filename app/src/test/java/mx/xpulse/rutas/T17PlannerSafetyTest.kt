package mx.xpulse.rutas

import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import mx.xpulse.rutas.navigation.Point
import org.json.JSONObject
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
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h640dp-mdpi")
class T17PlannerSafetyTest {
    private val app by lazy { RuntimeEnvironment.getApplication() }
    private val accountPrefs by lazy { app.getSharedPreferences(SupabaseAccount.PREFS, Context.MODE_PRIVATE) }

    @Before fun prepareSignedInUser() {
        accountPrefs.edit().clear().putString("user_id", "t17-safety").commit()
    }

    @After fun clearSession() {
        accountPrefs.edit().clear().commit()
    }

    @Test fun latePlannerResponsesAreRejectedAfterANewerIntent() {
        val activity = launchActivity()
        val first = invoke(activity, "beginPlannerEdit") as Long
        val second = invoke(activity, "beginPlannerEdit") as Long

        assertTrue(second > first)
        assertFalse(invoke(activity, "isCurrentPlannerEdit", first) as Boolean)
        assertTrue(invoke(activity, "isCurrentPlannerEdit", second) as Boolean)
        activity.finish()
    }

    @Test fun stalePlanHasNoGeometryOrOfflineVisibleRouteClaim() {
        val activity = launchActivity()
        val first = Point(19.01, -99.1)
        val second = Point(19.02, -99.1)
        val route = SavedRoute("existing", "Destino", listOf(
            mx.xpulse.rutas.navigation.LegStep(listOf(first, second), 100.0, null, "Calle"),
        ))
        setField(activity, "route", route)
        setField(activity, "routeNeedsRecalculation", true)

        assertTrue((invoke(activity, "routePointsForDisplay") as List<*>).isEmpty())
        val offline = invoke(activity, "mapNetworkPresentationForCurrentMap", false) as MapNetworkPresentation
        assertFalse(offline.detail.contains("ruta que estás viendo permanece visible"))
        assertTrue(offline.detail.contains("No hay una ruta en pantalla"))
        activity.finish()
    }

    @Test fun pendingCurrentOriginReplanSurvivesLeavingAndReturningToMap() {
        val activity = launchActivity()
        setField(activity, "route", SavedRoute("existing", "Destino", emptyList()))
        setField(activity, "destinationPoint", Point(19.3, -99.1))
        setField(activity, "routeNeedsRecalculation", true)
        setField(activity, "pendingCurrentOriginReplan", true)
        val pageType = field<Any>(activity, "page").javaClass
        val pages = pageType.enumConstants
        val mapPage = pages.first { (it as Enum<*>).name == "MAP" }
        val homePage = pages.first { (it as Enum<*>).name == "HOME" }

        invoke(activity, "selectPage", mapPage)
        invoke(activity, "selectPage", homePage)

        assertTrue(field(activity, "pendingCurrentOriginReplan"))
        activity.finish()
    }

    @Test fun inFlightCurrentOriginReplanIsRequeuedWhenLeavingMap() {
        val activity = launchActivity()
        val pageType = field<Any>(activity, "page").javaClass
        val pages = pageType.enumConstants
        val mapPage = pages.first { (it as Enum<*>).name == "MAP" }
        val homePage = pages.first { (it as Enum<*>).name == "HOME" }
        invoke(activity, "selectPage", mapPage)
        setField(activity, "route", SavedRoute("existing", "Destino", emptyList()))
        setField(activity, "destinationPoint", Point(19.3, -99.1))
        setField(activity, "routeNeedsRecalculation", true)
        setField(activity, "currentOriginReplanInFlight", true)

        invoke(activity, "selectPage", homePage)

        assertTrue(field(activity, "pendingCurrentOriginReplan"))
        assertFalse(field(activity, "currentOriginReplanInFlight"))
        activity.finish()
    }

    @Test fun validRouteReplyPreservesNewerAddStopSelection() {
        val activity = launchActivity()
        val pageType = field<Any>(activity, "page").javaClass
        val mapPage = pageType.enumConstants.first { (it as Enum<*>).name == "MAP" }
        invoke(activity, "selectPage", mapPage)
        val route = SavedRoute("existing", "Destino", emptyList())
        setField(activity, "route", route)
        setField(activity, "destinationPoint", Point(19.3, -99.1))
        setField(activity, "addingStop", true)
        val choiceType = Class.forName("mx.xpulse.rutas.MainActivity\$PlannerRouteChoice")
        val constructor = choiceType.getDeclaredConstructor(
            SavedRoute::class.java, Boolean::class.javaPrimitiveType,
        ).apply { isAccessible = true }
        val choice = constructor.newInstance(route, false)

        invoke(activity, "previewEditedRoutes", listOf(choice))

        assertTrue(field(activity, "addingStop"))
        assertEquals("Elige dónde parar", field<TextView>(activity, "mapStatusMessage").text.toString())
        assertEquals(route.title, field<TextView>(activity, "guidanceTitle").text.toString())
        activity.finish()
    }

    @Test fun pendingReplyPreservesFinalDestinationPickMode() {
        val activity = launchActivity()
        val pageType = field<Any>(activity, "page").javaClass
        val mapPage = pageType.enumConstants.first { (it as Enum<*>).name == "MAP" }
        invoke(activity, "selectPage", mapPage)
        val route = SavedRoute("existing", "Destino", emptyList())
        setField(activity, "route", route)
        setField(activity, "destinationPoint", Point(19.3, -99.1))
        setField(activity, "selectingDestination", true)
        val choiceType = Class.forName("mx.xpulse.rutas.MainActivity\$PlannerRouteChoice")
        val constructor = choiceType.getDeclaredConstructor(
            SavedRoute::class.java, Boolean::class.javaPrimitiveType,
        ).apply { isAccessible = true }
        val choice = constructor.newInstance(route, false)

        invoke(activity, "previewEditedRoutes", listOf(choice))

        assertTrue(field(activity, "selectingDestination"))
        assertEquals("Elige el destino final", field<TextView>(activity, "mapStatusMessage").text.toString())
        activity.finish()
    }

    @Test fun mapStatusDescriptionTracksVisibleRecalculationCopy() {
        val activity = launchActivity()
        val pageType = field<Any>(activity, "page").javaClass
        val mapPage = pageType.enumConstants.first { (it as Enum<*>).name == "MAP" }
        invoke(activity, "selectPage", mapPage)
        setField(activity, "route", SavedRoute("existing", "Destino", emptyList()))
        setField(activity, "routeNeedsRecalculation", true)
        val status = field<TextView>(activity, "mapStatusMessage")
        status.contentDescription = "Elige dónde parar. Plan actualizado."

        invoke(activity, "describe", "Actualizando el recorrido", "El plan anterior no coincide con los cambios.", false)

        assertTrue(status.contentDescription.toString().contains("Actualizando el recorrido"))
        assertFalse(status.contentDescription.toString().contains("Elige dónde parar"))
        activity.finish()
    }

    @Test fun choosingMapOriginSupersedesPendingAddressSearch() {
        val activity = launchActivity()
        val addressSearch = invoke(activity, "beginPlannerEdit") as Long

        invoke(activity, "beginOriginMapPick")

        assertTrue(field(activity, "selectingOrigin"))
        assertFalse(invoke(activity, "isCurrentPlannerEdit", addressSearch) as Boolean)
        activity.finish()
    }

    @Test fun currentLocationChoiceReplansExistingPlanWithItsStops() {
        val activity = launchActivity()
        val route = SavedRoute("existing", "Destino", emptyList())
        val destination = Point(19.3, -99.1)
        val current = Point(19.02, -99.1)
        val stop = Point(19.2, -99.1)
        setField(activity, "route", route)
        setField(activity, "destinationPoint", destination)
        field<MutableList<Point>>(activity, "intermediatePoints").add(stop)
        field<MutableList<String>>(activity, "stopNames").add("Parada")
        var replanned: List<Any>? = null
        val replan: (Point, String, List<Point>, List<String>) -> Unit =
            { target, title, stops, names -> replanned = listOf(target, title, stops, names) }

        invoke(activity, "applyCurrentLocationOrigin", current, replan)

        assertEquals(current, field<Point>(activity, "originPoint"))
        assertFalse(field(activity, "originChosen"))
        assertTrue(field(activity, "routeNeedsRecalculation"))
        assertEquals(listOf(destination, route.title, listOf(stop), listOf("Parada")), replanned)
        activity.finish()
    }

    @Test fun failedRecalculationKeepsOldRouteButDisablesCurrentPlanActions() {
        val activity = launchActivity()
        select(activity, "MAP")
        val route = SavedRoute("existing", "Destino", emptyList())
        setField(activity, "route", route)
        invoke(activity, "refreshActions")
        assertTrue(invoke(activity, "canStart", route) as Boolean)

        invoke(activity, "handlePlannerRecalculationFailure")

        assertTrue(field(activity, "routeNeedsRecalculation"))
        assertEquals(route, field<SavedRoute>(activity, "route"))
        assertFalse(invoke(activity, "canStart", route) as Boolean)
        assertFalse(field<View>(activity, "save").isEnabled)
        assertFalse(field<View>(activity, "favorite").isEnabled)
        assertFalse(field<View>(activity, "navigate").isEnabled)
        assertTrue(field<TextView>(activity, "mapStatusMessage").text.toString().contains("no coincide"))
        activity.finish()
    }

    @Test fun typedDestinationCapturesExistingStopOrderAndNames() {
        val activity = launchActivity()
        val first = Point(19.1, -99.1)
        val second = Point(19.2, -99.1)
        field<MutableList<Point>>(activity, "intermediatePoints").addAll(listOf(first, second))
        field<MutableList<String>>(activity, "stopNames").addAll(listOf("Primera", "Segunda"))

        val snapshot = invoke(activity, "plannerStopsSnapshot") as Pair<*, *>

        assertEquals(listOf(first, second), snapshot.first)
        assertEquals(listOf("Primera", "Segunda"), snapshot.second)
        assertNotNull(snapshot.first)
        activity.finish()
    }

    @Test fun idleExplicitOriginIsIncludedAsAStartWaypoint() {
        val activity = launchActivity()
        val origin = Point(19.03, -99.1)
        setField(activity, "route", null)
        setField(activity, "originPoint", origin)
        setField(activity, "originChosen", true)

        val waypoints = invoke(activity, "plannerWaypoints") as List<*>
        val start = waypoints.first() as JSONObject

        assertEquals("start", start.getString("role"))
        assertEquals(origin.latitude, start.getDouble("lat"), 0.0)
        assertEquals(origin.longitude, start.getDouble("lon"), 0.0)
        activity.finish()
    }

    @Test fun readyRouteSheetCanCollapseAndReopenAccessibly() {
        val activity = launchActivity()
        setField(activity, "route", SavedRoute("existing", "Destino", emptyList()))
        select(activity, "MAP")
        invoke(activity, "refreshActions")
        val sheet = field<View>(activity, "mapInfoSheet")
        val peek = field<View>(activity, "mapSheetPeek")
        assertEquals(View.VISIBLE, sheet.visibility)
        assertEquals(View.GONE, peek.visibility)
        val fold = findByDescription(sheet, "Plegar ficha de ruta")
        assertNotNull(fold)
        assertTrue(fold!!.isClickable)
        assertTrue(fold.minimumHeight >= 48)

        fold.performClick()
        assertEquals(View.GONE, sheet.visibility)
        assertEquals(View.VISIBLE, peek.visibility)
        peek.performClick()
        assertEquals(View.VISIBLE, sheet.visibility)
        assertEquals(View.GONE, peek.visibility)
        activity.finish()
    }

    private fun launchActivity() = Robolectric.buildActivity(MainActivity::class.java)
        .create().start().resume().visible().get()

    private fun select(activity: MainActivity, pageName: String) {
        val pageType = activity.javaClass.declaredClasses.single { it.simpleName == "Page" }
        val page = pageType.enumConstants.first { (it as Enum<*>).name == pageName }
        invoke(activity, "selectPage", page)
    }

    private fun findByDescription(root: View, description: String): View? {
        if (root.contentDescription?.toString() == description) return root
        if (root is ViewGroup) for (index in 0 until root.childCount) {
            findByDescription(root.getChildAt(index), description)?.let { return it }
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
