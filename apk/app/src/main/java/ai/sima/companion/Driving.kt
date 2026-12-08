package ai.sima.companion

import kotlin.math.*

data class RoadPoint(val x: Float, val y: Float) {
    fun distance(other: RoadPoint) = hypot(x - other.x, y - other.y)
}

data class Destination(
    val name: String,
    val area: String,
    val point: RoadPoint,
    val distanceMeters: Double? = null,
)

object DemoRoads {
    val destinations =
        listOf(
            Destination("Marina overlook", "Waterfront", RoadPoint(7f, 1f)),
            Destination("Harbor café", "Old town", RoadPoint(6f, 3f)),
            Destination("City garden", "Garden district", RoadPoint(3f, 1f)),
            Destination("Design district", "South quarter", RoadPoint(2f, 5f)),
            Destination("Home", "West hills", RoadPoint(1f, 4f)),
        )

    fun search(query: String) = destinations.filter {
        query.isBlank() || "${it.name} ${it.area}".contains(query.trim(), true)
    }

    // Deterministic connected orthogonal street network. Every route segment is a road.
    fun route(from: RoadPoint, to: RoadPoint): List<RoadPoint> {
        val points = mutableListOf(from)
        var x = from.x
        var y = from.y
        val junction = RoadPoint(to.x, y)
        if (junction != from) points += junction
        y = to.y
        x = to.x
        if (points.last() != RoadPoint(x, y)) points += RoadPoint(x, y)
        return if (points.size > 1) points
        else listOf(from, from.copy(x = (from.x + 1).coerceAtMost(8f)))
    }

    fun sample(route: List<RoadPoint>, distance: Float): RoadPoint {
        var remaining = distance.coerceAtLeast(0f)
        route.zipWithNext().forEach { (a, b) ->
            val length = a.distance(b)
            if (remaining <= length) {
                val t = if (length == 0f) 0f else remaining / length
                return RoadPoint(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t)
            }
            remaining -= length
        }
        return route.last()
    }

    fun length(route: List<RoadPoint>) =
        route.zipWithNext().sumOf { (a, b) -> a.distance(b).toDouble() }.toFloat()
}

enum class Gear {
    P,
    R,
    N,
    D,
}

data class DriveState(
    val destination: Destination = DemoRoads.destinations.first(),
    val route: List<RoadPoint> =
        DemoRoads.route(RoadPoint(1f, 5f), DemoRoads.destinations.first().point),
    val distance: Float = 0f,
    val routeMeters: Int? = null,
    val gear: Gear = Gear.P,
    val running: Boolean = false,
    val manualSpeed: Int = 35,
) {
    // RoadPoint distances are projected geometry units, not physical meters.
    private val metersPerUnit: Float
        get() {
            val length = DemoRoads.length(route)
            return if (routeMeters != null) {
                if (length > 0f) routeMeters.coerceAtLeast(0) / length else 0f
            } else 180f // Synthetic demo streets only.
        }

    val traveledMeters: Float
        get() = distance.coerceIn(0f, DemoRoads.length(route)) * metersPerUnit

    val speed: Int
        get() {
            if (!running || gear == Gear.P || gear == Gear.N) return 0
            if (gear == Gear.R) return 5
            val target = manualSpeed
            val scale = metersPerUnit
            var along = 0f
            for (i in 1 until route.lastIndex) {
                along += route[i - 1].distance(route[i])
                val a = route[i]
                val before = route[i - 1]
                val after = route[i + 1]
                val ax = a.x - before.x
                val ay = a.y - before.y
                val bx = after.x - a.x
                val by = after.y - a.y
                val norm = hypot(ax, ay) * hypot(bx, by)
                if (
                    norm > 0 &&
                        (ax * bx + ay * by) / norm < .75f &&
                        (along - distance) * scale in -12f..45f
                )
                    return min(target, 12)
            }
            return target
        }

    val remainingMeters: Int
        get() = ((DemoRoads.length(route) - distance) * metersPerUnit).roundToInt().coerceAtLeast(0)

    val arrived: Boolean
        get() = distance >= DemoRoads.length(route)

    val nextTurnMeters: Int
        get() {
            val scale = metersPerUnit
            var travelled = 0f
            route.zipWithNext().forEach { (a, b) ->
                travelled += a.distance(b)
                if ((travelled - distance) * scale > 3.6f)
                    return ((travelled - distance) * scale).roundToInt().coerceAtLeast(0)
            }
            return 0
        }

    fun shift(next: Gear) =
        copy(gear = next, running = if (next == Gear.P || next == Gear.N) false else running)

    fun tick(seconds: Float): DriveState {
        if (speed == 0) return this
        if (metersPerUnit <= 0f) return copy(distance = DemoRoads.length(route), running = false)
        val delta = speed * .44704f * seconds / metersPerUnit * if (gear == Gear.R) -1 else 1
        val next = (distance + delta).coerceIn(0f, DemoRoads.length(route))
        return copy(
            distance = next,
            running = if (next >= DemoRoads.length(route)) false else running,
        )
    }

    fun destination(next: Destination): DriveState {
        val at = DemoRoads.sample(route, distance)
        // Rejoin the nearest road intersection for a new demo route.
        val origin = RoadPoint(at.x.roundToInt().toFloat(), at.y.roundToInt().toFloat())
        return copy(
            destination = next,
            route = DemoRoads.route(origin, next.point),
            routeMeters = null,
            distance = 0f,
            running = false,
        )
    }
}
