package mx.xpulse.rutas

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.view.View.MeasureSpec
import android.widget.FrameLayout
import android.widget.TextView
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
import mx.xpulse.rutas.navigation.Point
import java.util.concurrent.TimeUnit
import android.graphics.Rect

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h640dp-mdpi")
class T22AlertIntegrationTest {
    private val app by lazy { RuntimeEnvironment.getApplication() }
    private val accountPrefs by lazy { app.getSharedPreferences(SupabaseAccount.PREFS, Context.MODE_PRIVATE) }
    private val servicePrefs by lazy { app.getSharedPreferences(DashboardService.PREFS, Context.MODE_PRIVATE) }

    @Before fun prepareSignedInUser() {
        accountPrefs.edit().clear().putString("user_id", "t22-verifier").commit()
        servicePrefs.edit().clear().commit()
    }

    @After fun clearSession() {
        accountPrefs.edit().clear().commit()
        servicePrefs.edit().clear().commit()
    }

    @Test fun offlineNoticePaddingUsesCssPixelsAtDifferentScreenDensities() {
        assertEquals(46, mapInsetTopCss(0, 3f))
        assertEquals(142, mapInsetTopCss(288, 3f))
        assertEquals(142, mapInsetTopCss(96, 1f))
    }

    @Test fun sessionLossUnregistersDefaultNetworkCallbackBeforeRecreation() {
        val activity = launchActivity()
        val connectivity = app.getSystemService(ConnectivityManager::class.java)
        assertEquals(1, shadowOf(connectivity).networkCallbacks.size)

        accountPrefs.edit().remove("user_id").commit()

        assertEquals(0, shadowOf(connectivity).networkCallbacks.size)
        activity.finish()
    }

    @Test fun mapReentryRefreshesNetworkStateChangedWhileHomeWasVisible() {
        val connectivity = app.getSystemService(ConnectivityManager::class.java)
        setNetworkValidated(connectivity, false)
        val activity = launchActivity()
        select(activity, "MAP")
        setNetworkValidated(connectivity, true)
        invoke(activity, "updateMapNetwork")
        assertEquals("Internet disponible", field<TextView>(activity, "mapStatusLabel").text.toString())

        select(activity, "HOME")
        setNetworkValidated(connectivity, false)
        val callback = shadowOf(connectivity).networkCallbacks.single()
        callback.onLost(connectivity.activeNetwork!!)
        select(activity, "MAP")

        assertEquals("Sin Internet", field<TextView>(activity, "mapStatusLabel").text.toString())
        activity.finish()
    }

    @Test fun openingGpsHistoryTraceRefreshesTheOfflineRouteNotice() {
        val connectivity = app.getSystemService(ConnectivityManager::class.java)
        setNetworkValidated(connectivity, false)
        val activity = launchActivity()
        select(activity, "MAP")
        invoke(activity, "updateMapNetwork")
        val notice = field<TextView>(activity, "mapNetworkNotice")
        assertTrue(notice.text.contains("No hay una ruta en pantalla"))
        select(activity, "HOME")
        val trip = Trip("orphan", 1L, 2L, 300, false, listOf(
            TrackSample(Point(19.3, -99.1), 1L),
            TrackSample(Point(19.4, -99.1), 2L),
        ))

        activity.javaClass.getDeclaredMethod("showHistoryDetail", Trip::class.java, SavedRoute::class.java)
            .apply { isAccessible = true }.invoke(activity, trip, null)

        assertTrue(notice.text.contains("ruta que estás viendo permanece visible"))
        activity.finish()
    }

    @Test fun transientNoticeExpiresWithoutCoveringHomeHistoryAction() {
        val activity = launchActivity()
        val home = field<View>(activity, "home")
        val historyAction = findByContentDescription(home, "Historial")
        assertNotNull(historyAction)
        activity.javaClass.getDeclaredMethod("showNotice", String::class.java)
            .apply { isAccessible = true }
            .invoke(activity, "Comprobando el registro de la moto. Espera un momento y vuelve a abrir Cuenta.")
        val banner = field<View>(activity, "notice")
        val frame = field<FrameLayout>(activity, "appFrame")
        frame.measure(
            MeasureSpec.makeMeasureSpec(360, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(640, MeasureSpec.EXACTLY),
        )
        frame.layout(0, 0, 360, 640)
        assertFalse(banner.isClickable)
        assertEquals(View.ACCESSIBILITY_LIVE_REGION_POLITE, banner.accessibilityLiveRegion)
        val bannerBounds = Rect()
        val historyBounds = Rect()
        assertTrue(banner.getGlobalVisibleRect(bannerBounds))
        assertTrue(historyAction!!.getGlobalVisibleRect(historyBounds))
        assertFalse("in-app notice overlaps Historial shortcut", Rect.intersects(bannerBounds, historyBounds))

        shadowOf(Looper.getMainLooper()).idleFor(3_000, TimeUnit.MILLISECONDS)
        assertEquals(null, banner.parent)
        activity.finish()
    }

    private fun launchActivity() = Robolectric.buildActivity(MainActivity::class.java)
        .create().start().resume().visible().get()

    private fun setNetworkValidated(connectivity: ConnectivityManager, validated: Boolean) {
        val capabilities = NetworkCapabilities::class.java.getDeclaredConstructor().apply { isAccessible = true }
            .newInstance()
        val addCapability = NetworkCapabilities::class.java.declaredMethods.first {
            it.name == "addCapability" && it.parameterTypes.contentEquals(arrayOf(Int::class.javaPrimitiveType))
        }.apply { isAccessible = true }
        addCapability.invoke(capabilities, NetworkCapabilities.NET_CAPABILITY_INTERNET)
        if (validated) addCapability.invoke(capabilities, NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        shadowOf(connectivity).setNetworkCapabilities(connectivity.activeNetwork, capabilities)
    }

    private fun select(activity: MainActivity, pageName: String) {
        val pageType = activity.javaClass.declaredClasses.single { it.simpleName == "Page" }
        val page = pageType.enumConstants.first { (it as Enum<*>).name == pageName }
        activity.javaClass.getDeclaredMethod("selectPage", pageType)
            .apply { isAccessible = true }.invoke(activity, page)
    }

    private fun invoke(activity: MainActivity, name: String, vararg arguments: Any?): Any? =
        activity.javaClass.declaredMethods.first {
            it.name == name && it.parameterCount == arguments.size
        }.apply { isAccessible = true }.invoke(activity, *arguments)

    @Suppress("UNCHECKED_CAST")
    private fun <T> field(activity: MainActivity, name: String): T =
        activity.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(activity) as T

    private fun findByContentDescription(root: View, description: String): View? {
        if (root.contentDescription?.toString() == description) return root
        if (root is ViewGroup) for (index in 0 until root.childCount) {
            findByContentDescription(root.getChildAt(index), description)?.let { return it }
        }
        return null
    }
}
