package ai.sima.companion

import android.content.Context
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONObject

object Geo {
    fun longitude(p: RoadPoint) = -122.4194 + p.x * .00205

    fun latitude(p: RoadPoint) = 37.7749 - p.y * .00162

    fun point(lon: Double, lat: Double) =
        RoadPoint(((lon + 122.4194) / .00205).toFloat(), ((37.7749 - lat) / .00162).toFloat())
}

data class RouteResult(
    val points: List<RoadPoint>,
    val meters: Int,
    val seconds: Int,
    val steps: List<RouteStep>,
)

data class RouteStep(val atMeters: Int, val instruction: String)

class MapServices(context: Context, preferencesName: String = "codriver-maps") {
    private val prefs = context.getSharedPreferences(preferencesName, Context.MODE_PRIVATE)
    private val client =
        OkHttpClient.Builder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(12, TimeUnit.SECONDS)
            .cache(Cache(java.io.File(context.cacheDir, "maps-http"), 24L * 1024 * 1024))
            .build()
    private val lock = Mutex()
    private var lastSearch = 0L
    var searchBase: String
        get() = prefs.getString("search", "https://photon.komoot.io/api/")!!
        set(v) {
            require(
                v.toHttpUrl().let {
                    it.isHttps || it.host in setOf("localhost", "127.0.0.1", "::1")
                }
            )
            prefs.edit().putString("search", v).apply()
        }

    var routeBase: String
        get() = prefs.getString("route", "https://router.project-osrm.org")!!
        set(v) {
            require(
                v.toHttpUrl().let {
                    it.isHttps || it.host in setOf("localhost", "127.0.0.1", "::1")
                }
            )
            prefs.edit().putString("route", v.trimEnd('/')).apply()
        }

    internal val activeCalls: Int
        get() = client.dispatcher.runningCallsCount() + client.dispatcher.queuedCallsCount()

    private suspend fun json(url: HttpUrl): JSONObject =
        suspendCancellableCoroutine { continuation ->
            val call =
                client.newCall(
                    Request.Builder()
                        .url(url)
                        .header("User-Agent", "NeatRide-SiMa/0.2 Android demo")
                        .build()
                )
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(
                object : Callback {
                    override fun onFailure(call: Call, e: java.io.IOException) {
                        if (continuation.isActive) continuation.resumeWith(Result.failure(e))
                    }

                    override fun onResponse(call: Call, response: Response) {
                        try {
                            response.use {
                                if (!continuation.isActive) return
                                check(it.isSuccessful) { "Map service returned ${it.code}" }
                                val result = JSONObject(it.body!!.string())
                                if (continuation.isActive)
                                    continuation.resumeWith(Result.success(result))
                            }
                        } catch (e: Exception) {
                            if (continuation.isActive) continuation.resumeWith(Result.failure(e))
                        }
                    }
                }
            )
        }

    suspend fun search(query: String, near: RoadPoint): List<Destination> = lock.withLock {
        val q = query.trim().take(200)
        require(q.length >= 2) { "Enter at least two characters" }
        val cacheKey = "q:$q:${Geo.latitude(near)}:${Geo.longitude(near)}"
        val cached = prefs.getString(cacheKey, null)
        val data =
            if (cached != null) JSONObject(cached)
            else {
                val wait = 1200 - (android.os.SystemClock.elapsedRealtime() - lastSearch)
                if (wait > 0) delay(wait)
                lastSearch = android.os.SystemClock.elapsedRealtime()
                json(
                        searchBase
                            .toHttpUrl()
                            .newBuilder()
                            .addQueryParameter("q", q)
                            .addQueryParameter("limit", "5")
                            .addQueryParameter("lat", Geo.latitude(near).toString())
                            .addQueryParameter("lon", Geo.longitude(near).toString())
                            .build()
                    )
                    .also {
                        prefs.edit().putString(cacheKey, it.toString()).apply()
                    }
            }
        val features = data.getJSONArray("features")
        (0 until features.length()).mapNotNull { i ->
            runCatching {
                val f = features.getJSONObject(i)
                val p = f.getJSONObject("properties")
                val c = f.getJSONObject("geometry").getJSONArray("coordinates")
                Destination(
                    p.optString("name").ifBlank { p.optString("street", "Place") },
                    listOf(
                            listOf(p.optString("housenumber"), p.optString("street"))
                                .filter { it.isNotBlank() }
                                .joinToString(" "),
                            p.optString("city"),
                            p.optString("state"),
                            p.optString("postcode"),
                        )
                        .filter { it.isNotBlank() }
                        .distinct()
                        .joinToString(", "),
                    Geo.point(c.getDouble(0), c.getDouble(1)),
                    distanceMeters(near, Geo.point(c.getDouble(0), c.getDouble(1))),
                )
            }
                .getOrNull()
        }
    }

    suspend fun nearby(category: String, near: RoadPoint): List<Destination> = lock.withLock {
        require(category in setOf("cafe", "restaurant", "fuel", "charging_station"))
        val wait = 1200 - (android.os.SystemClock.elapsedRealtime() - lastSearch)
        if (wait > 0) delay(wait)
        lastSearch = android.os.SystemClock.elapsedRealtime()
        val base = searchBase.toHttpUrl()
        val reverse =
            base
                .newBuilder()
                .encodedPath(base.encodedPath.trimEnd('/').removeSuffix("/api") + "/reverse")
                .addQueryParameter("lat", Geo.latitude(near).toString())
                .addQueryParameter("lon", Geo.longitude(near).toString())
                .addQueryParameter("radius", "5")
                .addQueryParameter("limit", "5")
                .addQueryParameter("osm_tag", "amenity:$category")
                .build()
        val features = json(reverse).getJSONArray("features")
        (0 until features.length())
            .mapNotNull { i ->
                runCatching {
                    val f = features.getJSONObject(i)
                    val props = f.getJSONObject("properties")
                    val c = f.getJSONObject("geometry").getJSONArray("coordinates")
                    val point = Geo.point(c.getDouble(0), c.getDouble(1))
                    Destination(
                        props.optString("name").ifBlank { category.replace('_', ' ') },
                        listOf(
                                props.optString("housenumber"),
                                props.optString("street"),
                                props.optString("city"),
                            )
                            .filter { it.isNotBlank() }
                            .joinToString(", "),
                        point,
                        distanceMeters(near, point),
                    )
                }
                    .getOrNull()
            }
            .sortedBy { distanceMeters(near, it.point) }
    }

    private fun distanceMeters(a: RoadPoint, b: RoadPoint): Double {
        val lat1 = Math.toRadians(Geo.latitude(a))
        val lat2 = Math.toRadians(Geo.latitude(b))
        val dlat = lat2 - lat1
        val dlon = Math.toRadians(Geo.longitude(b) - Geo.longitude(a))
        val h =
            kotlin.math.sin(dlat / 2).let { it * it } +
                kotlin.math.cos(lat1) *
                    kotlin.math.cos(lat2) *
                    kotlin.math.sin(dlon / 2).let { it * it }
        return 6371000 * 2 * kotlin.math.asin(kotlin.math.sqrt(h.coerceIn(0.0, 1.0)))
    }

    suspend fun route(from: RoadPoint, to: RoadPoint): RouteResult {
        val coords =
            "${Geo.longitude(from)},${Geo.latitude(from)};${Geo.longitude(to)},${Geo.latitude(to)}"
        val json =
            json(
                (routeBase + "/route/v1/driving/" + coords)
                    .toHttpUrl()
                    .newBuilder()
                    .addQueryParameter("overview", "full")
                    .addQueryParameter("geometries", "geojson")
                    .addQueryParameter("steps", "true")
                    .build()
            )
        check(json.optString("code") == "Ok") { "No drivable route found" }
        val r = json.getJSONArray("routes").getJSONObject(0)
        val c = r.getJSONObject("geometry").getJSONArray("coordinates")
        val points =
            (0 until c.length()).map {
                val p = c.getJSONArray(it)
                Geo.point(p.getDouble(0), p.getDouble(1))
            }
        check(points.size >= 2) { "Route has no road geometry" }
        val steps = mutableListOf<RouteStep>()
        var meters = 0.0
        val legs = r.getJSONArray("legs")
        for (i in 0 until legs.length()) {
            val list = legs.getJSONObject(i).getJSONArray("steps")
            for (j in 0 until list.length()) {
                val s = list.getJSONObject(j)
                val m = s.getJSONObject("maneuver")
                val type = m.optString("type")
                val modifier = m.optString("modifier").replace('-', ' ')
                val name = s.optString("name").ifBlank { "the road" }
                val instruction =
                    when (type) {
                        "depart" -> "Continue on $name"
                        "arrive" -> "Arrive at destination"
                        "roundabout",
                        "rotary" -> "Take the roundabout onto $name"
                        else ->
                            "${if(modifier.isBlank()) "Continue" else "Turn $modifier"} onto $name"
                    }
                steps += RouteStep(meters.toInt(), instruction)
                meters += s.getDouble("distance")
            }
        }
        return RouteResult(
            points,
            r.getDouble("distance").toInt(),
            r.getDouble("duration").toInt(),
            steps,
        )
    }

    fun close() {
        client.dispatcher.cancelAll()
        client.cache?.close()
    }
}
