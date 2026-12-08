package ai.sima.companion

import java.io.IOException
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test

class SessionReconnectTest {
    @Test
    fun appLaunchesRestoreSavedSession() = runBlocking {
        val values = mutableMapOf<String, String?>()
        val editor =
            java.lang.reflect.Proxy.newProxyInstance(
                android.content.SharedPreferences.Editor::class.java.classLoader,
                arrayOf(android.content.SharedPreferences.Editor::class.java),
            ) { proxy, method, args ->
                when (method.name) {
                    "putString" -> {
                        values[args!![0] as String] = args[1] as String?
                        proxy
                    }
                    "apply" -> null
                    else -> error(method.name)
                }
            } as android.content.SharedPreferences.Editor
        val preferences =
            java.lang.reflect.Proxy.newProxyInstance(
                android.content.SharedPreferences::class.java.classLoader,
                arrayOf(android.content.SharedPreferences::class.java),
            ) { _, method, args ->
                when (method.name) {
                    "getString" -> values[args!![0] as String] ?: args[1]
                    "edit" -> editor
                    else -> error(method.name)
                }
            } as android.content.SharedPreferences
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("{\"session_id\":\"persisted\"}"))
            repeat(40) { server.enqueue(MockResponse().setBody("{}")) }
            server.start()
            repeat(40) { Backend(preferences).connect(server.url("/").toString()) }
            assertEquals(41, server.requestCount)
            assertEquals("persisted", values["backend-session-id"])
        }
    }

    @Test
    fun fortyReconnectsReuseSessionAndContext() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("{\"session_id\":\"saved\"}"))
            repeat(40) {
                server.enqueue(
                    MockResponse().setBody("{\"session_id\":\"saved\",\"mode\":\"camera\"}")
                )
            }
            server.start()
            val backend = Backend()
            repeat(40) {
                assertEquals(
                    "camera",
                    backend.connect(server.url("/").toString()).getString("mode"),
                )
            }
            assertEquals("POST", server.takeRequest().method)
            repeat(40) {
                val request = server.takeRequest()
                assertEquals("GET", request.method)
                assertEquals("saved", request.getHeader("X-NeatRide-Session"))
            }
        }
    }

    @Test
    fun onlyUnknownSessionCreatesReplacement() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            val backend = Backend()
            val url = server.url("/").toString()
            server.enqueue(MockResponse().setBody("{\"session_id\":\"old\"}"))
            server.enqueue(MockResponse().setBody("{}"))
            backend.connect(url)
            server.enqueue(
                MockResponse().setResponseCode(503).setBody("{\"error\":\"Unavailable\"}")
            )
            try {
                backend.connect(url)
                fail("Expected temporary failure")
            } catch (_: IOException) {}
            assertEquals("old", backend.session)
            server.enqueue(
                MockResponse().setResponseCode(404).setBody("{\"error\":\"Unknown session\"}")
            )
            server.enqueue(MockResponse().setBody("{\"session_id\":\"new\"}"))
            server.enqueue(MockResponse().setBody("{}"))
            backend.connect(url)
            assertEquals("new", backend.session)
            assertEquals(6, server.requestCount)
        }
    }
}
