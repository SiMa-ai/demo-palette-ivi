package ai.sima.companion

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.unit.*

/** Render the original supplied emblem without recoloring or reshaping it. */
@Composable
fun NeatRideArtwork(width: Dp, height: Dp) {
    val brand = ImageBitmap.imageResource(R.drawable.neatride_original_transparent)
    Canvas(Modifier.width(width).height(height)) {
        val h = size.width * 505f / 1300f
        drawImage(
            brand,
            srcOffset = IntOffset(200, 25),
            srcSize = IntSize(1300, 505),
            dstOffset = IntOffset(0, ((size.height - h) / 2).toInt()),
            dstSize = IntSize(size.width.toInt(), h.toInt()),
            filterQuality = FilterQuality.High,
        )
    }
}

/** Same approved lettering and byline relationship at every presentation size. */
@Composable
fun NeatRideWordmark(scale: Float = 1f) {
    val context = LocalContext.current
    val wordmarkFont =
        remember(context) {
            androidx.core.content.res.ResourcesCompat.getFont(context, R.font.michroma)
        }
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Canvas(Modifier.width((220 * scale).dp).height((29 * scale).dp)) {
            val paint =
                android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                    typeface = wordmarkFont
                    textSize = (28 * scale).dp.toPx()
                    strokeWidth = (.364f * scale).dp.toPx()
                }
            // Match the original cap height; fit width without adding empty side margins.
            paint.textScaleX =
                (size.width - paint.strokeWidth * 2) / paint.measureText("Palette IVI")
            val total = paint.measureText("Palette IVI")
            val x = (size.width - total) / 2
            val y = (size.height - paint.fontMetrics.ascent - paint.fontMetrics.descent) / 2
            fun word(text: String, left: Float, color: Color) {
                paint.color = color.toArgb()
                paint.style = android.graphics.Paint.Style.STROKE
                drawContext.canvas.nativeCanvas.drawText(text, left, y, paint)
                paint.style = android.graphics.Paint.Style.FILL
                drawContext.canvas.nativeCanvas.drawText(text, left, y, paint)
            }
            word("Palette", x, Ink)
            word(" IVI", x + paint.measureText("Palette"), Amber)
        }
        Text(
            "by SiMa.ai",
            style =
                MaterialTheme.typography.bodySmall.copy(
                    fontSize = (11 * scale).sp,
                    lineHeight = (13 * scale).sp,
                ),
        )
    }
}
