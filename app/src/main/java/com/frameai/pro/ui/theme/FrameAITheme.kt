package com.frameai.pro.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

val ObsidianBg = Color(0xFF050507)
val GlassDark = Color(0xB8111115)
val GlassBorder = Color(0x28FFFFFF)
val AmberAccent = Color(0xFFFFD60A)
val PureWhite = Color(0xFFFFFFFF)
val MutedWhite = Color(0x9EFFFFFF)
val DangerRed = Color(0xFFFF453A)
val EmeraldOk = Color(0xFF30D158)

private val DarkColors = darkColorScheme(
    primary = AmberAccent,
    onPrimary = ObsidianBg,
    background = ObsidianBg,
    surface = Color(0xFF101014),
    onBackground = PureWhite,
    onSurface = PureWhite,
    error = DangerRed
)

private val FrameTypography = Typography(
    titleMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 15.sp,
        letterSpacing = 0.4.sp
    ),
    labelMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 11.sp,
        letterSpacing = 0.9.sp
    ),
    labelSmall = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Medium,
        fontSize = 10.sp,
        letterSpacing = 0.4.sp
    )
)

@Composable
fun FrameAITheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = DarkColors,
        typography = FrameTypography,
        content = content
    )
}
