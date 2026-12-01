package ai.sima.companion

import org.json.JSONArray
import org.json.JSONObject

/** One request-time snapshot; never a history of changing telemetry. */
internal fun CockpitModel.carSnapshot(): JSONObject {
    val v = vehicle
    val d = drive
    val route = roadRoute
    val next = route?.steps?.firstOrNull { it.atMeters > d.distance * 180 + 5 }
    val nav =
        JSONObject()
            .put(
                "status",
                when {
                    route == null ->
                        if (mapNotice == "Navigation cancelled.") "cancelled" else "inactive"
                    d.arrived -> "arrived"
                    d.running -> "navigating"
                    else -> "paused"
                },
            )
            .put("map_request_in_progress", mapBusy)
            .put("destination", if (route != null) d.destination.name else JSONObject.NULL)
            .put("queued_stops", JSONArray(remainingStops.map { it.name }))
            .put(
                "remaining_miles",
                if (route != null) kotlin.math.round(d.remainingMeters / 1609.344 * 10) / 10
                else JSONObject.NULL,
            )
            .put(
                "eta_minutes",
                if (route != null)
                    kotlin.math
                        .ceil(
                            route.seconds / 60.0 * d.remainingMeters / route.meters.coerceAtLeast(1)
                        )
                        .toInt()
                else JSONObject.NULL,
            )
            .put("next_instruction", next?.instruction ?: JSONObject.NULL)
            .put(
                "next_turn_feet",
                next?.let { ((it.atMeters - d.distance * 180).coerceAtLeast(0f) * 3.28084).toInt() }
                    ?: JSONObject.NULL,
            )
            .put("gear", d.gear.name)
            .put("speed_mph", d.speed)
            .put("driving_block_reason", v.drivingBlockReason ?: JSONObject.NULL)
    nav.put(
        "pending_change",
        pendingNavigation?.let {
            JSONObject()
                .put("kind", it.kind)
                .put("destination", it.destination?.name ?: it.query ?: JSONObject.NULL)
        } ?: JSONObject.NULL,
    )
    nav.put("place_picker_open", placePickerOpen)
        .put("adding_trip_stop", addingTripStop)
        .put(
            "place_results",
            JSONArray(
                if (placePickerOpen)
                    displayedPlaces.take(16).mapIndexed { index, place ->
                        JSONObject()
                            .put("number", index + 1)
                            .put("name", place.name.take(80))
                            .put("area", place.area.take(80))
                            .put("latitude", Geo.latitude(place.point))
                            .put("longitude", Geo.longitude(place.point))
                    }
                else emptyList<JSONObject>()
            ),
        )
    val windows = JSONObject()
    listOf("driver_front", "passenger_front", "driver_rear", "passenger_rear").forEachIndexed {
        i,
        name ->
        windows.put(name, v.windowOpenings[i])
    }
    val pressures = JSONObject()
    listOf("driver_front", "passenger_front", "driver_rear", "passenger_rear").forEachIndexed {
        i,
        name ->
        pressures.put(name, v.tirePressuresPsi[i])
    }
    val health =
        JSONObject()
            .put("tire_pressure_psi", pressures)
            .put("tire_pressure_status", v.tirePressureStatus)
            .put("tire_condition", v.tireCondition)
            .put("washer_fluid", v.washerFluidStatus)
            .put("service_due_miles", v.serviceDueMiles)
            .put("service_due_months", v.serviceDueMonths)
            .put("needs_attention", JSONArray(v.attentionItems))
    val climate =
        JSONObject()
            .put("driver_f", v.driverTemp)
            .put("passenger_f", v.passengerTemp)
            .put("fan_level", v.fan)
            .put("auto", v.auto)
            .put("ac", v.ac)
            .put("sync", v.sync)
            .put("driver_airflow", v.driverAirflow)
            .put("passenger_airflow", v.passengerAirflow)
            .put("driver_seat_heat", v.driverHeat)
            .put("passenger_seat_heat", v.passengerHeat)
            .put("heated_wheel", v.wheelHeat)
            .put("recirculation", v.recirculate)
            .put("front_defrost", v.defrost)
            .put("rear_defogger", v.defogger)
    return JSONObject()
        .put("version", 1)
        .put("simulated", true)
        .put("health", health)
        .put("navigation", nav)
        .put("windows_open_percent", windows)
        .put("climate", climate)
        .put(
            "access",
            JSONObject()
                .put("doors_locked", v.locked)
                .put("front_trunk_open", v.frontTrunk)
                .put("rear_trunk_open", v.rearTrunk)
                .put("charge_port_open", v.chargePortOpen)
                .put("opening_requires_park", true)
                .put("can_open_charge_port_or_trunks", !d.running && d.gear == Gear.P),
        )
        .put(
            "visibility",
            JSONObject()
                .put("headlights", v.headlights)
                .put("high_beams", v.highBeams)
                .put("fog_lights", v.fogLights)
                .put("wipers", v.wipers),
        )
        .put(
            "energy",
            JSONObject()
                .put("displayed_battery_percent", v.batteryPercent)
                .put("displayed_range_miles", v.rangeMiles)
                .put("battery_status", v.batteryStatus)
                .put("charging", v.charging)
                .put("charge_limit_percent", v.chargeLimit)
                .put("scheduled_charging", v.scheduledCharging),
        )
        .put("screen", page.name.lowercase())
        .put("vehicle_section", vehicleSection)
        .put(
            "media",
            JSONObject()
                .put("playing", music.playing)
                .put("volume_percent", (music.volume * 100).toInt())
                .put("current_track", music.title)
                .put("error", music.error.ifBlank { null } ?: JSONObject.NULL)
                .put(
                    "catalog",
                    JSONArray(
                        music.titles.mapIndexed { i, title ->
                            JSONObject().put("title", title).put("genre", music.genres[i])
                        }
                    ),
                ),
        )
        .put(
            "dialogue",
            JSONObject()
                .put(
                    "last_assistant_message",
                    messages.lastOrNull { !it.user }?.text?.take(400) ?: JSONObject.NULL,
                ),
        )
        .put("last_vehicle_action", lastVehicleAction ?: JSONObject.NULL)
}
