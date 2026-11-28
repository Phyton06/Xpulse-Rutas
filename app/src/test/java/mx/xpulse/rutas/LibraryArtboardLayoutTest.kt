package mx.xpulse.rutas

import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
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
@Config(sdk=[35], qualifiers="w390dp-h720dp-mdpi")
class LibraryArtboardLayoutTest {
    private fun <T> field(activity: MainActivity, name: String): T =
        activity.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(activity) as T
    private fun views(root: View): List<View> = listOf(root) +
        (if (root is ViewGroup) (0 until root.childCount).flatMap { views(root.getChildAt(it)) } else emptyList())
    private fun texts(root: View) = views(root).filterIsInstance<TextView>().filter { it.visibility == View.VISIBLE }
    private fun buttons(root: View) = views(root).filterIsInstance<Button>().filter { it.visibility == View.VISIBLE }
    private fun select(activity: MainActivity, page: String) {
        val type = activity.javaClass.declaredClasses.single { it.simpleName == "Page" }
        activity.javaClass.getDeclaredMethod("selectPage", type).apply { isAccessible = true }
            .invoke(activity, type.enumConstants.single { (it as Enum<*>).name == page })
    }
    private fun capture(activity: MainActivity, name: String) {
        val root = field<ViewGroup>(activity, "appFrame")
        root.measure(View.MeasureSpec.makeMeasureSpec(390, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(720, View.MeasureSpec.EXACTLY))
        root.layout(0, 0, 390, 720)
        val bitmap = android.graphics.Bitmap.createBitmap(390, 720, android.graphics.Bitmap.Config.ARGB_8888)
        root.draw(android.graphics.Canvas(bitmap))
        val file = java.io.File("build/reports/puesto-de-mando/$name.png")
        file.parentFile!!.mkdirs()
        file.outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
    }
    private fun activity(): MainActivity {
        val id = "artboard-${java.util.UUID.randomUUID()}"
        val app = RuntimeEnvironment.getApplication()
        app.getSharedPreferences(SupabaseAccount.PREFS, Context.MODE_PRIVATE).edit().putString("user_id", id).commit()
        val lib = RouteLibrary(app, id)
        val route = SavedRoute("plan", "Universidad Tecnológica de la Costa · Carretera Santiago Entronque Internacional",
            listOf(LegStep(listOf(Point(21.8,-105.2), Point(21.9,-105.3)), 300.0, null, "Camino")), true, true)
        lib.save(route)
        lib.record(route, Trip("plan", 1_700_000_000_000L, 1_700_000_480_000L, 1_800, true,
            listOf(TrackSample(Point(21.8,-105.2), 1_700_000_000_000L), TrackSample(Point(21.81,-105.21),1_700_000_480_000L))))
        lib.record(route, Trip("missing-plan", 1_699_999_000_000L, 1_699_999_360_000L, 2_500, false))
        return Robolectric.buildActivity(MainActivity::class.java).setup().get()
    }

    @Test fun savedAndFrequentLeadWithRealMapThenReadablePlanAndTwoActions() {
        val a = activity()
        try {
            for (page in listOf("SAVED", "FAVORITES")) {
                select(a, page)
                val list = field<ScrollView>(a, "libraryPage").getChildAt(0) as LinearLayout
                val card = list.getChildAt(2) as LinearLayout
                assertTrue("real map must lead card in $page", views(card.getChildAt(0)).any { it is RouteMapThumbnail })
                assertTrue("title remains readable without full stored address dominating screen",
                    texts(card).first { it.text.toString().contains("Universidad") }.maxLines <= 2)
                assertTrue(buttons(card).any { it.text.toString() == "Ver plan" })
                assertTrue(buttons(card).any { it.text.toString() == "Planear" })
                assertEquals("stored title must not be rewritten", "Universidad Tecnológica de la Costa · Carretera Santiago Entronque Internacional",
                    field<RouteLibrary>(a, "library").route("plan")!!.title)
                capture(a, "library-${page.lowercase()}")
            }
        } finally { a.finish() }
    }

    @Test fun historyUsesCompactMixedProvenanceRowsAndRetainsReadOnlyDetailAccess() {
        val a = activity()
        try {
            select(a, "HISTORY")
            val list = field<ScrollView>(a, "libraryPage").getChildAt(0) as LinearLayout
            val labels = texts(list).map { it.text.toString() }
            assertTrue(labels.any { it.contains("RECORRIDO GPS REGISTRADO") })
            assertTrue(labels.any { it.contains("REGISTRO SIN MAPA DISPONIBLE") })
            assertFalse("calculation belongs to the detail, not a second giant list button", labels.contains("Ver datos y cálculo"))
            val entry = list.getChildAt(3) as LinearLayout
            assertEquals("history entries use compact vertical map/list rhythm, not timeline rail", LinearLayout.VERTICAL, entry.orientation)
            val titleRow = entry.getChildAt(2) as LinearLayout
            assertTrue("detail action belongs beside the route title", buttons(titleRow).any { it.text.toString().startsWith("Ver recorrido") })
            assertFalse("no extra full-width action row", (0 until entry.childCount).any { entry.getChildAt(it) is Button })
            capture(a, "library-history-populated")
            val detail = buttons(entry).first { it.text.toString().startsWith("Ver recorrido") }
            detail.performClick()
            assertNotNull(field<Trip?>(a, "historyTrip"))
            assertTrue(buttons(field(a,"mapInfoSheet")).any { it.text.toString() == "Cómo se calculó" })
        } finally { a.finish() }
    }

    @Test fun routeWithEmptyStoredTitleUsesGenericFallbackWithoutInventingAPlace() {
        val a = activity()
        try {
            field<RouteLibrary>(a,"library").save(SavedRoute("untitled", "", listOf(
                LegStep(listOf(Point(21.8,-105.2), Point(21.9,-105.3)), 300.0, null, "Camino")), true))
            select(a,"SAVED")
            val list = field<ScrollView>(a,"libraryPage")
            assertTrue(texts(list).any { it.text.toString() == "Plan guardado" })
        } finally { a.finish() }
    }

    @Test fun recordedDetailShowsMapAboveVerticalRealMetricsAndNoEditActions() {
        val a = activity()
        try {
            val trip = field<RouteLibrary>(a,"library").history().first { it.routeId == "plan" }
            a.javaClass.getDeclaredMethod("showHistoryDetail", Trip::class.java, SavedRoute::class.java)
                .apply { isAccessible = true }.invoke(a, trip, field<RouteLibrary>(a,"library").route("plan"))
            val metrics = field<LinearLayout>(a,"mapMetrics")
            assertEquals(LinearLayout.VERTICAL, metrics.orientation)
            val labels = texts(metrics).map { it.text.toString() }
            assertTrue(labels.contains("Distancia registrada"))
            assertTrue(labels.contains("Tiempo total"))
            assertTrue(labels.contains("Combustible estimado"))
            assertTrue(labels.any { it.contains("1.8 km") })
            assertTrue("linked trip retains the real route name", field<TextView>(a,"guidanceDetail").text.toString().contains("Universidad Tecnológica de la Costa"))
            assertEquals(View.VISIBLE, field<View>(a,"mapViewport").visibility)
            assertEquals(View.GONE, field<View>(a,"navigate").visibility)
            assertEquals(View.GONE, field<View>(a,"save").visibility)
            capture(a, "library-history-detail")
        } finally { a.finish() }
    }
}
