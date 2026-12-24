package dev.ark.proof

import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

// Stitch Adaptive Dark Palette (ark_mobile_*)
val ArkBg = Color(0xFF14121A)
val ArkSurfaceLowest = Color(0xFF0F0D14)
val ArkSurfaceLow = Color(0xFF1C1B22)
val ArkSurface = Color(0xFF201F26)
val ArkSurfaceHigh = Color(0xFF2B2931)
val ArkSurfaceHighest = Color(0xFF36343C)

val ArkPrimary = Color(0xFFCBBEFF)
val ArkOnPrimary = Color(0xFF320A93)
val ArkPrimaryContainer = Color(0xFF6E56CF)
val ArkOnPrimaryContainer = Color(0xFFEFE8FF)

val ArkText = Color(0xFFE6E0EB)
val ArkTextDim = Color(0xFFCAC4D5)
val ArkOutline = Color(0xFF938E9E)
val ArkOutlineVariant = Color(0xFF484553)
val ArkError = Color(0xFFFFB4AB)

val ArkFontFamily = FontFamily(
    Font(R.font.inter_regular, FontWeight.Normal),
    Font(R.font.inter_medium, FontWeight.Medium),
    Font(R.font.inter_semibold, FontWeight.SemiBold),
    Font(R.font.inter_bold, FontWeight.Bold),
)

val ArkColorScheme = darkColorScheme(
    primary = ArkPrimary,
    onPrimary = ArkOnPrimary,
    primaryContainer = ArkPrimaryContainer,
    onPrimaryContainer = ArkOnPrimaryContainer,
    secondary = Color(0xFFCABFF6),
    onSecondary = Color(0xFF322A56),
    background = ArkBg,
    onBackground = ArkText,
    surface = ArkBg,
    onSurface = ArkText,
    surfaceVariant = ArkSurfaceHigh,
    onSurfaceVariant = ArkTextDim,
    outline = ArkOutline,
    outlineVariant = ArkOutlineVariant,
    error = ArkError,
)

// Body >= 14sp, subtitles 12sp
val ArkTypography = Typography(
    headlineLarge = TextStyle(fontFamily = ArkFontFamily, fontWeight = FontWeight.Bold, fontSize = 28.sp, lineHeight = 34.sp, color = ArkText),
    headlineSmall = TextStyle(fontFamily = ArkFontFamily, fontWeight = FontWeight.Bold, fontSize = 22.sp, lineHeight = 28.sp, color = ArkText),
    titleLarge = TextStyle(fontFamily = ArkFontFamily, fontWeight = FontWeight.Bold, fontSize = 20.sp, lineHeight = 26.sp, color = ArkText),
    titleMedium = TextStyle(fontFamily = ArkFontFamily, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, lineHeight = 20.sp, color = ArkText),
    bodyLarge = TextStyle(fontFamily = ArkFontFamily, fontWeight = FontWeight.Normal, fontSize = 15.sp, lineHeight = 22.sp, color = ArkText),
    bodyMedium = TextStyle(fontFamily = ArkFontFamily, fontWeight = FontWeight.Normal, fontSize = 14.sp, lineHeight = 20.sp, color = ArkText),
    bodySmall = TextStyle(fontFamily = ArkFontFamily, fontWeight = FontWeight.Normal, fontSize = 12.sp, lineHeight = 16.sp, color = ArkTextDim),
    labelLarge = TextStyle(fontFamily = ArkFontFamily, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, lineHeight = 18.sp, color = ArkText),
    labelMedium = TextStyle(fontFamily = ArkFontFamily, fontWeight = FontWeight.Medium, fontSize = 12.sp, lineHeight = 14.sp, color = ArkTextDim),
)
