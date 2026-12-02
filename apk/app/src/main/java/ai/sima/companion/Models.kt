package ai.sima.companion

import java.net.URI

enum class Page(val label: String) {
    HOME("Home"),
    DRIVE("Drive"),
    CLIMATE("Climate"),
    VEHICLE("Vehicle"),
    MUSIC("Music"),
    SETTINGS("Settings"),
}

enum class Function(val label: String, val wire: String) {
    ASSISTANT("Palette IVI", "assistant"),
    LOOK("Look Around", "vision"),
    PARKING("Parking Assist", "learning"),
}

data class VehicleState(
    val driverTemp: Int = 70,
    val passengerTemp: Int = 72,
    val fan: Int = 3,
    val driverAirflow: String = "Face",
    val passengerAirflow: String = "Face",
    val auto: Boolean = true,
    val ac: Boolean = true,
    val sync: Boolean = false,
    val recirculate: Boolean = false,
    val defrost: Boolean = false,
    val defogger: Boolean = false,
    val driverHeat: Int = 1,
    val passengerHeat: Int = 2,
    val wheelHeat: Boolean = false,
    val locked: Boolean = true,
    val windows: Int = 0,
    val windowOpenings: List<Int> = listOf(0, 0, 0, 0),
    val frontTrunk: Boolean = false,
    val rearTrunk: Boolean = false,
    val headlights: String = "Auto",
    val wipers: String = "Auto",
    val highBeams: Boolean = false,
    val fogLights: Boolean = false,
    val chargeLimit: Int = 80,
    val chargePortOpen: Boolean = false,
    val charging: Boolean = false,
    val scheduledCharging: Boolean = false,
    val batteryPercent: Int = 78,
    val rangeMiles: Int = 194,
    val batteryStatus: String = "Normal",
    val tirePressuresPsi: List<Int> = listOf(35, 35, 36, 36),
    val tirePressureStatus: String = "Normal",
    val tireCondition: String = "Inspection required",
    val washerFluidStatus: String = "Low",
    val serviceDueMiles: Int = 5000,
    val serviceDueMonths: Int = 6,
) {
    val attentionItems: List<String>
        get() = buildList {
            if (washerFluidStatus == "Low") add("Washer fluid is low; refill it.")
            if (tireCondition != "Normal") add("Tire condition requires a visual inspection.")
            if (tirePressureStatus != "Normal")
                add("Tire pressure needs attention: $tirePressureStatus.")
            if (batteryStatus != "Normal") add("Battery needs attention: $batteryStatus.")
            if (serviceDueMiles <= 0 || serviceDueMonths <= 0) add("Scheduled service is due.")
        }

    fun rejectTransition(next: VehicleState, parked: Boolean): String? {
        if (!parked) {
            val target =
                when {
                    !chargePortOpen && next.chargePortOpen -> "the charge port"
                    !frontTrunk && next.frontTrunk -> "the front trunk"
                    !rearTrunk && next.rearTrunk -> "the rear trunk"
                    else -> null
                }
            if (target != null)
                return "I can't open $target while the car is driving or out of Park. Stop and shift to Park first."
            if (!charging && next.charging)
                return "Stop and shift to Park before connecting the charger."
        }
        if (charging && chargePortOpen && !next.chargePortOpen)
            return "Disconnect charging before closing the charge port."
        return null
    }

    val drivingBlockReason: String?
        get() =
            when {
                frontTrunk -> "Close the front trunk before driving."
                rearTrunk -> "Close the rear trunk before driving."
                charging -> "Disconnect the charging cable before driving."
                chargePortOpen -> "Close the charge port before driving."
                else -> null
            }

    fun temperature(driver: Boolean, delta: Int): VehicleState {
        val next = ((if (driver) driverTemp else passengerTemp) + delta).coerceIn(60, 86)
        return if (sync) copy(driverTemp = next, passengerTemp = next)
        else if (driver) copy(driverTemp = next) else copy(passengerTemp = next)
    }
}

data class ChatMessage(val user: Boolean, val text: String, val timings: String = "")

fun normalizeEndpoint(value: String): String {
    val uri = URI(value.trim())
    require(
        uri.scheme in listOf("http", "https") &&
            !uri.host.isNullOrBlank() &&
            uri.userInfo == null &&
            uri.rawQuery == null &&
            uri.rawFragment == null &&
            uri.path.orEmpty() in listOf("", "/")
    ) {
        "Enter a server address such as http://modalix.local:5001"
    }
    require(uri.port == -1 || uri.port in 1..65535) { "Invalid server port" }
    return value.trim().trimEnd('/')
}

fun localFunction(text: String): Function? =
    when (text.trim().lowercase().trimEnd('.', '!', '?')) {
        "look around",
        "look around please",
        "start look around" -> Function.LOOK
        "parking assist",
        "help me park",
        "start parking assist",
        "parking occupancy",
        "start parking occupancy" -> Function.PARKING
        "back to driving",
        "stop looking around",
        "stop parking assist",
        "car assistant",
        "codriver" -> Function.ASSISTANT
        else -> null
    }
