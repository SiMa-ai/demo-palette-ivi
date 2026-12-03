package ai.sima.companion

import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp

val Ink = Color(0xFFF5F0E7)
val Muted = Color(0xFFC4BAB0)
val Amber = Color(0xFFF3B260)
val Ground = Color(0xFF1C1918)
val Panel = Color(0xFF272321)
val Lavender = Color(0xFFD1CEE6)
val Green = Color(0xFFC0E8DB)
val Hairline = Color(0xFF655749)
@OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)
private val BrandFont =
    FontFamily(
        Font(
            R.font.tasa_orbiter,
            FontWeight.Normal,
            variationSettings = FontVariation.Settings(FontVariation.weight(400)),
        ),
        Font(
            R.font.tasa_orbiter,
            FontWeight.Medium,
            variationSettings = FontVariation.Settings(FontVariation.weight(500)),
        ),
        Font(
            R.font.tasa_orbiter,
            FontWeight.SemiBold,
            variationSettings = FontVariation.Settings(FontVariation.weight(600)),
        ),
    )

private val DisplayFont = FontFamily(Font(R.font.michroma, FontWeight.Normal))

@Composable
fun NeatRideTheme(content: @Composable () -> Unit) {
    val scheme =
        darkColorScheme(
            primary = Amber,
            onPrimary = Ground,
            surface = Ground,
            onSurface = Ink,
            surfaceVariant = Panel,
            onSurfaceVariant = Muted,
            secondary = Lavender,
            onSecondary = Ground,
            outline = Hairline,
            error = Color(0xFFFFB4AB),
            background = Ground,
            onBackground = Ink,
        )
    fun role(
        size: Int,
        ratio: Float,
        weight: FontWeight = FontWeight.Normal,
        tracking: Float = 0f,
    ) =
        TextStyle(
            fontFamily = BrandFont,
            fontSize = size.sp,
            lineHeight = (size * ratio).sp,
            fontWeight = weight,
            letterSpacing = tracking.em,
        )
    fun heading(size: Int) =
        TextStyle(
            fontFamily = DisplayFont,
            fontSize = size.sp,
            lineHeight = (size * 1.35f).sp,
            fontWeight = FontWeight.Normal,
            letterSpacing = (-.02f).em,
        )
    MaterialTheme(
        colorScheme = scheme,
        typography =
            Typography(
                displayLarge = role(76, 1.1f, FontWeight.Medium, -.02f),
                headlineLarge = heading(30),
                headlineMedium = heading(24),
                headlineSmall = heading(20),
                titleLarge = role(23, 1.25f, FontWeight.Medium, -.01f),
                titleMedium = role(18, 1.3f, FontWeight.Medium),
                bodyLarge = role(17, 1.5f),
                bodyMedium = role(15, 1.5f),
                bodySmall = role(13, 1.5f),
                labelLarge = role(14, 1.3f, FontWeight.Medium),
                labelMedium = role(13, 1.3f, FontWeight.Medium),
                labelSmall = role(12, 1.3f, FontWeight.Medium),
            ),
        content = content,
    )
}
