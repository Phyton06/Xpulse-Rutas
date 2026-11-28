package mx.xpulse.rutas

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MapNetworkPresentationTest {
    @Test fun validatedInternetDoesNotPromiseThatTheBasemapTilesLoaded() {
        val presentation = mapNetworkPresentation(validatedInternet = true, routeVisible = true)
        assertEquals("Internet disponible", presentation.title)
        assertTrue(presentation.detail.contains("cartografía"))
        assertFalse(presentation.detail.contains("mapa base disponible"))
        assertTrue(presentation.detail.contains("ruta"))
    }

    @Test fun offlineRouteRemainsDistinctFromBasemapAndGpsState() {
        val presentation = mapNetworkPresentation(validatedInternet = false, routeVisible = true)
        assertEquals("Sin Internet", presentation.title)
        assertTrue(presentation.detail.contains("ruta que estás viendo permanece visible"))
        assertTrue(presentation.detail.contains("mapa base en línea no está disponible"))
        assertTrue(presentation.detail.contains("señal GPS se indica por separado"))
    }

    @Test fun offlineWithoutRouteDoesNotClaimAPlanIsAlreadySaved() {
        val presentation = mapNetworkPresentation(validatedInternet = false, routeVisible = false)
        assertEquals("Sin Internet", presentation.title)
        assertFalse(presentation.detail.contains("plan guardado"))
        assertTrue(presentation.detail.contains("mapa base en línea no está disponible"))
        assertTrue(presentation.detail.contains("señal GPS se indica por separado"))
    }
}
