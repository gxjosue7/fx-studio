package com.fxstudio.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.fxstudio.app.engine.FxCategory

object Fx {
    val Bg = Color(0xFF07080A)
    val Panel = Color(0xFF111316)
    val Panel2 = Color(0xFF181B1F)
    val Panel3 = Color(0xFF22262C)
    val Line = Color(0xFF2D323A)
    val Text = Color(0xFFE8EAF0)
    val TextDim = Color(0xFF8B91A3)
    val TextFaint = Color(0xFF5A6072)
    /** Controller accent (knob pointers, selected keys, tabs): the orange of the hardware. */
    val Orange = Color(0xFFFF8A1F)
    val Electric = Color(0xFF2F7BFF)
    val Cyan = Color(0xFF38D9FF)
    val Violet = Color(0xFF8B5CF6)
    val Magenta = Color(0xFFD946EF)
    val Green = Color(0xFF34D399)
    val Amber = Color(0xFFFBBF24)
    val Red = Color(0xFFF43F5E)

    fun category(c: FxCategory): Color = when (c) {
        FxCategory.DELAY -> Color(0xFF22D3EE)
        FxCategory.REVERB -> Color(0xFFA78BFA)
        FxCategory.MODULATION -> Color(0xFF60A5FA)
        FxCategory.FILTER -> Color(0xFF2DD4BF)
        FxCategory.DISTORTION -> Color(0xFFFB923C)
        FxCategory.PITCH -> Color(0xFFF472B6)
    }

    val Mono = FontFamily.Monospace
}

private val scheme = darkColorScheme(
    primary = Fx.Electric,
    onPrimary = Color.White,
    secondary = Fx.Violet,
    onSecondary = Color.White,
    tertiary = Fx.Cyan,
    background = Fx.Bg,
    onBackground = Fx.Text,
    surface = Fx.Panel,
    onSurface = Fx.Text,
    surfaceVariant = Fx.Panel2,
    onSurfaceVariant = Fx.TextDim,
    surfaceContainer = Fx.Panel,
    surfaceContainerHigh = Fx.Panel2,
    surfaceContainerHighest = Fx.Panel3,
    surfaceContainerLow = Fx.Panel,
    outline = Fx.Line,
    outlineVariant = Fx.Line,
    error = Fx.Red,
)

private val typography = Typography(
    titleLarge = TextStyle(fontWeight = FontWeight.Black, fontSize = 22.sp, letterSpacing = 4.sp),
    titleMedium = TextStyle(fontWeight = FontWeight.Bold, fontSize = 16.sp, letterSpacing = 0.5.sp),
    titleSmall = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 13.sp, letterSpacing = 1.2.sp),
    bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 20.sp),
    bodySmall = TextStyle(fontSize = 12.sp, lineHeight = 16.sp),
    labelSmall = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 10.sp, letterSpacing = 1.sp),
    labelMedium = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 12.sp, letterSpacing = 0.6.sp),
)

@Composable
fun FxTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = scheme, typography = typography, content = content)
}
