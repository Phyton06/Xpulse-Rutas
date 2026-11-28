package mx.xpulse.rutas

import android.content.Context
import android.graphics.Color
import android.graphics.Rect
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.widget.ImageView
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "mdpi")
class GarageLayoutTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private fun View.display(height: Int) {
        measure(View.MeasureSpec.makeMeasureSpec(400, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
        layout(0,0,400,height)
    }
    private fun View.descendants(): Sequence<View> = sequence {
        yield(this@descendants)
        if (this@descendants is ViewGroup) for (i in 0 until childCount) yieldAll(getChildAt(i).descendants())
    }
    private fun ViewGroup.bounds(view: View) = Rect(0,0,view.width,view.height).also { offsetDescendantRectToMyCoords(view,it) }
    @Test fun signedInGarageShowsVehicleAndPlannerWithoutScrollingPastTheHeader() {
        var plans = 0
        val home = HomeMenu(context, { plans++ }, {}, {}, {}, {}, {})
        home.display(860)
        val bike = home.descendants().first { it.contentDescription == "Motocicleta XPulse 200 4V" }
        val cta = home.descendants().filterIsInstance<TextView>().first { it.text == "¿A dónde vamos?" }
        assertTrue("motorcycle: ${home.bounds(bike)}",home.bounds(bike).let { it.top in 80..350 && it.height() in 250..520 })
        assertTrue("primary action: ${home.bounds(cta)}",home.bounds(cta).let { it.top >= home.bounds(bike).bottom && it.top < home.height })
        val history = home.descendants().filterIsInstance<TextView>().first { it.text == "Historial" }
        assertTrue("home content should use the phone viewport: ${home.getChildAt(0).height}dp in ${home.height}dp; CTA=${home.bounds(cta)}; motorcycle=${home.bounds(bike)}; history=${home.bounds(history)}",
            home.bounds(cta).bottom < home.height && home.bounds(history).bottom < home.height)
        generateSequence(cta as View?) { it.parent as? View }.first { it.isClickable }.performClick()
        assertEquals(1,plans)
        home.display(640)
        assertFalse("short-phone garage remains compact enough to see its primary action",home.canScrollVertically(1))
        assertTrue(home.bounds(cta).bottom < 640)
        assertTrue(home.bounds(bike).height() >= 150)
    }
    @Test fun homeShortcutsUseAlignedRedAccentsAndKeepAllDestinationCallbacks() {
        val calls = mutableListOf<String>()
        val home = HomeMenu(context, {}, { calls += "saved" }, { calls += "frequent" },
            { calls += "history" }, {}, {})
        home.display(860)
        val labels = listOf("Guardadas", "Frecuentes", "Historial").map { value ->
            home.descendants().filterIsInstance<TextView>().first { it.text == value }
        }
        val columns = labels.map { it.parent as ViewGroup }
        val icons = columns.map { it.getChildAt(0) as ImageView }
        val centers = icons.map { home.bounds(it).centerX() }
        assertTrue("three shortcut centers are evenly spaced: $centers",
            centers.zipWithNext().all { (left,right) -> kotlin.math.abs((right-left) - (centers.last()-centers.first())/2) <= 2 })
        assertTrue("each shortcut caption is centered under its icon", labels.zip(icons).all { (label,icon) ->
            kotlin.math.abs(home.bounds(label).centerX() - home.bounds(icon).centerX()) <= 2
        })
        assertTrue("shortcut disks use the crisp XPulse red accent",icons.all {
            (it.background as GradientDrawable).color?.defaultColor == Color.rgb(255,76,68)
        })
        listOf("saved", "frequent", "history").zip(columns).forEach { (key,column) ->
            column.performClick()
            assertEquals(key,calls.last())
        }
    }

    @Test fun googleEntryFillsTheViewportAndRespectsShortScreens() {
        val login = LoginScreen(context) {}
        login.display(860)
        val logo = login.descendants().first { it.contentDescription == "XPulse Rutas" }
        val button = login.descendants().filterIsInstance<TextView>().first { it.text == "Continuar con Google" }
        assertTrue("logo must anchor at top: ${login.bounds(logo)}",login.bounds(logo).top in 1..80)
        assertTrue("Google stays below the visual and copy: ${login.bounds(button)}",login.bounds(button).top >= login.bounds(logo).bottom)
        val bike = login.descendants().first { it.contentDescription == "Motocicleta XPulse 200 4V" }
        val copy = login.descendants().filterIsInstance<TextView>().first { it.text.toString().startsWith("Inicia sesión") }
        assertTrue("motorcycle uses former spacer: ${login.bounds(bike)}",login.bounds(bike).height() >= 190)
        assertTrue("motorcycle separates brand from copy",login.bounds(bike).bottom <= login.bounds(copy).top)
        assertEquals(Color.BLACK,(login.background as ColorDrawable).color)
        val brand = (logo as android.widget.ImageView).drawable as BitmapDrawable
        val bitmap = brand.bitmap
        assertTrue("official bright-red symbol remains in the brand asset",(0 until bitmap.height).any { y ->
            (0 until bitmap.width).any { x -> val pixel=bitmap.getPixel(x,y); Color.red(pixel)>240 && Color.green(pixel)<100 && Color.blue(pixel)<110 }
        })
        val logoEnd = login.bounds(logo).bottom
        val copyStart = login.bounds(copy).top
        assertTrue("the motorcycle artwork uses the former spacer: ${login.bounds(bike)}",login.bounds(bike).top >= logoEnd && copyStart-login.bounds(bike).bottom < 160)
        login.display(340)
        assertTrue(login.canScrollVertically(1))
        login.scrollTo(0,Int.MAX_VALUE)
        assertTrue(login.bounds(button).bottom - login.scrollY <= 340)
    }
}
