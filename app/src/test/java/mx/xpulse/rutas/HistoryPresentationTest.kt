package mx.xpulse.rutas

import mx.xpulse.rutas.navigation.LegStep
import mx.xpulse.rutas.navigation.Point
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HistoryPresentationTest {
    @Test fun gpsRecordSurvivesMissingRouteAndKeepsTripMetricsAsItsSource() {
        val trip = Trip("missing-route", 1_000L, 601_000L, 4_567, false, listOf(
            TrackSample(Point(20.0, -105.0), 1_000L),
            TrackSample(Point(20.01, -105.01), 601_000L),
        ))
        val summary = historyPresentation(trip, route = null)
        assertEquals("Recorrido registrado", summary.title)
        assertEquals("RECORRIDO GPS REGISTRADO", summary.provenance)
        assertTrue(summary.hasRecordedTrace)
        assertFalse(summary.hasPlannedGeometry)
        assertEquals(4_567, summary.distanceMeters)
        assertEquals(600_000L, summary.durationMillis)
        assertEquals(trip.estimatedFuelLiters, summary.estimatedFuelLiters, 0.0)
        assertEquals("Finalizado", summary.outcome)
    }

    @Test fun gpsTraceAndFallbackPlanRemainDistinctWhenBothOrNeitherExist() {
        val trip = Trip("plan", 1_000L, 301_000L, 2_000, true, emptyList())
        val route = SavedRoute("plan", "Sierra", listOf(
            LegStep(listOf(Point(20.0, -105.0), Point(20.01, -105.01)), 300.0, null, "Camino")
        ))
        val planned = historyPresentation(trip, route)
        assertEquals("Sierra", planned.title)
        assertEquals("RECORRIDO REGISTRADO · SIN TRAZA GPS · PLAN DISPONIBLE", planned.provenance)
        assertFalse(planned.hasRecordedTrace)
        assertTrue(planned.hasPlannedGeometry)

        val noMap = historyPresentation(trip.copy(routeId = "orphan"), null)
        assertEquals("Registro sin ruta disponible", noMap.title)
        assertEquals("REGISTRO SIN MAPA DISPONIBLE", noMap.provenance)
        assertFalse(noMap.hasRecordedTrace)
        assertFalse(noMap.hasPlannedGeometry)
    }
}
