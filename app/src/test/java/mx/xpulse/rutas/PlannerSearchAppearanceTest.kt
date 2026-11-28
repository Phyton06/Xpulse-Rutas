package mx.xpulse.rutas

import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import mx.xpulse.rutas.navigation.Point
import mx.xpulse.rutas.navigation.RouteService
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w390dp-h780dp-mdpi")
class PlannerSearchAppearanceTest {
    private fun activity(): MainActivity {
        RuntimeEnvironment.getApplication().getSharedPreferences(SupabaseAccount.PREFS, Context.MODE_PRIVATE)
            .edit().putString("user_id", "search-appearance").commit()
        return Robolectric.buildActivity(MainActivity::class.java).setup().get().also {
            it.javaClass.getDeclaredMethod("openPlanner").apply { isAccessible = true }.invoke(it)
        }
    }

    private fun <T> field(activity: MainActivity, name: String): T =
        activity.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(activity) as T

    private fun texts(root: View): List<TextView> =
        (if (root is TextView) listOf(root) else emptyList()) +
            (if (root is ViewGroup) (0 until root.childCount).flatMap { texts(root.getChildAt(it)) } else emptyList())

    @Test fun suggestionsSeparateTheRealPlaceNameFromItsAddressInDistinctCards() {
        val activity = activity()
        val suggestions = listOf(
            RouteService.Place("Universidad Tecnológica de la Costa · Carretera Santiago Entronque Internacional Num. 15", Point(21.8, -105.2),
                "Universidad Tecnológica de la Costa", "Carretera Santiago Entronque Internacional Num. 15"),
            RouteService.Place("Calle Universidad · 63552 Santiago Ixcuintla", Point(21.8, -105.3),
                "Calle Universidad", "63552 Santiago Ixcuintla"),
        )
        activity.javaClass.getDeclaredMethod("renderSearchResults", List::class.java).apply { isAccessible = true }
            .invoke(activity, suggestions)
        val results = field<LinearLayout>(activity, "searchResults")
        assertEquals(View.VISIBLE, results.visibility)
        assertEquals(2, results.childCount)
        assertTrue("each result has its own card", results.getChildAt(0).background is GradientDrawable)
        assertTrue("cards are separated", (results.getChildAt(1).layoutParams as LinearLayout.LayoutParams).topMargin > 0)
        val first = texts(results.getChildAt(0))
        assertEquals("Universidad Tecnológica de la Costa", first[0].text.toString())
        assertEquals("Carretera Santiago Entronque Internacional Num. 15", first[1].text.toString())
        assertTrue(first[0].textSize > first[1].textSize)
        assertTrue(first[0].textSize >= 17f * activity.resources.displayMetrics.scaledDensity)
        assertEquals("Calle Universidad", texts(results.getChildAt(1))[0].text.toString())
        results.measure(View.MeasureSpec.makeMeasureSpec(390, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(720, View.MeasureSpec.AT_MOST))
        results.layout(0, 0, 390, results.measuredHeight)
        val bitmap = android.graphics.Bitmap.createBitmap(390, results.height, android.graphics.Bitmap.Config.ARGB_8888)
        results.draw(android.graphics.Canvas(bitmap))
        val preview = java.io.File("build/reports/puesto-de-mando/search-results.png")
        preview.parentFile!!.mkdirs()
        preview.outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
        activity.finish()
    }

    @Test fun providerPropertiesKeepNameAndAddressSeparateWithoutChangingTheRouteLabel() {
        val feature = org.json.JSONObject("""{"properties":{"name":"Universidad Tecnológica de la Costa","street":"Carretera Santiago Entronque Internacional","housenumber":"15","postcode":"63300","city":"Puerta Azul"},"geometry":{"coordinates":[-105.2,21.8]}}""")
        val placeMethod = RouteService.javaClass.getDeclaredMethod("place", org.json.JSONObject::class.java)
            .apply { isAccessible = true }
        val place = placeMethod.invoke(RouteService, feature) as RouteService.Place
        assertEquals("Universidad Tecnológica de la Costa", place.displayName)
        assertEquals("Carretera Santiago Entronque Internacional 15 63300 Puerta Azul", place.displayAddress)
        assertEquals("${place.displayName} · ${place.displayAddress}", place.label)
    }

    @Test fun missingPhotonPropertiesDoNotInventAnAddressFromPlaceNames() {
        val parse = RouteService.javaClass.getDeclaredMethod("place", org.json.JSONObject::class.java)
            .apply { isAccessible = true }
        val cases = listOf(
            """{"name":"Café Norte · Sucursal Centro"}""" to "Café Norte · Sucursal Centro",
            """{"street":"Avenida Norte · Local 2"}""" to "Avenida Norte · Local 2",
            """{}""" to "Lugar seleccionado",
        )
        for ((properties, expected) in cases) {
            val feature = org.json.JSONObject("""{"properties":$properties,"geometry":{"coordinates":[-105.2,21.8]}}""")
            val place = parse.invoke(RouteService, feature) as RouteService.Place
            assertEquals(expected, place.label)
            assertEquals(Point(21.8, -105.2), place.point)
            assertEquals(expected, place.displayName)
            assertNull(place.displayAddress)
        }
    }

    @Test @Config(qualifiers = "w390dp-h600dp-mdpi")
    fun fourCardsRemainScrollableAndMapActionVisibleWithKeyboard() {
        val activity = activity()
        try {
            val results = (1..4).map { index ->
                RouteService.Place("Lugar $index · Avenida Norte", Point(21.8, -105.2), "Lugar $index", "Avenida Norte")
            }
            activity.javaClass.getDeclaredMethod("renderSearchResults", List::class.java)
                .apply { isAccessible = true }.invoke(activity, results)
            val root = field<ViewGroup>(activity, "appFrame")
            val ime = android.view.WindowInsets.Builder()
                .setInsets(android.view.WindowInsets.Type.systemBars(), android.graphics.Insets.of(0, 24, 0, 0))
                .setInsets(android.view.WindowInsets.Type.ime(), android.graphics.Insets.of(0, 0, 0, 326))
                .build()
            root.dispatchApplyWindowInsets(ime)
            val screen = field<ViewGroup>(activity, "mapPage")
            screen.measure(View.MeasureSpec.makeMeasureSpec(390, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(250, View.MeasureSpec.EXACTLY))
            screen.layout(0, 0, 390, 250)
            val scroll = field<android.widget.ScrollView>(activity, "searchResultsScroll")
            val topScroll = field<android.widget.ScrollView>(activity, "mapTopScroll")
            assertTrue("top controls respect reduced viewport", topScroll.height <= 250)
            val cards = field<LinearLayout>(activity, "searchResults")
            assertEquals(4, cards.childCount)
            val threeCardHeight = (0..2).sumOf { index ->
                val card = cards.getChildAt(index)
                card.height + (card.layoutParams as LinearLayout.LayoutParams).topMargin
            }
            assertTrue("results stop at three cards before scrolling", scroll.height <= threeCardHeight)
            assertTrue("later results can be reached by scrolling", scroll.canScrollVertically(1))
            val visible = android.graphics.Rect()
            val hint = field<View>(activity, "pickMapRow")
            val destination = field<View>(activity, "routeSearchLine")
            assertTrue("hint appears before searching", hint.getLocalVisibleRect(visible))
            assertTrue("hint is not clipped on entry", visible.height() >= hint.height - 1)
            assertTrue("hint cannot overlap results", hint.bottom <= destination.top && destination.bottom <= scroll.top)
            scroll.scrollTo(0, cards.height)
            val controls = field<LinearLayout>(activity, "mapTopControls")
            topScroll.scrollTo(0, controls.height)
            assertTrue("fourth card can be displayed", cards.getChildAt(3).getLocalVisibleRect(visible))
            assertTrue("fourth card clipped: ${visible.height()}/${cards.getChildAt(3).height}; outer ${topScroll.scrollY}/${controls.height}-${topScroll.height}; inner ${scroll.scrollY}",
                visible.height() >= cards.getChildAt(3).height - 1)
        } finally { activity.finish() }
    }

    @Test fun mapPickHintRemainsAccessibleAndSearchingMessageIsAProcessNotAResult() {
        val activity = activity()
        val pick = field<TextView>(activity, "pickMapRow")
        val status = field<TextView>(activity, "mapStatusMessage")
        assertTrue(pick.textSize >= 14f * activity.resources.displayMetrics.scaledDensity)
        assertFalse(pick is android.widget.Button)
        assertTrue(pick.isClickable)
        assertEquals("Elegir destino en el mapa", pick.contentDescription)
        assertTrue(status.textSize >= 14f * activity.resources.displayMetrics.scaledDensity)
        assertNotNull("progress should have its own status surface", status.background)
        assertEquals(View.ACCESSIBILITY_LIVE_REGION_POLITE, status.accessibilityLiveRegion)
        activity.finish()
    }
}
