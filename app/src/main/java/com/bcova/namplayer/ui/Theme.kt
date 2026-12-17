package com.bcova.namplayer.ui

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.bcova.namplayer.R

/**
 * "Studio": a calm, near-black look with one amber accent.
 * Inter for text, Space Grotesk for headings (both SIL Open Font License, see /licenses).
 */
object Studio {
    val Ground = Color(0xFF0B0B0D) // page background
    val Panel = Color(0xFF151518) // cards and rows
    val PanelHigh = Color(0xFF1C1C20) // raised: sheets, mini player
    val Line = Color(0xFF232328) // borders, tracks
    val Ink = Color(0xFFF2F2F0) // main text
    val Muted = Color(0xFF9A9AA1) // secondary text (passes 4.5:1 on Ground and Panel)
    val Amber = Color(0xFFFFB224) // the one accent
    val AmberDeep = Color(0xFF2A2412) // amber-tinted tiles
    val Green = Color(0xFF3DD68C) // meters, "in tune"
    val GreenDeep = Color(0xFF132A1E)
    val Blue = Color(0xFF8FB3FF) // cabinets / IRs
    val BlueDeep = Color(0xFF1C1F26)
    val Heart = Color(0xFFFF6B6B)
    val Danger = Color(0xFFFF5A4E)
}

@OptIn(ExperimentalTextApi::class)
private fun variable(res: Int, weight: Int) =
    Font(res, FontWeight(weight), variationSettings = FontVariation.Settings(FontVariation.weight(weight)))

val InterFamily = FontFamily(
    variable(R.font.inter, 400),
    variable(R.font.inter, 500),
    variable(R.font.inter, 600),
    variable(R.font.inter, 700),
)

val GroteskFamily = FontFamily(
    variable(R.font.space_grotesk, 500),
    variable(R.font.space_grotesk, 600),
    variable(R.font.space_grotesk, 700),
)

private val Colors = darkColorScheme(
    primary = Studio.Amber,
    onPrimary = Studio.Ground,
    primaryContainer = Studio.AmberDeep,
    onPrimaryContainer = Studio.Amber,
    secondary = Studio.Blue,
    onSecondary = Studio.Ground,
    tertiary = Studio.Heart,
    error = Studio.Danger,
    onError = Studio.Ground,
    background = Studio.Ground,
    onBackground = Studio.Ink,
    surface = Studio.Ground,
    onSurface = Studio.Ink,
    surfaceVariant = Studio.Line,
    onSurfaceVariant = Studio.Muted,
    surfaceContainerLowest = Studio.Ground,
    surfaceContainerLow = Studio.Panel,
    surfaceContainer = Studio.Panel,
    surfaceContainerHigh = Studio.PanelHigh,
    surfaceContainerHighest = Color(0xFF25252A),
    outline = Color(0xFF34343B),
    outlineVariant = Studio.Line,
)

private val base = Typography()

private val Type = Typography(
    displaySmall = base.displaySmall.copy(fontFamily = GroteskFamily, fontWeight = FontWeight.Bold, letterSpacing = (-0.02).em),
    headlineLarge = base.headlineLarge.copy(fontFamily = GroteskFamily, fontWeight = FontWeight.Bold, letterSpacing = (-0.02).em),
    headlineMedium = base.headlineMedium.copy(fontFamily = GroteskFamily, fontWeight = FontWeight.Bold, letterSpacing = (-0.02).em),
    headlineSmall = base.headlineSmall.copy(fontFamily = GroteskFamily, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.01).em),
    titleLarge = base.titleLarge.copy(fontFamily = GroteskFamily, fontWeight = FontWeight.SemiBold),
    titleMedium = base.titleMedium.copy(fontFamily = InterFamily, fontWeight = FontWeight.SemiBold),
    titleSmall = base.titleSmall.copy(fontFamily = InterFamily, fontWeight = FontWeight.SemiBold, fontSize = 15.sp),
    bodyLarge = base.bodyLarge.copy(fontFamily = InterFamily),
    bodyMedium = base.bodyMedium.copy(fontFamily = InterFamily),
    bodySmall = base.bodySmall.copy(fontFamily = InterFamily, fontSize = 12.sp),
    labelLarge = base.labelLarge.copy(fontFamily = InterFamily, fontWeight = FontWeight.SemiBold),
    labelMedium = base.labelMedium.copy(fontFamily = InterFamily, fontWeight = FontWeight.Medium),
    labelSmall = base.labelSmall.copy(fontFamily = InterFamily, fontWeight = FontWeight.SemiBold),
)

/** Small all-caps section label ("SIGNAL CHAIN"). */
val SectionLabel = TextStyle(
    fontFamily = InterFamily,
    fontWeight = FontWeight.SemiBold,
    fontSize = 11.sp,
    letterSpacing = 0.08.em,
    color = Studio.Muted,
)

private val Corners = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(16.dp),
    extraLarge = RoundedCornerShape(24.dp),
)

@Composable
fun AmpfieldTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = Colors, typography = Type, shapes = Corners, content = content)
}
