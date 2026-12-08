package ai.sima.companion

import org.junit.Assert.*
import org.junit.Test

class TripPlanTest {
    private val home = Destination("Home", "", RoadPoint(1f, 1f))
    private val shop = Destination("Shop", "", RoadPoint(2f, 2f))

    @Test
    fun preservesOriginalAndRemaining() {
        assertEquals(listOf(shop, home), TripPlan.afterAddingStop(shop, listOf(home), false))
    }

    @Test
    fun completedStopIsNotAddedAgain() {
        assertEquals(listOf(home), TripPlan.afterAddingStop(shop, listOf(home), true))
    }

    @Test
    fun acceptsAnyStop() {
        assertEquals("123 Main Street", TripPlan.stopQuery("I want to stop at 123 Main Street"))
        assertEquals("Starbucks", TripPlan.stopQuery("Hey, I want to stop at Starbucks."))
    }

    @Test
    fun doesNotInventStops() {
        assertNull(TripPlan.stopQuery("I don't want to stop at Starbucks"))
        assertNull(TripPlan.stopQuery("Where is my coffee?"))
    }

    @Test
    fun stopRequestStillRequiresModelInterpretation() {
        assertNotNull(TripPlan.stopQuery("Stop for coffee along the way."))
        assertNotNull(VehicleVoice.missingActionFeedback("Stop for coffee along the way."))
        assertNull(VehicleVoice.apply("Stop for coffee along the way.", VehicleState()))
        assertNotNull(
            VehicleVoice.commandContradiction(
                "Stop for coffee along the way.",
                "navigate to coffee",
                VehicleState(),
            )
        )
        assertNull(
            VehicleVoice.commandContradiction(
                "Stop for coffee along the way.",
                "stop at coffee",
                VehicleState(),
            )
        )
        assertEquals(Function.PARKING, localFunction("parking occupancy"))
    }
}
