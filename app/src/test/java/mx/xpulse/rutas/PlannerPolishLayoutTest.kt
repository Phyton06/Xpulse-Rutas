package mx.xpulse.rutas

import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import mx.xpulse.rutas.navigation.LegStep
import mx.xpulse.rutas.navigation.Point
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w390dp-h780dp-mdpi")
class PlannerPolishLayoutTest {
    private fun activity(): MainActivity {
        RuntimeEnvironment.getApplication().getSharedPreferences(SupabaseAccount.PREFS, Context.MODE_PRIVATE)
            .edit().putString("user_id", "planner-polish").commit()
        return Robolectric.buildActivity(MainActivity::class.java).setup().get().also {
            call(it, "openPlanner")
        }
    }

    private fun field(activity: MainActivity, name: String): Any =
        activity.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(activity)
    private fun call(activity: MainActivity, name: String) =
        activity.javaClass.getDeclaredMethod(name).apply { isAccessible = true }.invoke(activity)
    private fun route(activity: MainActivity) {
        val points = listOf(Point(19.4, -99.1), Point(19.42, -99.12))
        activity.javaClass.getDeclaredField("route").apply { isAccessible = true }.set(activity,
            SavedRoute("polish", "Destino real", listOf(LegStep(points, 300.0, null, "Calle", "Tramo"))))
        call(activity, "refreshActions")
    }

    @Test fun mapChoiceIsAnAccessibleHintBetweenOriginAndDestinationNotAResultPill() {
        val activity = activity()
        try {
            val top = field(activity, "mapTopControls") as LinearLayout
            val origin = field(activity, "mapOriginCard") as View
            val hint = field(activity, "pickMapRow") as View
            val destination = field(activity, "routeSearchLine") as View
            val results = field(activity, "searchResultsScroll") as View
            assertFalse("the instruction should not look like a button", hint is Button)
            assertEquals("Busca tu destino o elige en el mapa", (hint as TextView).text.toString())
            assertTrue(hint.isClickable)
            assertEquals("Elegir destino en el mapa", hint.contentDescription)
            assertTrue(top.indexOfChild(origin) < top.indexOfChild(hint))
            assertTrue(top.indexOfChild(hint) < top.indexOfChild(destination))
            assertTrue(top.indexOfChild(destination) < top.indexOfChild(results))
        } finally { activity.finish() }
    }

    @Test fun editRouteIsAVisibleSecondaryButtonInOverview() {
        val activity = activity()
        try {
            route(activity)
            val edit = field(activity, "toggleMap") as Button
            assertEquals(View.VISIBLE, edit.visibility)
            assertEquals("Editar recorrido", edit.text.toString())
            assertTrue(edit.isClickable)
            assertTrue(edit.minimumHeight >= 48)
            val fill = edit.background as? GradientDrawable
            assertNotNull("edit needs a distinct button surface", fill)
            assertNotEquals("must contrast against the graphite sheet", 0xff2b2a2d.toInt(), fill!!.color!!.defaultColor)
            assertTrue((edit.layoutParams as LinearLayout.LayoutParams).topMargin >= 8)
        } finally { activity.finish() }
    }

    @Test fun comparisonActionsHaveSpacingAndNavigationHasASeparateArrow() {
        val activity = activity()
        try {
            route(activity)
            (field(activity, "compareButton") as Button).performClick()
            val screen = field(activity, "mapPage") as ViewGroup
            screen.measure(View.MeasureSpec.makeMeasureSpec(390, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(720, View.MeasureSpec.EXACTLY))
            screen.layout(0, 0, 390, 720)
            val nav = field(activity, "navigate") as Button
            assertEquals("Iniciar navegación", nav.text.toString())
            assertTrue(nav.minimumHeight <= 48)
            val arrow = field(activity, "navArrow") as TextView
            assertEquals(View.VISIBLE, arrow.visibility)
            assertEquals("➜", arrow.text.toString())
            assertEquals(View.IMPORTANT_FOR_ACCESSIBILITY_NO, arrow.importantForAccessibility)
            val first = field(activity, "startActions") as LinearLayout
            val second = field(activity, "planActions") as LinearLayout
            assertTrue("rows need vertical separation", second.top - first.bottom >= 8)
            val save = field(activity, "save") as View
            val favorite = field(activity, "favorite") as View
            assertTrue("save and frequent need separate hit targets", favorite.left - save.right >= 8)
        } finally { activity.finish() }
    }
}
