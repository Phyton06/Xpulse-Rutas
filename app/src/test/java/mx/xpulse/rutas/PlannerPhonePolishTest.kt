package mx.xpulse.rutas

import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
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
class PlannerPhonePolishTest {
    private fun activity(): MainActivity {
        RuntimeEnvironment.getApplication().getSharedPreferences(SupabaseAccount.PREFS, Context.MODE_PRIVATE)
            .edit().putString("user_id", "phone-polish").commit()
        return Robolectric.buildActivity(MainActivity::class.java).setup().get().also {
            it.javaClass.getDeclaredMethod("openPlanner").apply { isAccessible = true }.invoke(it)
        }
    }
    private fun <T> field(activity: MainActivity, name: String): T =
        activity.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(activity) as T

    @Test fun idleOnlyHasTheHintBetweenOriginAndDestinationButRealFeedbackStillAppears() {
        val activity = activity()
        try {
            val hint = field<TextView>(activity, "pickMapRow")
            val message = field<TextView>(activity, "mapStatusMessage")
            assertEquals("Busca tu destino o elige en el mapa", hint.text.toString())
            assertEquals("the lower duplicate must not look like an action", View.GONE, message.visibility)
            activity.javaClass.getDeclaredMethod("describe", String::class.java, String::class.java, Boolean::class.javaPrimitiveType)
                .apply { isAccessible = true }.invoke(activity, "Sin resultados", "Prueba otra dirección.", false)
            assertEquals(View.VISIBLE, message.visibility)
            assertEquals("Sin resultados · Prueba otra dirección.", message.text.toString())
        } finally { activity.finish() }
    }

    @Test fun firstThreeSearchCardsAreFullyVisibleBeforeTheFourthCanScrollWithIme() {
        val activity = activity()
        try {
            val places = (1..5).map { n ->
                RouteService.Place("Universidad $n · Carretera Santiago Entronque Internacional Num. 15",
                    Point(21.8, -105.2), "Universidad $n", "Carretera Santiago Entronque Internacional Num. 15")
            }
            activity.javaClass.getDeclaredMethod("renderSearchResults", List::class.java)
                .apply { isAccessible = true }.invoke(activity, places)
            val root = field<ViewGroup>(activity, "appFrame")
            root.dispatchApplyWindowInsets(android.view.WindowInsets.Builder()
                .setInsets(android.view.WindowInsets.Type.systemBars(), android.graphics.Insets.of(0, 24, 0, 0))
                .setInsets(android.view.WindowInsets.Type.ime(), android.graphics.Insets.of(0, 0, 0, 310)).build())
            val page = field<ViewGroup>(activity, "mapPage")
            page.measure(View.MeasureSpec.makeMeasureSpec(390, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(500, View.MeasureSpec.EXACTLY))
            page.layout(0, 0, 390, 500)
            val cards = field<LinearLayout>(activity, "searchResults")
            assertEquals("all real provider candidates must remain reachable", 5, cards.childCount)
            val scroll = field<ScrollView>(activity, "searchResultsScroll")
            val outer = field<ScrollView>(activity, "mapTopScroll")
            val rect = android.graphics.Rect()
            assertTrue("third card must be fully visible without scrolling", cards.getChildAt(2).getLocalVisibleRect(rect) &&
                rect.height() >= cards.getChildAt(2).height - 1)
            assertFalse("fourth card starts off-screen", cards.getChildAt(3).getLocalVisibleRect(rect))
            assertTrue("later cards can be scrolled to", scroll.canScrollVertically(1))
            scroll.scrollTo(0, cards.height)
            assertTrue("fifth real result can be displayed", cards.getChildAt(4).getLocalVisibleRect(rect))
            scroll.scrollTo(0, 0)
            assertTrue("outer controls cannot clip the third card", outer.height >= scroll.bottom)
            val map = field<View>(activity, "mapViewport")
            assertTrue("map cannot cover a suggestion", map.top >= outer.bottom)
            val screenshot = android.graphics.Bitmap.createBitmap(390, 500, android.graphics.Bitmap.Config.ARGB_8888)
            page.draw(android.graphics.Canvas(screenshot))
            val preview = java.io.File("build/reports/puesto-de-mando/search-three-cards.png")
            preview.parentFile!!.mkdirs()
            preview.outputStream().use { screenshot.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
            screenshot.recycle()
        } finally { activity.finish() }
    }

    @Test @Config(qualifiers = "w360dp-h600dp-mdpi")
    fun shortViewportAllowsTouchScrollingInsideSuggestionsAfterOuterControlsScroll() {
        val activity = activity()
        try {
            val places = (1..8).map { n ->
                RouteService.Place("Lugar $n · Avenida Norte", Point(21.8, -105.2), "Lugar $n", "Avenida Norte")
            }
            activity.javaClass.getDeclaredMethod("renderSearchResults", List::class.java)
                .apply { isAccessible = true }.invoke(activity, places)
            val root = field<ViewGroup>(activity, "appFrame")
            root.dispatchApplyWindowInsets(android.view.WindowInsets.Builder()
                .setInsets(android.view.WindowInsets.Type.systemBars(), android.graphics.Insets.of(0, 24, 0, 0))
                .setInsets(android.view.WindowInsets.Type.ime(), android.graphics.Insets.of(0, 0, 0, 326)).build())
            val page = field<ViewGroup>(activity, "mapPage")
            page.measure(View.MeasureSpec.makeMeasureSpec(360, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(250, View.MeasureSpec.EXACTLY))
            page.layout(0, 0, 360, 250)
            val outer = field<ScrollView>(activity, "mapTopScroll")
            val inner = field<ScrollView>(activity, "searchResultsScroll")
            val cards = field<LinearLayout>(activity, "searchResults")
            outer.scrollTo(0, outer.getChildAt(0).height)
            assertTrue("a clipped card must remain reachable", inner.canScrollVertically(1))
            val visible = android.graphics.Rect()
            assertTrue(inner.getGlobalVisibleRect(visible))
            val x = visible.centerX().toFloat()
            val y = visible.centerY().toFloat()
            val down = android.os.SystemClock.uptimeMillis()
            fun touch(action: Int, offset: Float, time: Long) {
                val event = android.view.MotionEvent.obtain(down, time, action, x, y + offset, 0)
                page.dispatchTouchEvent(event)
                event.recycle()
            }
            touch(android.view.MotionEvent.ACTION_DOWN, 0f, down)
            touch(android.view.MotionEvent.ACTION_MOVE, -28f, down + 16)
            touch(android.view.MotionEvent.ACTION_MOVE, -66f, down + 32)
            touch(android.view.MotionEvent.ACTION_UP, -66f, down + 48)
            assertTrue("inner result list must respond to a finger swipe even when outer list is at its limit; scroll=${inner.scrollY}", inner.scrollY > 0)
            inner.scrollTo(0, cards.height)
            assertTrue("last card remains accessible", cards.getChildAt(7).getLocalVisibleRect(visible))
        } finally { activity.finish() }
    }

    @Test fun fourNearbyCategoriesUseBrandIconsAndRetainAccessibleActions() {
        val activity = activity()
        try {
            val row = field<LinearLayout>(activity, "nearby")
            val expected = listOf("Gasolineras", "Restaurantes", "Farmacias", "Cajeros")
            val icons = listOf(R.drawable.ic_poi_fuel, R.drawable.ic_poi_food,
                R.drawable.ic_poi_pharmacy, R.drawable.ic_poi_atm)
            assertEquals(4, row.childCount)
            row.children().forEachIndexed { index, control ->
                assertEquals(expected[index], control.contentDescription)
                assertTrue(control.isClickable && control.isFocusable)
                val glyph = (control as ViewGroup).getChildAt(0) as ImageView
                assertEquals(icons[index], glyph.tag)
                assertTrue("category still has a visible label", (control.getChildAt(1) as TextView).text.isNotBlank())
            }
        } finally { activity.finish() }
    }

    private fun ViewGroup.children() = (0 until childCount).map(::getChildAt)
}
