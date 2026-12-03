package ai.sima.companion

/** Exact, bounded intents for the simulated vehicle. Unknown speech never changes state. */
internal object VehicleVoice {
    /** Validation only: the model still chooses the action; contradictions never execute. */
    fun accessContradiction(request: String, command: String): Boolean {
        fun target(text: String): String? {
            val s = text.lowercase()
            val targets = mutableSetOf<String>()
            if (Regex("\\b(frunk|front trunk)\\b").containsMatchIn(s)) targets.add("front")
            val withoutFront = s.replace("front trunk", "").replace("frunk", "")
            if (Regex("\\b(trunk|boot)\\b").containsMatchIn(withoutFront)) targets.add("rear")
            if (Regex("\\b(charge|charging|charger) port\\b").containsMatchIn(s))
                targets.add("charge")
            return targets.singleOrNull()
        }
        val intended = target(request) ?: return false
        val actual = target(command) ?: return false
        val verb =
            Regex("\\b(open|close)\\b")
                .findAll(request.lowercase())
                .map { it.value }
                .toSet()
                .singleOrNull()
        val action =
            Regex("^(open|close) ").find(command.lowercase().trim())?.groupValues?.get(1)
                ?: return false
        return intended != actual || (verb != null && verb != action)
    }

    /** Validates explicit UI labels only; it never executes or generates a model action. */
    private fun explicitPageTargets(request: String): Set<String>? {
        val q =
            request
                .lowercase()
                .trim()
                .trimEnd('.', '!', '?')
                .replace(Regex("^hey[, ]+(?:sima|seema|sema|zima)[,. ]+"), "")
                .removePrefix("please ")
        val label =
            Regex("^(?:show(?: me)?|open|take me(?: back)? to|go back to|return to) (?:the )?(.+)$")
                .matchEntire(q)
                ?.groupValues
                ?.get(1)
                ?.replace(Regex(" (screen|menu|page|view)$"), "") ?: return null
        return when (label) {
            "car",
            "vehicle" -> setOf("vehicle", "vehicle access", "access")
            "vehicle status",
            "status" -> setOf("vehicle status", "status")
            "vehicle access",
            "access",
            "access controls" -> setOf("vehicle access", "access")
            "vehicle energy",
            "energy" -> setOf("vehicle energy", "energy")
            "lights",
            "lights and visibility",
            "lights & visibility" -> setOf("lights", "lights & visibility")
            "climate",
            "temperature" -> setOf("climate")
            "home",
            "music",
            "settings" -> setOf(label)
            else -> null
        }
    }

    private fun isDrivePageRequest(request: String): Boolean {
        val q =
            request
                .lowercase()
                .trim()
                .trimEnd('.', '!', '?')
                .replace(Regex("^hey[, ]+(?:sima|seema|sema|zima)[,. ]+"), "")
                .removePrefix("please ")
        return Regex(
                "^(?:show(?: me)?|open|take me(?: back)? to|go back to|return to) (?:the )?(?:map|navigation|drive|driving|simulated driving)(?: screen| page| view| menu)?$"
            )
            .matches(q)
    }

    /** A clarification-only reply cannot fulfill these unambiguous supported requests. */
    fun missingActionFeedback(request: String): String? {
        if (TripPlan.stopQuery(request) != null)
            return "The explicit stop request already supplies a place or category. Start a stop search; the user will select a result. Do not ask them to name a business first."
        explicitPageTargets(request)?.let {
            return "The request explicitly opens the ${it.first()} page; return its page command, not a status answer."
        }
        if (isDrivePageRequest(request))
            return "The request opens the Drive page only; preserve the existing trip. Return its page command."
        val q =
            request
                .lowercase()
                .trim()
                .trimEnd('.', '!', '?')
                .replace(Regex("^(?:hey (?:sima|seema|sema|zima)[, ]+)?(?:please )?"), "")
        if (
            Regex(
                    "^(?:take me to|open|show me) (?:the )?(?:home|car|vehicle|lights|temperature|climate|music|settings|drive) (?:screen|menu|page)$"
                )
                .matches(q)
        )
            return "The request explicitly opens a supported screen. Return its screen command, not a generic clarification."
        if (q in setOf("play some music", "play music", "resume music"))
            return "The request starts the current music track. A catalog and current track exist; return the playback command."
        return null
    }

    /** Reject explicit scope/negation contradictions; never produce a replacement action. */
    fun commandContradiction(request: String, command: String, state: VehicleState): String? {
        if (accessContradiction(request, command))
            return "The requested compartment or action differs from the command."
        val q =
            request
                .lowercase()
                .replace('’', '\'')
                .trim()
                .trimEnd('.', '!', '?')
                .replace(Regex("^(?:hey (?:sima|seema|sema|zima)[, ]+)?(?:please )?"), "")
        val c = command.lowercase()
        if (
            TripPlan.stopQuery(request) != null &&
                !c.startsWith("stop at ") &&
                !c.startsWith("find places ") &&
                c != "find a cafe nearby"
        )
            return "The request adds a stop via a place search. It must not replace or cancel the original trip."
        explicitPageTargets(request)?.let { targets ->
            val actual =
                Regex("^open (.+) (?:screen|menu|page)$")
                    .matchEntire(c.trim().trimEnd('.', '!'))
                    ?.groupValues
                    ?.get(1)
            if (actual !in targets)
                return "The explicitly requested page is ${targets.first()}, not another page or a car control."
        }
        if (
            isDrivePageRequest(request) &&
                !Regex("^open (drive|map|navigation) (screen|page|menu)$")
                    .matches(c.trim().trimEnd('.', '!'))
        )
            return "This is only a request to view Drive/map/navigation, not to route somewhere or change the trip. Return a Drive page command."
        if (
            missingActionFeedback(request)?.startsWith("The request explicitly opens") == true &&
                !Regex("^(?:open|show|go to|switch to) .*(?:screen|menu|page)$").matches(c.trim())
        )
            return "The request opens a screen, not a vehicle control. Return the supported screen command."
        if (Regex("^(?:i'm|i am) (?:feeling )?not (?:hot|cold|warm|chilly)$").matches(q))
            return "This is a negated comfort statement, not a request to change controls."
        val comfort =
            Regex("^(?:i'm|i am) (?:feeling |too )?(cold|chilly|hot|warm)$").matchEntire(q)
        if (comfort != null) {
            val delta = if (comfort.groupValues[1] in listOf("cold", "chilly")) 1 else -1
            val target = (state.driverTemp + delta).coerceIn(60, 86)
            val expected =
                state.copy(
                    driverTemp = target,
                    passengerTemp = if (state.sync) target else state.passengerTemp,
                )
            if (apply(command, state)?.state != expected)
                return "Comfort means one degree ${if(delta>0)"warmer" else "cooler"} for the driver, or both sides only when sync is enabled."
        }
        val group =
            when {
                Regex("\\b(?:all (?:of )?(?:my |the )?windows|all (?:of )?them)\\b")
                    .containsMatchIn(q) && q.contains("window") -> "all windows"
                Regex("\\bfront windows\\b").containsMatchIn(q) -> "front windows"
                Regex("\\b(?:back|rear) windows\\b").containsMatchIn(q) -> "rear windows"
                else -> null
            }
        if (group != null && c.contains("window") && !c.contains(group))
            return "The request targets $group, not a single window or another group."
        if (
            q.contains("my seat") &&
                !q.contains("passenger") &&
                !q.contains("both") &&
                c.contains("seat") &&
                !c.contains("driver")
        )
            return "My seat means the driver seat only; preserve the passenger setting."
        if (
            q.startsWith("what ") &&
                q.contains("music") &&
                Regex("\\b(play|have|available)\\b").containsMatchIn(q)
        )
            return "This asks for available music choices from the catalog, not an action or a screen change."
        return null
    }

    data class Result(val state: VehicleState, val reply: String)

    fun apply(text: String, v: VehicleState): Result? {
        val c =
            text
                .lowercase()
                .replace('’', '\'')
                .trim()
                .trimEnd('.', '!', '?')
                .replace(Regex("^(?:hey sima[, ]+)?(?:please |can you |could you )?"), "")
                .removeSuffix(" please")
                .replace("the ", "")
                .replace("driver's", "driver")
                .replace("passenger's", "passenger")
                .replace(Regex("\\b(driver|passenger) (front|rear) windows\\b"), "$1 $2 window")
        fun result(s: VehicleState, message: String) = Result(s, message)
        if (c in setOf("lock doors", "unlock doors"))
            return result(
                v.copy(locked = c == "lock doors"),
                "Doors ${if(c=="lock doors")"locked" else "unlocked"}.",
            )
        Regex(
                "^(increase|decrease) (driver|passenger|cabin) temperature(?: by ([0-9]{1,2}) degrees Fahrenheit)?$",
                RegexOption.IGNORE_CASE,
            )
            .matchEntire(c)
            ?.let {
                val zone = it.groupValues[2]
                val amount = it.groupValues[3].toIntOrNull() ?: 1
                if (amount !in 1..26)
                    return result(
                        v,
                        "Choose a temperature change between 1 and 26 degrees Fahrenheit.",
                    )
                val delta = if (it.groupValues[1] == "increase") amount else -amount
                val current = if (zone == "passenger") v.passengerTemp else v.driverTemp
                val target = (current + delta).coerceIn(60, 86)
                if (target == current)
                    return result(
                        v,
                        "The $zone temperature is already at the ${if(delta>0)"maximum" else "minimum"} of $current degrees Fahrenheit.",
                    )
                val next =
                    if (zone == "cabin" || v.sync)
                        v.copy(driverTemp = target, passengerTemp = target)
                    else if (zone == "passenger") v.copy(passengerTemp = target)
                    else v.copy(driverTemp = target)
                return result(next, "$zone temperature set to $target degrees Fahrenheit.")
            }
        Regex("^(?:set )?fan(?: speed)? to ([0-9]+)$").matchEntire(c)?.let {
            val n =
                it.groupValues[1].toIntOrNull()
                    ?: return result(v, "Choose a fan speed from zero to seven.")
            return if (n in 0..7) result(v.copy(fan = n, auto = false), "Fan speed set to $n.")
            else result(v, "Choose a fan speed from zero to seven.")
        }
        Regex(
                "^(open|close|lower|raise|set) (all windows|front windows|rear windows|windows|my window|driver(?: front| rear)? window|passenger(?: front| rear)? window)(?: to ([0-9]{1,3})(?: percent|%)?)?$"
            )
            .matchEntire(c)
            ?.let {
                if (it.groupValues[1] == "set" && it.groupValues[3].isBlank()) return null
                val n =
                    it.groupValues[3].toIntOrNull()
                        ?: if (it.groupValues[1] in listOf("open", "lower")) 100 else 0
                if (n !in 0..100) return result(v, "Choose a window opening from 0 to 100 percent.")
                val target = it.groupValues[2]
                val index =
                    when (target) {
                        "my window",
                        "driver window",
                        "driver front window" -> 0
                        "passenger window",
                        "passenger front window" -> 1
                        "driver rear window" -> 2
                        "passenger rear window" -> 3
                        else -> -1
                    }
                val values =
                    v.windowOpenings.mapIndexed { i, x ->
                        val selected =
                            when (target) {
                                "front windows" -> i < 2
                                "rear windows" -> i >= 2
                                else -> index < 0 || i == index
                            }
                        if (selected) n else x
                    }
                return result(
                    v.copy(windowOpenings = values, windows = values.average().toInt()),
                    "$target set to $n percent open.",
                )
            }
        Regex(
                "^(?:set )?(driver|passenger|cabin)? ?temperature to ([0-9]{1,3})(?: degrees)?(?: (fahrenheit|celsius))?$"
            )
            .matchEntire(c)
            ?.let {
                val raw = it.groupValues[2].toInt()
                val n = if (it.groupValues[3] == "celsius") (raw * 9f / 5 + 32).toInt() else raw
                if (n !in 60..86)
                    return result(v, "Choose a temperature between 60 and 86 degrees Fahrenheit.")
                val zone = it.groupValues[1].ifBlank { "cabin" }
                return result(
                    if (zone == "cabin" || v.sync) v.copy(driverTemp = n, passengerTemp = n)
                    else if (zone == "driver") v.copy(driverTemp = n)
                    else v.copy(passengerTemp = n),
                    "$zone temperature set to $n degrees Fahrenheit.",
                )
            }
        Regex("^(increase|decrease) (driver|passenger|both) seat heating$").matchEntire(c)?.let {
            val zone = it.groupValues[2]
            val delta = if (it.groupValues[1] == "increase") 1 else -1
            val next =
                v.copy(
                    driverHeat =
                        if (zone != "passenger") (v.driverHeat + delta).coerceIn(0, 3)
                        else v.driverHeat,
                    passengerHeat =
                        if (zone != "driver") (v.passengerHeat + delta).coerceIn(0, 3)
                        else v.passengerHeat,
                )
            fun level(n: Int) = listOf("off", "low", "medium", "high")[n]
            val description =
                if (zone == "both")
                    "Driver seat heating ${level(next.driverHeat)}; passenger seat heating ${level(next.passengerHeat)}."
                else
                    "$zone seat heating ${level(if(zone=="driver")next.driverHeat else next.passengerHeat)}."
            return result(
                next,
                if (next == v)
                    "Already at the ${if(delta>0)"maximum" else "minimum"} seat heating level. $description"
                else description,
            )
        }
        Regex(
                "^(?:set )?(driver|passenger|both) seat heat(?:ing|er)? to (off|low|medium|high|[0-9]+)$"
            )
            .matchEntire(c)
            ?.let {
                val n =
                    mapOf("off" to 0, "low" to 1, "medium" to 2, "high" to 3)[it.groupValues[2]]
                        ?: it.groupValues[2].toIntOrNull()
                        ?: return null
                if (n !in 0..3) return result(v, "Choose seat heating from zero to three.")
                return result(
                    if (it.groupValues[1] == "both") v.copy(driverHeat = n, passengerHeat = n)
                    else if (it.groupValues[1] == "driver") v.copy(driverHeat = n)
                    else v.copy(passengerHeat = n),
                    "${it.groupValues[1]} seat heating set to $n.",
                )
            }
        if (
            c in
                setOf(
                    "turn on low beams",
                    "switch to low beams",
                    "set headlights to low beams",
                    "low beams",
                )
        )
            return result(
                v.copy(headlights = "On", highBeams = false),
                "Low beams on; high beams off.",
            )
        // Accept explicit lighting targets only; questions and compound commands cannot act.
        val lightPattern = "(high beams?|high-beams?|fog lights?|fog lamps?)"
        val lightMatch =
            Regex("^(?:set )?$lightPattern to (on|off)$").matchEntire(c)
                ?: Regex("^(?:turn|switch) $lightPattern (on|off)$").matchEntire(c)
        if (lightMatch != null) {
            val high = lightMatch.groupValues[1].startsWith("high")
            val on = lightMatch.groupValues[2] == "on"
            return result(
                if (high) v.copy(highBeams = on) else v.copy(fogLights = on),
                "${if(high)"High beams" else "Fog lights"} ${if(on)"on" else "off"}.",
            )
        }
        Regex("^(?:set )?(headlights|wipers) to (auto|on|off)$").matchEntire(c)?.let {
            val mode = it.groupValues[2].replaceFirstChar { x -> x.uppercase() }
            return result(
                if (it.groupValues[1] == "headlights")
                    v.copy(headlights = mode, highBeams = if (mode == "Off") false else v.highBeams)
                else v.copy(wipers = mode),
                "${it.groupValues[1]} set to $mode.",
            )
        }
        Regex(
                "^(open|close) (charge port|charging port|charger port|front trunk|frunk|rear trunk|trunk)$"
            )
            .matchEntire(c)
            ?.let {
                val on = it.groupValues[1] == "open"
                val target = it.groupValues[2]
                if (target.endsWith("port") && !on && v.charging)
                    return result(v, "Disconnect charging before closing the charge port.")
                val next =
                    when (target) {
                        "front trunk",
                        "frunk" -> v.copy(frontTrunk = on)
                        "rear trunk",
                        "trunk" -> v.copy(rearTrunk = on)
                        else -> v.copy(chargePortOpen = on)
                    }
                return result(next, "$target ${if(on)"opened" else "closed"}.")
            }
        Regex("^(?:turn|switch) (on|off) (.+)$").matchEntire(c)?.let {
            val on = it.groupValues[1] == "on"
            val target = it.groupValues[2]
            val next =
                when (target) {
                    "ac",
                    "a/c",
                    "air conditioning",
                    "cooling" -> v.copy(ac = on, fan = if (on) v.fan.coerceAtLeast(1) else v.fan)
                    "front defrost",
                    "defrost" -> v.copy(defrost = on)
                    "rear defogger",
                    "rear defrost",
                    "defogger" -> v.copy(defogger = on)
                    "heated steering wheel",
                    "heated wheel",
                    "steering wheel heating" -> v.copy(wheelHeat = on)
                    "driver seat heating",
                    "driver seat heater",
                    "my seat heating" -> v.copy(driverHeat = if (on) 1 else 0)
                    "passenger seat heating",
                    "passenger seat heater" -> v.copy(passengerHeat = if (on) 1 else 0)
                    "automatic climate",
                    "auto climate" -> v.copy(auto = on)
                    "both seat heating",
                    "both seat heaters" ->
                        v.copy(driverHeat = if (on) 1 else 0, passengerHeat = if (on) 1 else 0)
                    "recirculation",
                    "recirculate" -> v.copy(recirculate = on)
                    "climate sync",
                    "sync" ->
                        v.copy(
                            sync = on,
                            passengerTemp = if (on) v.driverTemp else v.passengerTemp,
                            passengerAirflow = if (on) v.driverAirflow else v.passengerAirflow,
                        )
                    "headlights" ->
                        v.copy(
                            headlights = if (on) "On" else "Off",
                            highBeams = if (on) v.highBeams else false,
                        )
                    "high beams" -> v.copy(highBeams = on)
                    "fog lights" -> v.copy(fogLights = on)
                    "wipers" -> v.copy(wipers = if (on) "On" else "Off")
                    else -> return null
                }
            return result(next, "$target ${if(on)"on" else "off"}.")
        }
        Regex("^(?:set )?(driver|passenger|cabin) airflow to (face|feet)$").matchEntire(c)?.let {
            val direction = it.groupValues[2].replaceFirstChar { x -> x.uppercase() }
            val zone = it.groupValues[1]
            val next =
                if (zone == "cabin" || v.sync)
                    v.copy(driverAirflow = direction, passengerAirflow = direction)
                else if (zone == "driver") v.copy(driverAirflow = direction)
                else v.copy(passengerAirflow = direction)
            return result(next, "$zone airflow directed to ${it.groupValues[2]}.")
        }
        return null
    }
}
