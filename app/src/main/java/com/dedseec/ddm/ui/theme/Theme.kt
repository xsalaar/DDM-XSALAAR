package com.dedseec.ddm.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val Lime = Color(0xFFC6F432)
val Bg = Color(0xFF0E1014)
val BarBg = Color(0xFF12151A)
val Card = Color(0xFF161920)
val CardHi = Color(0xFF1C2028)
val Line = Color(0xFF262A33)
val LineHi = Color(0xFF2E3440)
val TextHi = Color(0xFFF2F4F7)
val TextMid = Color(0xFFC9CED8)
val TextLo = Color(0xFF9AA3B2)
val Sky = Color(0xFF7CC4FF)
val Danger = Color(0xFFFF8B8B)
val Good = Color(0xFF4ADE80)
val Amber = Color(0xFFFBBF24)
val Rose = Color(0xFFFF6B6B)
val Orchid = Color(0xFFE879F9)

private val scheme = darkColorScheme(
    primary = Lime,
    onPrimary = Bg,
    secondary = Sky,
    onSecondary = Bg,
    background = Bg,
    onBackground = TextHi,
    surface = Card,
    onSurface = TextHi,
    surfaceVariant = CardHi,
    onSurfaceVariant = TextLo,
    surfaceContainer = Card,
    surfaceContainerHigh = CardHi,
    surfaceContainerHighest = CardHi,
    surfaceContainerLow = BarBg,
    surfaceContainerLowest = Bg,
    outline = LineHi,
    outlineVariant = Line,
    error = Danger,
)

@Composable
fun DdmTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = scheme, typography = Typography(), content = content)
}
