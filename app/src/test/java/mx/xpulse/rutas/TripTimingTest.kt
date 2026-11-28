package mx.xpulse.rutas

import mx.xpulse.rutas.navigation.Point
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TripTimingTest {
    @Test fun restoredCoordinatesAloneAreNotEvidenceOfAStop() {
        val a = Point(20.0, -105.0)
        val b = Point(20.005, -105.0)
        val trip = Trip("ride", 1000, 361000, 600, true,
            listOf(TrackSample(a, 0), TrackSample(a, 0), TrackSample(b, 0)))
        assertEquals(listOf(a, a, b), trip.track)
        assertFalse(trip.hasSampleTimes)
        assertTrue(trip.stopMarkers.isEmpty())
        assertEquals(6.0, trip.averageKmh, 0.001)
        val measured = trip.copy(samples = listOf(TrackSample(a, 1000), TrackSample(a, 181000), TrackSample(b, 361000)))
        assertTrue(measured.hasSampleTimes)
        assertEquals(listOf(a to 180000L), measured.stopMarkers)
        assertEquals(12.0, measured.averageKmh, 0.001)
    }
}
