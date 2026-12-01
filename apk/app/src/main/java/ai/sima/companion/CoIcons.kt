package ai.sima.companion

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/** Small native pictograms, authored with a shared automotive outline grammar. */
object CoIcons {
    private fun icon(name: String, draw: PathBuilder.() -> Unit) =
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f)
            .apply {
                path(
                    fill = null,
                    stroke = SolidColor(Color.Black),
                    strokeLineWidth = 1.5f,
                    strokeLineCap = StrokeCap.Round,
                    strokeLineJoin = StrokeJoin.Round,
                    pathBuilder = draw,
                )
            }
            .build()

    // Extended proportions and soft squared corners echo the display lettering.
    private fun PathBuilder.box(l: Float, t: Float, r: Float, b: Float) {
        moveTo(l + 1.5f, t)
        lineTo(r - 1.5f, t)
        quadTo(r, t, r, t + 1.5f)
        lineTo(r, b - 1.5f)
        quadTo(r, b, r - 1.5f, b)
        lineTo(l + 1.5f, b)
        quadTo(l, b, l, b - 1.5f)
        lineTo(l, t + 1.5f)
        quadTo(l, t, l + 1.5f, t)
        close()
    }

    val Mic =
        icon("Microphone") {
            box(8f, 2f, 16f, 15f)
            moveTo(5f, 11f)
            lineTo(5f, 13f)
            curveTo(5f, 22f, 19f, 22f, 19f, 13f)
            lineTo(19f, 11f)
            moveTo(12f, 20f)
            lineTo(12f, 23f)
            moveTo(8f, 23f)
            lineTo(16f, 23f)
        }
    val Stop = icon("Stop") { box(5f, 5f, 19f, 19f) }
    val Home =
        icon("Home") {
            moveTo(3f, 10f)
            lineTo(12f, 3f)
            lineTo(21f, 10f)
            lineTo(21f, 20f)
            quadTo(21f, 21f, 20f, 21f)
            lineTo(15f, 21f)
            lineTo(15f, 14f)
            lineTo(9f, 14f)
            lineTo(9f, 21f)
            lineTo(4f, 21f)
            quadTo(3f, 21f, 3f, 20f)
            close()
        }
    val Navigation =
        icon("Navigation") {
            moveTo(12f, 2f)
            lineTo(21f, 21f)
            lineTo(12f, 17f)
            lineTo(3f, 21f)
            close()
        }
    val Car =
        icon("Vehicle") {
            // Low, flowing side profile echoes the approved NeatRide car line.
            moveTo(2f, 16f)
            lineTo(2f, 13f)
            quadTo(2f, 11f, 5f, 11f)
            curveTo(8f, 5f, 14f, 4f, 18f, 10f)
            lineTo(21f, 11f)
            quadTo(23f, 12f, 22f, 16f)
            lineTo(20f, 16f)
            moveTo(14f, 16f)
            lineTo(9f, 16f)
            moveTo(3f, 16f)
            lineTo(2f, 16f)
            moveTo(9f, 16f)
            arcTo(3f, 3f, 0f, true, true, 3f, 16f)
            arcTo(3f, 3f, 0f, true, true, 9f, 16f)
            moveTo(20f, 16f)
            arcTo(3f, 3f, 0f, true, true, 14f, 16f)
            arcTo(3f, 3f, 0f, true, true, 20f, 16f)
            moveTo(7f, 11f)
            lineTo(17f, 11f)
        }
    val Settings =
        icon("Settings") {
            moveTo(9f, 2f)
            lineTo(15f, 2f)
            lineTo(16f, 5f)
            lineTo(19f, 5f)
            lineTo(22f, 10f)
            lineTo(20f, 12f)
            lineTo(22f, 14f)
            lineTo(19f, 19f)
            lineTo(16f, 19f)
            lineTo(15f, 22f)
            lineTo(9f, 22f)
            lineTo(8f, 19f)
            lineTo(5f, 19f)
            lineTo(2f, 14f)
            lineTo(4f, 12f)
            lineTo(2f, 10f)
            lineTo(5f, 5f)
            lineTo(8f, 5f)
            close()
            box(8f, 8f, 16f, 16f)
        }
    val Music =
        icon("Music") {
            moveTo(9f, 18f)
            lineTo(9f, 5f)
            lineTo(21f, 3f)
            lineTo(21f, 16f)
            moveTo(9f, 9f)
            lineTo(21f, 7f)
            box(3f, 17f, 9f, 21f)
            box(15f, 15f, 21f, 19f)
        }
    val Lock =
        icon("Locked") {
            box(4f, 10f, 20f, 21f)
            moveTo(7f, 10f)
            lineTo(7f, 6f)
            curveTo(7f, 0f, 17f, 0f, 17f, 6f)
            lineTo(17f, 10f)
            moveTo(12f, 14f)
            lineTo(12f, 17f)
        }
    val LockOpen =
        icon("Unlocked") {
            box(4f, 10f, 20f, 21f)
            moveTo(7f, 10f)
            lineTo(7f, 6f)
            curveTo(7f, 0f, 17f, 0f, 17f, 6f)
            moveTo(12f, 14f)
            lineTo(12f, 17f)
        }
    val Charge =
        icon("Charge point") {
            box(3f, 3f, 15f, 21f)
            box(6f, 6f, 12f, 11f)
            moveTo(15f, 13f)
            lineTo(18f, 13f)
            lineTo(18f, 18f)
            curveTo(18f, 21f, 22f, 21f, 22f, 18f)
            lineTo(22f, 8f)
            lineTo(19f, 5f)
            moveTo(2f, 21f)
            lineTo(16f, 21f)
        }
    val Battery =
        icon("Battery") {
            box(2f, 6f, 20f, 18f)
            moveTo(22f, 10f)
            lineTo(22f, 14f)
            moveTo(6f, 10f)
            lineTo(6f, 14f)
            moveTo(10f, 10f)
            lineTo(10f, 14f)
            moveTo(14f, 10f)
            lineTo(14f, 14f)
        }

    private fun PathBuilder.speaker() {
        moveTo(3f, 9f)
        lineTo(7f, 9f)
        lineTo(12f, 5f)
        lineTo(12f, 19f)
        lineTo(7f, 15f)
        lineTo(3f, 15f)
        close()
    }

    val Volume =
        icon("Volume") {
            speaker()
            moveTo(16f, 8f)
            curveTo(19f, 10f, 19f, 14f, 16f, 16f)
            moveTo(19f, 5f)
            curveTo(24f, 9f, 24f, 15f, 19f, 19f)
        }
    val VolumeOff =
        icon("Muted") {
            speaker()
            moveTo(17f, 9f)
            lineTo(22f, 15f)
            moveTo(22f, 9f)
            lineTo(17f, 15f)
        }
    val Sync =
        icon("Sync") {
            moveTo(4f, 9f)
            curveTo(5f, 3f, 16f, 2f, 20f, 8f)
            moveTo(20f, 3f)
            lineTo(20f, 8f)
            lineTo(15f, 8f)
            moveTo(20f, 15f)
            curveTo(19f, 21f, 8f, 22f, 4f, 16f)
            moveTo(4f, 21f)
            lineTo(4f, 16f)
            lineTo(9f, 16f)
        }
    val Ac =
        icon("Air conditioning") {
            moveTo(12f, 2f)
            lineTo(12f, 22f)
            moveTo(3.3f, 7f)
            lineTo(20.7f, 17f)
            moveTo(3.3f, 17f)
            lineTo(20.7f, 7f)
            moveTo(9f, 4f)
            lineTo(12f, 7f)
            lineTo(15f, 4f)
            moveTo(9f, 20f)
            lineTo(12f, 17f)
            lineTo(15f, 20f)
            moveTo(4f, 11f)
            lineTo(7.7f, 9.5f)
            lineTo(7f, 5.5f)
            moveTo(17f, 18.5f)
            lineTo(16.3f, 14.5f)
            lineTo(20f, 13f)
            moveTo(4f, 13f)
            lineTo(7.7f, 14.5f)
            lineTo(7f, 18.5f)
            moveTo(17f, 5.5f)
            lineTo(16.3f, 9.5f)
            lineTo(20f, 11f)
        }
    val Recirculate =
        icon("Recirculate") {
            moveTo(3f, 18f)
            lineTo(2f, 13f)
            lineTo(6f, 7f)
            lineTo(18f, 7f)
            lineTo(22f, 13f)
            lineTo(21f, 18f)
            close()
            moveTo(7f, 14f)
            quadTo(12f, 10f, 17f, 14f)
            moveTo(14f, 11f)
            lineTo(17f, 14f)
            lineTo(14f, 16f)
        }
    val Auto =
        icon("Automatic climate") {
            moveTo(3f, 10f)
            curveTo(4f, 3f, 16f, 1f, 21f, 8f)
            moveTo(21f, 4f)
            lineTo(21f, 8f)
            lineTo(17f, 8f)
            moveTo(21f, 14f)
            curveTo(20f, 21f, 8f, 23f, 3f, 16f)
            moveTo(3f, 20f)
            lineTo(3f, 16f)
            lineTo(7f, 16f)
            moveTo(8f, 16f)
            lineTo(12f, 7f)
            lineTo(16f, 16f)
            moveTo(10f, 13f)
            lineTo(14f, 13f)
        }
    val Fan =
        icon("Fan") {
            moveTo(11f, 10f)
            curveTo(4f, 8f, 5f, 2f, 9f, 3f)
            curveTo(14f, 3f, 14f, 7f, 12f, 10f)
            moveTo(14f, 11f)
            curveTo(16f, 4f, 22f, 5f, 21f, 9f)
            curveTo(21f, 14f, 17f, 14f, 14f, 12f)
            moveTo(13f, 14f)
            curveTo(20f, 16f, 19f, 22f, 15f, 21f)
            curveTo(10f, 21f, 10f, 17f, 12f, 14f)
            moveTo(10f, 13f)
            curveTo(8f, 20f, 2f, 19f, 3f, 15f)
            curveTo(3f, 10f, 7f, 10f, 10f, 12f)
            moveTo(14f, 12f)
            arcTo(2f, 2f, 0f, true, true, 10f, 12f)
            arcTo(2f, 2f, 0f, true, true, 14f, 12f)
        }
    val FrontDefrost =
        icon("Front defrost") {
            moveTo(3f, 7f)
            quadTo(12f, 2f, 21f, 7f)
            lineTo(18f, 20f)
            lineTo(6f, 20f)
            close()
            for (x in listOf(8f, 12f, 16f)) {
                moveTo(x, 17f)
                curveTo(x + 2f, 14f, x - 2f, 13f, x, 10f)
                moveTo(x - 2f, 12f)
                lineTo(x, 10f)
                lineTo(x + 2f, 12f)
            }
        }
    val RearDefogger =
        icon("Rear defogger") {
            moveTo(3f, 5f)
            lineTo(21f, 5f)
            lineTo(21f, 20f)
            lineTo(3f, 20f)
            close()
            for (x in listOf(8f, 12f, 16f)) {
                moveTo(x, 17f)
                curveTo(x + 2f, 14f, x - 2f, 12f, x, 9f)
                moveTo(x - 2f, 11f)
                lineTo(x, 9f)
                lineTo(x + 2f, 11f)
            }
        }
    val SeatHeat =
        icon("Heated seat") {
            moveTo(4f, 4f)
            lineTo(7f, 4f)
            lineTo(9f, 15f)
            lineTo(20f, 15f)
            lineTo(20f, 18f)
            lineTo(6f, 18f)
            close()
            moveTo(7f, 18f)
            lineTo(7f, 21f)
            moveTo(18f, 18f)
            lineTo(18f, 21f)
            for (x in listOf(12f, 16f, 20f)) {
                moveTo(x, 11f)
                curveTo(x + 1.5f, 9f, x - 1.5f, 7f, x, 4f)
            }
        }
    val HeatedWheel =
        icon("Heated wheel") {
            moveTo(21f, 14f)
            arcTo(9f, 9f, 0f, true, true, 3f, 14f)
            arcTo(9f, 9f, 0f, true, true, 21f, 14f)
            moveTo(4f, 12f)
            lineTo(10f, 14f)
            lineTo(12f, 21f)
            lineTo(14f, 14f)
            lineTo(20f, 12f)
            for (x in listOf(9f, 12f, 15f)) {
                moveTo(x, 5f)
                curveTo(x + 1f, 3f, x - 1f, 2f, x, 1f)
            }
        }
    val Headlights =
        icon("Headlights") {
            moveTo(13f, 5f)
            curveTo(24f, 5f, 24f, 19f, 13f, 19f)
            close()
            for (y in listOf(6f, 10f, 14f, 18f)) {
                moveTo(2f, y)
                lineTo(9f, y)
            }
        }
    val Wipers =
        icon("Wipers") {
            moveTo(3f, 7f)
            quadTo(12f, 2f, 21f, 7f)
            lineTo(18f, 20f)
            lineTo(6f, 20f)
            close()
            moveTo(7f, 18f)
            lineTo(16f, 9f)
            moveTo(11f, 7f)
            lineTo(19f, 14f)
        }
}
