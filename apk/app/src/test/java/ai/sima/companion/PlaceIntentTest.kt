package ai.sima.companion

import org.junit.Assert.*
import org.junit.Test

class PlaceIntentTest {
    @Test
    fun coffeeRequest() {
        assertEquals("cafe", PlaceIntent.category("Hey I want to stop for coffee"))
    }

    @Test
    fun nearbyCafe() {
        assertEquals("cafe", PlaceIntent.category("Find a café near me"))
    }

    @Test
    fun noFalseAction() {
        assertNull(PlaceIntent.category("My coffee is hot"))
        assertNull(PlaceIntent.category("Don't search for coffee"))
    }

    @Test
    fun selectResult() {
        assertEquals(1, PlaceIntent.selection("Take me to the second one."))
        assertNull(PlaceIntent.selection("I have one question"))
    }
}
