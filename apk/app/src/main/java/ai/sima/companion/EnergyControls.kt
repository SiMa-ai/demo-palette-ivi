package ai.sima.companion

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.*
import kotlin.math.roundToInt

@Composable
internal fun EnergyControls(m: CockpitModel) {
    val v = m.vehicle
    val target = animateFloatAsState(v.chargeLimit / 100f, label = "Target charge")
    val flow = rememberFlowPhase(v.charging && !v.scheduledCharging, m.reduceMotion)
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
            Column(Modifier.weight(1f)) {
                Text("Battery", style = MaterialTheme.typography.labelLarge, color = Muted)
                Text(
                    "${v.batteryPercent}%",
                    style =
                        MaterialTheme.typography.headlineLarge.copy(fontFeatureSettings = "tnum"),
                )
            }
            Column(horizontalAlignment = Alignment.End) {
                Text("Estimated range", style = MaterialTheme.typography.labelLarge, color = Muted)
                Text(
                    "${v.rangeMiles} mi",
                    style =
                        MaterialTheme.typography.headlineMedium.copy(fontFeatureSettings = "tnum"),
                )
            }
        }
        Canvas(
            Modifier.fillMaxWidth().height(112.dp).semantics {
                contentDescription =
                    "Battery ${v.batteryPercent} percent. Target ${v.chargeLimit} percent."
            }
        ) {
            val w = size.width - 10.dp.toPx()
            val h = size.height * .78f
            val gap = 4.dp.toPx()
            val inset = 8.dp.toPx()
            drawRoundRect(
                Hairline,
                size = Size(w, h),
                cornerRadius = CornerRadius(10.dp.toPx()),
                style = Stroke(1.dp.toPx()),
            )
            drawRoundRect(
                Hairline,
                topLeft = Offset(w + 3.dp.toPx(), h * .3f),
                size = Size(6.dp.toPx(), h * .4f),
                cornerRadius = CornerRadius(2.dp.toPx()),
            )
            val cw = (w - inset * 2 - gap * 9) / 10
            for (i in 0..9) {
                val fill = (v.batteryPercent / 10f - i).coerceIn(0f, 1f)
                val x = inset + i * (cw + gap)
                drawRoundRect(
                    Panel,
                    topLeft = Offset(x, inset),
                    size = Size(cw, h - inset * 2),
                    cornerRadius = CornerRadius(3.dp.toPx()),
                )
                if (fill > 0)
                    drawRoundRect(
                        Green.copy(alpha = .8f),
                        topLeft = Offset(x, inset),
                        size = Size(cw * fill, h - inset * 2),
                        cornerRadius = CornerRadius(3.dp.toPx()),
                    )
            }
            val tx = w * target.value
            drawLine(Amber, Offset(tx, 0f), Offset(tx, h + 8.dp.toPx()), 2.dp.toPx())
            if (v.charging) {
                drawLine(
                    Amber.copy(alpha = .8f),
                    Offset(0f, size.height - 3.dp.toPx()),
                    Offset(w * v.batteryPercent / 100f, size.height - 3.dp.toPx()),
                    3.dp.toPx(),
                    pathEffect =
                        PathEffect.dashPathEffect(
                            floatArrayOf(18.dp.toPx(), 10.dp.toPx()),
                            flow.value * 28.dp.toPx(),
                        ),
                )
            }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Icon(
                if (v.charging) CoIcons.Charge else Icons.Outlined.Power,
                null,
                tint = if (v.charging) Green else Muted,
            )
            Text(
                if (!v.charging) "Not plugged in"
                else if (v.chargeLimit <= 78) "Target reached"
                else if (v.scheduledCharging) "Scheduled · 11 PM–7 AM" else "Charging",
                Modifier.padding(start = 12.dp).weight(1f),
                style = MaterialTheme.typography.titleMedium,
            )
            TextButton({ m.toggleCharging() }) { Text(if (v.charging) "Disconnect" else "Connect") }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Icon(CoIcons.Charge, null, tint = if (v.chargePortOpen) Amber else Muted)
            Text(
                "Charge port · ${if(v.chargePortOpen)"Open" else "Closed"}",
                Modifier.padding(start = 12.dp).weight(1f),
                style = MaterialTheme.typography.titleMedium,
            )
            TextButton({ m.toggleChargePort() }, enabled = !v.charging) {
                Text(if (v.chargePortOpen) "Close port" else "Open port")
            }
        }
        HorizontalDivider(color = Hairline, thickness = .5.dp)
        Row(Modifier.fillMaxWidth()) {
            Text("Charge limit", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            Text(
                "${v.chargeLimit}%",
                color = Amber,
                style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum"),
            )
        }
        SlimSlider(
            v.chargeLimit.toFloat(),
            { n -> m.update { it.copy(chargeLimit = n.roundToInt()) } },
            Modifier.fillMaxWidth().semantics { contentDescription = "Target charge limit" },
            valueRange = 50f..100f,
            steps = 9,
        )
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Off-peak charging", style = MaterialTheme.typography.titleMedium)
                Text("11 PM–7 AM", style = MaterialTheme.typography.bodySmall, color = Muted)
            }
            Switch(
                v.scheduledCharging,
                { m.update { it.copy(scheduledCharging = !it.scheduledCharging) } },
                Modifier.semantics { contentDescription = "Off-peak charging" },
            )
        }
    }
}
