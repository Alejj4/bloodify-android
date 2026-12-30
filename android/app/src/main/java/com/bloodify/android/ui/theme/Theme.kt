package com.bloodify.android.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.bloodify.android.R

// Exact Bloodify color tokens from app/bloodify/draw/kit.blood & bar.blood
object BloodifyColors {
    val Back = Color(0xFF0A0708)
    val Bar = Color(0xFF0E0A0B)
    val Raised = Color(0xFF171213)
    val SurfaceHigh = Color(0xFF211A1C)
    val Border = Color(0x18FFFFFF)
    val Text = Color(0xFFF6F0F0)
    val Dim = Color(0xFFB5AAAC)
    val Faint = Color(0xFF8B7F81)
    val Blood = Color(0xFFE0122F)
    val Bright = Color(0xFFFF3550)
    val VeinFrom = Color(0xFF5E0716)
    val VeinTo = Color(0xFFFF3550)
    val WhiteGlass = Color(0x14FFFFFF)
    val WhiteGlassStrong = Color(0x24FFFFFF)
}

val InstrumentSerif = FontFamily(
    Font(R.font.instrument_serif, FontWeight.Normal),
    Font(R.font.instrument_serif, FontWeight.Bold)
)

val Geist = FontFamily(
    Font(R.font.geist_regular, FontWeight.Normal),
    Font(R.font.geist_medium, FontWeight.Medium),
    Font(R.font.geist_semibold, FontWeight.SemiBold),
    Font(R.font.geist_bold, FontWeight.Bold)
)

private val BloodifyDarkScheme = darkColorScheme(
    primary = BloodifyColors.Blood,
    onPrimary = Color.White,
    primaryContainer = Color(0xFF420812),
    onPrimaryContainer = Color(0xFFFFDADF),
    secondary = BloodifyColors.Bright,
    onSecondary = Color.White,
    background = BloodifyColors.Back,
    onBackground = BloodifyColors.Text,
    surface = BloodifyColors.Raised,
    onSurface = BloodifyColors.Text,
    surfaceVariant = BloodifyColors.SurfaceHigh,
    onSurfaceVariant = BloodifyColors.Dim,
    outline = BloodifyColors.Border,
    error = BloodifyColors.Bright
)

val BloodifyTypography = Typography(
    displayLarge = TextStyle(
        fontFamily = InstrumentSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 44.sp,
        lineHeight = 48.sp,
        color = Color.White
    ),
    displaySmall = TextStyle(
        fontFamily = InstrumentSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 34.sp,
        lineHeight = 38.sp,
        color = Color.White
    ),
    headlineMedium = TextStyle(
        fontFamily = InstrumentSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 28.sp,
        lineHeight = 32.sp,
        color = Color.White
    ),
    titleLarge = TextStyle(
        fontFamily = Geist,
        fontWeight = FontWeight.Bold,
        fontSize = 20.sp,
        lineHeight = 26.sp,
        color = BloodifyColors.Text
    ),
    titleMedium = TextStyle(
        fontFamily = Geist,
        fontWeight = FontWeight.SemiBold,
        fontSize = 16.sp,
        lineHeight = 22.sp,
        color = BloodifyColors.Text
    ),
    bodyLarge = TextStyle(
        fontFamily = Geist,
        fontWeight = FontWeight.Medium,
        fontSize = 15.sp,
        lineHeight = 20.sp,
        color = BloodifyColors.Text
    ),
    bodyMedium = TextStyle(
        fontFamily = Geist,
        fontWeight = FontWeight.Normal,
        fontSize = 13.5.sp,
        lineHeight = 19.sp,
        color = BloodifyColors.Dim
    ),
    labelMedium = TextStyle(
        fontFamily = Geist,
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        color = BloodifyColors.Faint
    )
)

@Composable
fun BloodifyTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = BloodifyDarkScheme,
        typography = BloodifyTypography,
        content = content
    )
}
