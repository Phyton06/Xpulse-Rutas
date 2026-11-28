package mx.xpulse.rutas

import mx.xpulse.rutas.navigation.LegStep
import mx.xpulse.rutas.navigation.Point
import org.junit.Assert.*
import org.junit.Test

class PendingStartTest {
    @Test fun aReconnectCanOnlyStartTheStillSelectedItinerary() {
        val a = SavedRoute("A", "Origen", listOf(LegStep(listOf(Point(1.0,1.0)), 10.0, null, "")))
        assertTrue(a.matchesItinerary(a.copy(saved = true)))
        assertFalse(a.matchesItinerary(a.copy(id = "B")))
        assertFalse(a.matchesItinerary(a.copy(steps = emptyList())))
        assertFalse(a.matchesItinerary(null))
    }
}
