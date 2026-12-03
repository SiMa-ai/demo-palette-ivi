package ai.sima.companion

import org.junit.Assert.*
import org.junit.Test

class VehicleInterlockTest {
    @Test
    fun openingRequiresParkButNormalDrivingControlsRemainAvailable() {
        val v = VehicleState()
        listOf(v.copy(chargePortOpen = true), v.copy(frontTrunk = true), v.copy(rearTrunk = true))
            .forEach {
                assertNotNull(v.rejectTransition(it, parked = false))
                assertNull(v.rejectTransition(it, parked = true))
            }
        assertNull(
            v.rejectTransition(
                v.copy(driverTemp = 74, windowOpenings = listOf(50, 0, 0, 0)),
                parked = false,
            )
        )
    }

    @Test
    fun closingChargePortRequiresDisconnectEvenInPark() {
        val v = VehicleState(charging = true, chargePortOpen = true)
        assertNotNull(v.rejectTransition(v.copy(chargePortOpen = false), parked = true))
    }

    @Test
    fun healthyPressureDoesNotHideTireWearOrWasherAlert() {
        val v = VehicleState()
        assertEquals("Normal", v.tirePressureStatus)
        assertEquals(listOf(35, 35, 36, 36), v.tirePressuresPsi)
        assertTrue(v.attentionItems.any { it.contains("Tire condition") })
        assertTrue(v.attentionItems.any { it.contains("Washer fluid") })
        assertTrue(
            v.copy(tireCondition = "Normal", washerFluidStatus = "Normal").attentionItems.isEmpty()
        )
    }
}
