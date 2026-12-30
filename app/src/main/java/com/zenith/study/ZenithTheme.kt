package com.zenith.study

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Zenith retains its editorial typography while all color roles come from Xnotes' live theme. */
internal object AppPalette {
    val Background @Composable get() = MaterialTheme.colorScheme.background
    val Surface @Composable get() = MaterialTheme.colorScheme.surface
    val SurfaceElevated @Composable get() = MaterialTheme.colorScheme.surfaceContainerHigh
    val SurfaceVariant @Composable get() = MaterialTheme.colorScheme.surfaceVariant
    val Border @Composable get() = MaterialTheme.colorScheme.outline
    val BorderSoft @Composable get() = MaterialTheme.colorScheme.outlineVariant
    val TextPrimary @Composable get() = MaterialTheme.colorScheme.onBackground
    val TextMuted @Composable get() = MaterialTheme.colorScheme.onSurfaceVariant
    val TextFaint @Composable get() = MaterialTheme.colorScheme.outlineVariant
    val TextSubtle @Composable get() = MaterialTheme.colorScheme.onSurfaceVariant
    val Accent @Composable get() = MaterialTheme.colorScheme.primary
    val AccentDeep @Composable get() = MaterialTheme.colorScheme.tertiary
    val AccentContainer @Composable get() = MaterialTheme.colorScheme.primaryContainer
    val OnAccent @Composable get() = MaterialTheme.colorScheme.onPrimary
    val Danger @Composable get() = MaterialTheme.colorScheme.error
    val DangerContainer @Composable get() = MaterialTheme.colorScheme.errorContainer
    val Warning @Composable get() = MaterialTheme.colorScheme.tertiary
    val WarningContainer @Composable get() = MaterialTheme.colorScheme.tertiaryContainer
}

private val EditorialTypography = Typography().let { base ->
    base.copy(
        displayLarge = TextStyle(fontFamily = FontFamily.Serif, fontWeight = FontWeight.Normal, fontSize = 44.sp, lineHeight = 48.sp, letterSpacing = (-0.8).sp),
        displayMedium = TextStyle(fontFamily = FontFamily.Serif, fontWeight = FontWeight.Normal, fontSize = 40.sp, lineHeight = 44.sp, letterSpacing = (-0.8).sp),
        displaySmall = TextStyle(fontFamily = FontFamily.Serif, fontWeight = FontWeight.Normal, fontSize = 30.sp, lineHeight = 34.sp, letterSpacing = (-0.7).sp),
        headlineLarge = TextStyle(fontFamily = FontFamily.Serif, fontWeight = FontWeight.Normal, fontSize = 30.sp, lineHeight = 34.sp, letterSpacing = (-0.7).sp),
        headlineMedium = TextStyle(fontFamily = FontFamily.Serif, fontWeight = FontWeight.Normal, fontSize = 26.sp, lineHeight = 31.sp, letterSpacing = (-0.5).sp),
        headlineSmall = TextStyle(fontFamily = FontFamily.Serif, fontWeight = FontWeight.Normal, fontSize = 23.sp, lineHeight = 29.sp, letterSpacing = (-0.35).sp),
        titleLarge = TextStyle(fontFamily = FontFamily.Serif, fontWeight = FontWeight.Normal, fontSize = 22.sp, lineHeight = 26.sp, letterSpacing = (-0.25).sp),
        titleMedium = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Medium, fontSize = 15.sp, lineHeight = 21.sp, letterSpacing = 0.sp),
        titleSmall = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Medium, fontSize = 14.sp, lineHeight = 20.sp, letterSpacing = 0.sp),
        bodyLarge = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Normal, fontSize = 15.sp, lineHeight = 26.sp, letterSpacing = 0.sp),
        bodyMedium = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Normal, fontSize = 14.sp, lineHeight = 22.sp, letterSpacing = 0.sp),
        bodySmall = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Normal, fontSize = 13.sp, lineHeight = 20.sp, letterSpacing = 0.sp),
        labelLarge = TextStyle(fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Medium, fontSize = 10.sp, lineHeight = 15.sp, letterSpacing = 1.6.sp),
        labelMedium = TextStyle(fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Normal, fontSize = 9.sp, lineHeight = 14.sp, letterSpacing = 1.7.sp),
        labelSmall = TextStyle(fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Normal, fontSize = 9.sp, lineHeight = 14.sp, letterSpacing = 1.8.sp),
    )
}

private val EditorialShapes = Shapes(
    extraSmall = RoundedCornerShape(2.dp), small = RoundedCornerShape(2.dp), medium = RoundedCornerShape(2.dp),
    large = RoundedCornerShape(2.dp), extraLarge = RoundedCornerShape(2.dp),
)

@Composable
internal fun ZenithTheme(content: @Composable () -> Unit) {
    val hostColors = MaterialTheme.colorScheme
    MaterialTheme(colorScheme = hostColors, typography = EditorialTypography, shapes = EditorialShapes, content = content)
}
