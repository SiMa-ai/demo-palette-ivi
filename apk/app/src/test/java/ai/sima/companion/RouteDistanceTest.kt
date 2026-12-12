package ai.sima.companion

import kotlin.math.roundToInt
import org.junit.Assert.*
import org.junit.Test

class RouteDistanceTest {
    @Test
    fun reportedMetersControlProgressAtDifferentLatitudes() {
        for (latitude in listOf(0.0, 37.77, 70.0)) {
            val points = listOf(Geo.point(10.0, latitude), Geo.point(10.1, latitude))
            val meters = (11132 * kotlin.math.cos(Math.toRadians(latitude))).toInt()
            val drive =
                DriveState(route = points, routeMeters = meters, running = true, gear = Gear.D)
            assertEquals(meters, drive.remainingMeters)
            val moved = drive.tick(10f)
            assertEquals(35 * .44704f * 10, moved.traveledMeters, .05f)
            assertEquals(meters - moved.traveledMeters.roundToInt(), moved.remainingMeters)
            val half = drive.copy(distance = DemoRoads.length(points) / 2)
            assertEquals(meters / 2f, half.traveledMeters, .05f)
            assertEquals(meters / 2f, half.remainingMeters.toFloat(), 1f)
            assertEquals(half.remainingMeters, half.nextTurnMeters)
            val arrived = drive.tick(100000f)
            assertTrue(arrived.arrived)
            assertFalse(arrived.running)
            assertEquals(0, arrived.remainingMeters)
        }
    }

    @Test
    fun reverseAndZeroLengthRoutesStayBounded() {
        val points = listOf(RoadPoint(0f, 0f), RoadPoint(10f, 0f))
        val drive =
            DriveState(
                route = points,
                routeMeters = 1000,
                distance = 5f,
                running = true,
                gear = Gear.R,
            )
        assertEquals(500f - 5 * .44704f * 10, drive.tick(10f).traveledMeters, .01f)
        val empty = drive.copy(route = listOf(points[0], points[0]), routeMeters = 0, distance = 0f)
        assertFalse(empty.tick(1f).running)
        assertEquals(0, empty.remainingMeters)
    }
}
