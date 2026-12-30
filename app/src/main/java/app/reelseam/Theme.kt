// SPDX-License-Identifier: GPL-3.0-or-later
package app.reelseam

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Height is shown by lighter surfaces and thin borders, never by shadows. */
object ReelColors {
    val Canvas = Color(0xFF07080A)
    val Surface = Color(0xFF0D0D0D)
    val SurfaceElevated = Color(0xFF101111)
    val SurfaceCard = Color(0xFF121212)

    val Hairline = Color(0xFF242728)
    /** For what is active. White with 16 %. */
    val HairlineStrong = Color(0x29FFFFFF)

    /** Only for the one main action on the screen. */
    val Primary = Color(0xFFFFFFFF)
    val OnPrimary = Color(0xFF000000)

    val Ink = Color(0xFFF4F4F6)
    val Body = Color(0xFFCDCDCD)
    val Mute = Color(0xFF9C9C9D)
    val Ash = Color(0xFF6A6B6C)
    val Stone = Color(0xFF434345)

    // Only for the timeline, badges and warnings, never for buttons.
    val AccentBlue = Color(0xFF57C1FF)
    val AccentRed = Color(0xFFFF6161)
    val AccentGreen = Color(0xFF59D499)
    val AccentYellow = Color(0xFFFFC533)

    // Only on the first screen.
    val StripeLight = Color(0xFFFF5757)
    val StripeDark = Color(0xFFA1131A)
}

private val Inter = FontFamily(Font(R.font.inter_regular, FontWeight.Normal), Font(R.font.inter_medium, FontWeight.Medium))

private fun TextStyle.inter(size: TextUnit = fontSize, line: TextUnit = lineHeight, spacing: TextUnit = letterSpacing, weight: FontWeight? = fontWeight) =
    // ss03: round quotes and commas.
    copy(fontFamily = Inter, fontFeatureSettings = "calt, kern, liga, ss03", fontSize = size, lineHeight = line, letterSpacing = spacing, fontWeight = weight)

// Without colors: a style with a color of its own would win over that of a button.
private val ReelTypography = Typography().run {
    Typography(
        displayLarge.inter(), displayMedium.inter(), displaySmall.inter(), headlineLarge.inter(), headlineMedium.inter(),
        headlineSmall = headlineSmall.inter(20.sp, 28.sp, 0.2.sp, FontWeight.Medium),
        titleLarge = titleLarge.inter(20.sp, 28.sp, 0.2.sp, FontWeight.Medium),
        titleMedium = titleMedium.inter(16.sp, 22.sp, 0.2.sp, FontWeight.Medium),
        titleSmall = titleSmall.inter(14.sp, 20.sp, 0.2.sp, FontWeight.Medium),
        bodyLarge = bodyLarge.inter(16.sp, 24.sp, 0.sp),
        bodyMedium = bodyMedium.inter(14.sp, 20.sp, 0.sp),
        bodySmall = bodySmall.inter(12.sp, 16.sp, 0.2.sp),
        labelLarge = labelLarge.inter(14.sp, 20.sp, 0.2.sp, FontWeight.Medium),
        labelMedium = labelMedium.inter(13.sp, 18.sp, 0.1.sp, FontWeight.Normal),
        labelSmall = labelSmall.inter(11.sp, 16.sp, 0.2.sp, FontWeight.Normal),
    )
}

private val ReelShapes = Shapes(RoundedCornerShape(4.dp), RoundedCornerShape(6.dp), RoundedCornerShape(8.dp), RoundedCornerShape(10.dp), RoundedCornerShape(16.dp))

private val Colors = ReelColors.run {
    darkColorScheme(
        primary = Primary, onPrimary = OnPrimary, primaryContainer = Hairline, onPrimaryContainer = Ink,
        secondary = AccentBlue, onSecondary = OnPrimary, secondaryContainer = Hairline, onSecondaryContainer = Ink,
        tertiary = AccentYellow, onTertiary = OnPrimary,
        background = Canvas, onBackground = Ink, surface = Surface, onSurface = Ink, surfaceVariant = SurfaceElevated, onSurfaceVariant = Mute,
        surfaceContainerLowest = Canvas, surfaceContainerLow = Surface, surfaceContainer = SurfaceElevated, surfaceContainerHigh = SurfaceElevated,
        surfaceContainerHighest = SurfaceCard, inverseSurface = Ink, inverseOnSurface = Canvas,
        outline = Stone, outlineVariant = Hairline,
        // Not transparent, as messages lie over the controls.
        error = AccentRed, onError = OnPrimary, errorContainer = Color(0xFF311A1A), onErrorContainer = Ink,
    )
}

/** Always dark: a bright surround makes it harder to judge a picture. */
@Composable
fun AppTheme(content: @Composable () -> Unit) = MaterialTheme(Colors, ReelShapes, ReelTypography, content)
