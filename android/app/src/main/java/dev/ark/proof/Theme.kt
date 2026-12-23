package dev.ark.proof

import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

val ArkBg = Color(0xFF0C0A0E)
val ArkSurface = Color(0xFF16121A)
val ArkCard = Color(0xFF1F1A24)
val ArkText = Color(0xFFFFFFFF)
val ArkTextDim = Color(0xFFB2ACBA)
val ArkAccent = Color(0xFFFF3048)

val ArkFontFamily = FontFamily(
    Font(R.font.inter_regular, FontWeight.Normal),
    Font(R.font.inter_medium, FontWeight.Medium),
    Font(R.font.inter_semibold, FontWeight.SemiBold),
    Font(R.font.inter_bold, FontWeight.Bold),
)

val ArkColorScheme = darkColorScheme(
    primary = ArkAccent,
    onPrimary = ArkText,
    background = ArkBg,
    onBackground = ArkText,
    surface = ArkSurface,
    onSurface = ArkText,
    surfaceVariant = ArkCard,
    onSurfaceVariant = ArkTextDim,
)

val ArkTypography = Typography(
    headlineSmall = TextStyle(fontFamily = ArkFontFamily, fontWeight = FontWeight.Bold, fontSize = 22.sp, color = ArkText),
    titleLarge = TextStyle(fontFamily = ArkFontFamily, fontWeight = FontWeight.Bold, fontSize = 20.sp, color = ArkText),
    titleMedium = TextStyle(fontFamily = ArkFontFamily, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, color = ArkText),
    bodyLarge = TextStyle(fontFamily = ArkFontFamily, fontWeight = FontWeight.Normal, fontSize = 15.sp, color = ArkText),
    bodyMedium = TextStyle(fontFamily = ArkFontFamily, fontWeight = FontWeight.Normal, fontSize = 14.sp, color = ArkText),
    bodySmall = TextStyle(fontFamily = ArkFontFamily, fontWeight = FontWeight.Normal, fontSize = 12.sp, color = ArkTextDim),
    labelMedium = TextStyle(fontFamily = ArkFontFamily, fontWeight = FontWeight.Medium, fontSize = 12.sp, color = ArkTextDim),
)
