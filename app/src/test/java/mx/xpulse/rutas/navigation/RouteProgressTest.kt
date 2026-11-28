package mx.xpulse.rutas.navigation

import java.time.LocalTime
import mx.xpulse.rutas.protocol.FrameEncoder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RouteProgressTest {
    @Test
    fun advancesToTheNextManeuverAndRejectsAnOffRouteFix() {
        val start = Point(0.0, 0.0)
        val turn = Point(0.0, 0.001)
        val finish = Point(0.001, 0.001)
        val route = RouteProgress(
            listOf(
                LegStep(listOf(start, turn), 15.0, Maneuver.STRAIGHT, ""),
                LegStep(listOf(turn, finish), 15.0, Maneuver.LEFT, "Calle de prueba"),
                LegStep(listOf(finish), 0.0, null, ""),
            ),
        )
        val beforeTurn = route.update(Point(0.0, 0.0008), 5f)!!
        assertEquals(Maneuver.LEFT, beforeTurn.maneuver)
        assertEquals(22, beforeTurn.meters)
        assertEquals(133, beforeTurn.remainingMeters)
        assertNull(route.update(Point(0.005, 0.005), 5f))
        assertNull(route.update(turn, 60f))
        val afterTurn = route.update(Point(0.0003, 0.001), 5f)!!
        assertEquals(1, afterTurn.stepIndex)
        assertEquals(78, afterTurn.meters)
        assertEquals(afterTurn.meters, afterTurn.remainingMeters)
        assertTrue(route.update(finish, 5f)!!.arrived)
    }

    @Test
    fun rejoinsAStreetFartherAheadAfterLeavingTheRoute() {
        val a = Point(0.0, 0.0)
        val b = Point(0.0, 0.001)
        val c = Point(0.001, 0.001)
        val d = Point(0.001, 0.002)
        val route = RouteProgress(listOf(
            LegStep(listOf(a, b), 20.0, Maneuver.STRAIGHT, ""),
            LegStep(listOf(b, c), 20.0, Maneuver.LEFT, ""),
            LegStep(listOf(c, d), 20.0, Maneuver.RIGHT, ""),
            LegStep(listOf(d), 0.0, null, ""),
        ))
        assertEquals(0, route.update(a, 5f)!!.stepIndex)
        assertNull(route.update(Point(0.003, 0.003), 5f))
        assertEquals(2, route.rejoin(Point(0.001, 0.0015), 5f)!!.stepIndex)
        assertTrue(route.update(d, 5f)!!.arrived)
    }

    @Test
    fun rebuildsTheValidatedFrameAndFormatsKilometersAndAfternoonTime() {
        val example = Guidance(0, Maneuver.SLIGHT_LEFT, "", 801, 0, false)
        assertEquals("\n1C00801111A08M000\n", FrameEncoder.encode(example.frame(LocalTime.of(11, 8))!!).text)
        val longDistance = example.copy(meters = 1_234).frame(LocalTime.of(13, 5))!!
        assertEquals("001.2", longDistance.distanceText)
        assertEquals("k", longDistance.distanceMarker)
        assertEquals("01", longDistance.clockHour)
        assertEquals("P", longDistance.clockMarker)
        assertNull(example.copy(maneuver = null).frame(LocalTime.NOON))
    }
}
