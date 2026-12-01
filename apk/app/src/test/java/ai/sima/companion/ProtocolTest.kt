package ai.sima.companion

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test

class ProtocolTest {
    @Test
    fun temperatureBoundsAndSync() {
        assertEquals(86, VehicleState(driverTemp = 86).temperature(true, 1).driverTemp)
        assertEquals(60, VehicleState(passengerTemp = 60).temperature(false, -1).passengerTemp)
        val synced = VehicleState(sync = true).temperature(false, 1)
        assertEquals(73, synced.driverTemp)
        assertEquals(73, synced.passengerTemp)
    }

    @Test
    fun rejectsNonServerUrls() {
        listOf(
                "file:///tmp/a",
                "http://user:pw@board",
                "http://board/path",
                "http://board:99999",
                "http://board?q=1",
            )
            .forEach {
                assertTrue(runCatching { normalizeEndpoint(it) }.isFailure)
            }
        assertEquals("http://192.168.1.8:5001", normalizeEndpoint(" http://192.168.1.8:5001/ "))
    }

    @Test
    fun streamsSpokenTextWithoutJsonOrCommands() {
        assertEquals("Hello ", renderReply("{\"reply\":\"Hello ", false))
        assertEquals("A \"black\" bag.", renderReply("{\"reply\":\"A \\\"black\\\" bag.\"}", true))
        assertEquals("", renderReply("{\"command\":\"open", false))
        assertEquals("Checking car command…", renderReply("{\"command\":\"open window\"}", true))
    }

    @Test
    fun simulatedTransmissionStaysConsistent() {
        val state = DriveState(gear = Gear.D, running = true, manualSpeed = 45)
        assertTrue(state.tick(1f).distance > 0f)
        assertEquals(20.1168f, state.tick(1f).distance * 180f, .001f)
        assertEquals(0, state.shift(Gear.P).speed)
        assertFalse(state.shift(Gear.N).running)
        val reverse = state.copy(distance = 1f).shift(Gear.R)
        assertTrue(reverse.tick(1f).distance < 1f)
        assertEquals(5, reverse.speed)
    }

    @Test
    fun routeSamplingStaysOnStreetSegments() {
        val route = DemoRoads.route(RoadPoint(1f, 5f), RoadPoint(7f, 1f))
        for (i in 0..100) {
            val p = DemoRoads.sample(route, DemoRoads.length(route) * i / 100)
            assertTrue(p.y == 5f || p.x == 7f)
        }
        assertEquals(RoadPoint(7f, 1f), DemoRoads.sample(route, 1000f))
    }

    @Test
    fun taskRoutingRemainsBounded() {
        assertEquals(Function.LOOK, localFunction("Look around!"))
        assertEquals(Function.PARKING, localFunction("Help me park"))
        assertNull(localFunction("Do not start parking assist"))
        assertNull(localFunction("What does look around mean?"))
    }

    @Test
    fun wavHeaderMatchesPcmPayload() {
        val result = pcmWav(ByteArray(3200))
        assertEquals("RIFF", String(result.copyOfRange(0, 4)))
        assertEquals(3244, result.size)
        assertEquals(16000, ByteBuffer.wrap(result, 24, 4).order(ByteOrder.LITTLE_ENDIAN).int)
        assertEquals(3200, ByteBuffer.wrap(result, 40, 4).order(ByteOrder.LITTLE_ENDIAN).int)
    }

    @Test
    fun sessionAndSseUseTheSameScopedConnection() = runBlocking {
        val server = MockWebServer()
        server.start()
        try {
            server.enqueue(MockResponse().setBody("{\"session_id\":\"tablet-test\"}"))
            server.enqueue(MockResponse().setBody("{\"mode\":\"assistant\",\"capabilities\":{}}"))
            server.enqueue(
                MockResponse()
                    .setHeader("Content-Type", "text/event-stream")
                    .setBody(
                        "data: {\"type\":\"response_delta\",\"text\":\"Hello\"}\n\ndata: {\"type\":\"turn_completed\"}\n\n"
                    )
            )
            val api = Backend()
            api.connect(server.url("/").toString())
            val types = mutableListOf<String>()
            val timing = RequestTiming()
            api.turn("Hello", timing) { types.add(it.getString("type")) }
            assertEquals(listOf("response_delta", "turn_completed"), types)
            assertTrue(timing.dispatched >= timing.initiated)
            assertTrue(timing.sent >= timing.bodyStart)
            assertTrue(timing.headers >= timing.sent)
            server.takeRequest()
            assertEquals("tablet-test", server.takeRequest().getHeader("X-NeatRide-Session"))
            val turn = server.takeRequest()
            assertEquals("/api/turns", turn.path)
            assertEquals("tablet-test", turn.getHeader("X-NeatRide-Session"))
        } finally {
            server.shutdown()
        }
    }
}
