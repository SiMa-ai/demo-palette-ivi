package ai.sima.companion

import org.junit.Assert.*
import org.junit.Test

class VehicleVoiceTest {
    private val car = VehicleState()

    @Test
    fun relativeTemperatureUsesCurrentStateAndRespectsSyncAndLimits() {
        assertEquals(71, VehicleVoice.apply("increase driver temperature", car)!!.state.driverTemp)
        assertEquals(69, VehicleVoice.apply("decrease driver temperature", car)!!.state.driverTemp)
        assertEquals(
            72,
            VehicleVoice.apply("increase driver temperature by 2 degrees Fahrenheit", car)!!
                .state
                .driverTemp,
        )
        assertEquals(
            car,
            VehicleVoice.apply("increase driver temperature by 0 degrees Fahrenheit", car)!!.state,
        )
        val synced = VehicleVoice.apply("increase cabin temperature", car.copy(sync = true))!!.state
        assertEquals(71, synced.driverTemp)
        assertEquals(71, synced.passengerTemp)
        val limit = car.copy(driverTemp = 86)
        assertEquals(limit, VehicleVoice.apply("increase driver temperature", limit)!!.state)
        assertNull(VehicleVoice.apply("I'm cold", car)) // Only Gemma4 may interpret natural speech.
    }

    @Test
    fun relativeSeatHeatUsesIndependentLevelsAndBounds() {
        val up = VehicleVoice.apply("increase driver seat heating", car)!!.state
        assertEquals(2, up.driverHeat)
        assertEquals(car.passengerHeat, up.passengerHeat)
        assertEquals(car, VehicleVoice.apply("decrease driver seat heating", up)!!.state)
        val both =
            VehicleVoice.apply(
                    "increase both seat heating",
                    car.copy(driverHeat = 3, passengerHeat = 0),
                )!!
                .state
        assertEquals(3, both.driverHeat)
        assertEquals(1, both.passengerHeat)
        val off = car.copy(driverHeat = 0, passengerHeat = 0)
        assertEquals(off, VehicleVoice.apply("decrease both seat heating", off)!!.state)
        assertNull(VehicleVoice.apply("Make my seat warmer", car))
    }

    @Test
    fun climateTogglesAndAirflowCoverTheClimatePage() {
        for (on in listOf(true, false)) {
            val verb = if (on) "on" else "off"
            val checks =
                listOf<Pair<String, (VehicleState) -> Boolean>>(
                    "automatic climate" to { it.auto },
                    "air conditioning" to { it.ac },
                    "front defrost" to { it.defrost },
                    "rear defogger" to { it.defogger },
                    "heated wheel" to { it.wheelHeat },
                    "recirculation" to { it.recirculate },
                    "climate sync" to { it.sync },
                )
            for ((target, read) in checks) assertEquals(
                target,
                on,
                read(VehicleVoice.apply("turn $verb $target", car)!!.state),
            )
        }
        val passenger =
            VehicleVoice.apply("set passenger airflow to feet", car.copy(sync = false))!!.state
        assertEquals("Feet", passenger.passengerAirflow)
        assertEquals(car.driverAirflow, passenger.driverAirflow)
        val synced = VehicleVoice.apply("set driver airflow to feet", car.copy(sync = true))!!.state
        assertEquals("Feet", synced.driverAirflow)
        assertEquals("Feet", synced.passengerAirflow)
        assertNull(VehicleVoice.apply("turn on automatic climate and open windows", car))
    }

    @Test
    fun lowBeamsAndHeadlightsOffClearHighBeams() {
        val high = car.copy(headlights = "On", highBeams = true, fogLights = true)
        val low = VehicleVoice.apply("turn on low beams", high)!!.state
        assertEquals("On", low.headlights)
        assertFalse(low.highBeams)
        assertTrue(low.fogLights)
        assertEquals(low, VehicleVoice.apply("low beams", high)!!.state)
        assertNull(VehicleVoice.apply("headlights", high))
        assertNull(VehicleVoice.apply("set high beams", high))
        for (command in listOf("turn off headlights", "set headlights to off")) {
            val off = VehicleVoice.apply(command, high)!!.state
            assertEquals("Off", off.headlights)
            assertFalse(off.highBeams)
        }
    }

    @Test
    fun individualWindowsAndPoliteSpeech() {
        val a = VehicleVoice.apply("Could you open the driver's rear window to 40 percent?", car)!!
        assertEquals(listOf(0, 0, 40, 0), a.state.windowOpenings)
    }

    @Test
    fun absoluteWindowTargetFromModel() {
        assertEquals(
            40,
            VehicleVoice.apply("set driver front window to 40 percent", car)!!
                .state
                .windowOpenings[0],
        )
        assertNull(VehicleVoice.apply("set driver front window", car))
    }

    @Test
    fun negationQuestionsAndCompoundNeverAct() {
        listOf(
                "don't open the trunk",
                "is the trunk open",
                "open the trunk and windows",
                "please don't turn on cooling",
            )
            .forEach { assertNull(VehicleVoice.apply(it, car)) }
    }

    @Test
    fun groupedCommandsPreserveUnselectedControls() {
        val open = car.copy(windowOpenings = listOf(100, 100, 100, 100))
        assertEquals(
            listOf(0, 0, 100, 100),
            VehicleVoice.apply("close front windows", open)!!.state.windowOpenings,
        )
        assertEquals(
            listOf(100, 100, 50, 50),
            VehicleVoice.apply("open rear windows to 50 percent", open)!!.state.windowOpenings,
        )
        assertEquals(
            listOf(0, 0, 0, 0),
            VehicleVoice.apply("close all windows", open)!!.state.windowOpenings,
        )
        val hot = car.copy(driverHeat = 3, passengerHeat = 2)
        val off = VehicleVoice.apply("set both seat heating to off", hot)!!.state
        assertEquals(0, off.driverHeat)
        assertEquals(0, off.passengerHeat)
        assertNull(VehicleVoice.apply("close both of them", open)) // LLM must resolve the referent.
    }

    @Test
    fun climateAndLimits() {
        assertEquals(
            3,
            VehicleVoice.apply("Set passenger seat heating to high", car)!!.state.passengerHeat,
        )
        assertEquals(car, VehicleVoice.apply("Set cabin temperature to 120", car)!!.state)
        assertEquals(car, VehicleVoice.apply("Set fan speed to 99", car)!!.state)
        assertFalse(VehicleVoice.apply("Turn off air conditioning", car)!!.state.ac)
        assertTrue(VehicleVoice.apply("Turn on rear defogger", car)!!.state.defogger)
    }

    @Test
    fun independentLightingCommandsAndStatusSafety() {
        for (command in
            listOf("turn on high beams", "set high beams to on", "turn high beams on")) {
            val next = VehicleVoice.apply(command, car)!!.state
            assertTrue(next.highBeams)
            assertFalse(next.fogLights)
            assertEquals(car.headlights, next.headlights)
        }
        val lit = car.copy(highBeams = true, fogLights = true)
        assertFalse(VehicleVoice.apply("set fog lights to off", lit)!!.state.fogLights)
        assertTrue(VehicleVoice.apply("turn fog lights off", lit)!!.state.highBeams)
        assertFalse(VehicleVoice.apply("set high beams to off", lit)!!.state.highBeams)
        listOf(
                "are high beams on",
                "turn fog lights on and high beams off",
                "set fog lights to auto",
            )
            .forEach {
                assertNull(VehicleVoice.apply(it, car))
            }
    }

    @Test
    fun contradictoryAccessActionsAreRejected() {
        assertTrue(VehicleVoice.accessContradiction("open the frunk", "open charge port"))
        assertTrue(VehicleVoice.accessContradiction("open the frunk", "close front trunk"))
        assertTrue(VehicleVoice.accessContradiction("close the trunk", "open rear trunk"))
        assertFalse(VehicleVoice.accessContradiction("open the frunk", "open front trunk"))
        assertFalse(VehicleVoice.accessContradiction("close it", "close front trunk"))
    }

    @Test
    fun storageCompartmentsNeverChangeChargePort() {
        for (target in listOf("frunk", "front trunk", "trunk", "rear trunk")) {
            val next = VehicleVoice.apply("open $target", car)!!.state
            assertFalse(next.chargePortOpen)
            assertEquals(target in listOf("frunk", "front trunk"), next.frontTrunk)
            assertEquals(target in listOf("trunk", "rear trunk"), next.rearTrunk)
        }
        val next = VehicleVoice.apply("open charge port", car)!!.state
        assertTrue(next.chargePortOpen)
        assertFalse(next.frontTrunk)
        assertFalse(next.rearTrunk)
    }

    @Test
    fun chargingAndDrivingInterlocks() {
        val charging = car.copy(charging = true, chargePortOpen = true)
        assertEquals(charging, VehicleVoice.apply("Close charge port", charging)!!.state)
        assertNotNull(VehicleVoice.apply("Open front trunk", car)!!.state.drivingBlockReason)
    }

    @Test
    fun validationRejectsExplicitContradictionsWithoutSelectingAnAction() {
        val c = car.copy(sync = false)
        assertNotNull(
            VehicleVoice.commandContradiction("I'm not cold", "increase driver temperature", c)
        )
        assertNotNull(
            VehicleVoice.commandContradiction("I'm feeling hot", "decrease cabin temperature", c)
        )
        assertNotNull(
            VehicleVoice.commandContradiction("I'm cold", "decrease driver temperature", c)
        )
        assertNull(VehicleVoice.commandContradiction("I'm hot", "decrease driver temperature", c))
        assertNull(
            VehicleVoice.commandContradiction(
                "I'm cold",
                "increase cabin temperature",
                c.copy(sync = true),
            )
        )
        assertNotNull(
            VehicleVoice.commandContradiction(
                "roll down my front windows",
                "open driver front window",
                c,
            )
        )
        assertNull(
            VehicleVoice.commandContradiction("roll down my front windows", "open front windows", c)
        )
        assertNotNull(
            VehicleVoice.commandContradiction(
                "increase my seat heating",
                "increase both seat heating",
                c,
            )
        )
        assertNull(
            VehicleVoice.commandContradiction(
                "increase both seat heating",
                "increase both seat heating",
                c,
            )
        )
        assertNotNull(
            VehicleVoice.commandContradiction(
                "What type of music can you play?",
                "open music screen",
                c,
            )
        )
        assertNull(
            VehicleVoice.commandContradiction("Take me to the music screen", "open music screen", c)
        )
        assertNull(
            VehicleVoice.commandContradiction(
                "I'm cold, turn off the AC",
                "turn off air conditioning",
                c,
            )
        )
        assertNotNull(VehicleVoice.missingActionFeedback("Take me to the home screen."))
        assertNotNull(VehicleVoice.missingActionFeedback("Play some music"))
        assertNull(VehicleVoice.missingActionFeedback("What type of music can you play?"))
        assertNull(VehicleVoice.missingActionFeedback("Can I open the trunk while driving?"))
        assertNull(
            VehicleVoice.apply("I'm cold", c)
        ) // Validation never becomes an intent executor.
    }

    @Test
    fun individualWindowPluralInModelCommandKeepsExplicitCorner() {
        val car = VehicleState()
        assertEquals(
            listOf(0, 0, 0, 100),
            VehicleVoice.apply("open passenger rear windows", car)!!.state.windowOpenings,
        )
        assertEquals(
            listOf(100, 100, 0, 0),
            VehicleVoice.apply("open front windows", car)!!.state.windowOpenings,
        )
    }

    @Test
    fun menuRequestCannotBecomeControlChange() {
        val car = VehicleState()
        assertNotNull(
            VehicleVoice.commandContradiction("Show me the lights menu", "turn on headlights", car)
        )
        assertNull(
            VehicleVoice.commandContradiction("Show me the lights menu", "open lights screen", car)
        )
    }

    @Test
    fun viewingMapCannotStartOrCancelTrip() {
        val car = VehicleState()
        for (q in
            listOf(
                "Show me the map",
                "Take me to navigation",
                "Go back to the simulated driving page",
            )) {
            assertNotNull(VehicleVoice.missingActionFeedback(q))
            assertNotNull(VehicleVoice.commandContradiction(q, "navigate to navigation", car))
            assertNotNull(VehicleVoice.commandContradiction(q, "cancel navigation", car))
            assertNotNull(VehicleVoice.commandContradiction(q, "open vehicle screen", car))
            assertNull(VehicleVoice.commandContradiction(q, "open drive screen", car))
        }
        assertNull(
            VehicleVoice.commandContradiction("Navigate to San Jose", "navigate to San Jose", car)
        )
    }

    @Test
    fun explicitPageMismatchIsRejectedForModelCorrection() {
        val car = VehicleState()
        assertNotNull(
            VehicleVoice.commandContradiction("Take me to the car menu", "open home screen", car)
        )
        assertNull(
            VehicleVoice.commandContradiction("Take me to the car menu", "open vehicle screen", car)
        )
        assertNotNull(
            VehicleVoice.commandContradiction(
                "Show me the energy page",
                "open vehicle access screen",
                car,
            )
        )
        assertNull(
            VehicleVoice.commandContradiction(
                "Show me the energy page",
                "open vehicle energy screen",
                car,
            )
        )
    }
}
