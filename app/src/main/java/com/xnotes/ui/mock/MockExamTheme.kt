package com.xnotes.ui.mock

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.xnotes.ui.theme.LocalPalette
import com.xnotes.ui.theme.nested
import com.xnotes.ui.theme.toComposeColor
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * Design tokens for Mock Tests derived directly from Nitepad's active [LocalPalette] so every
 * appearance (Light, Dark, OLED, system dynamic color, and custom accents) stays cohesive with
 * Nitepad and its ExamSIDE pane. Semantic colors are kept strictly for exam states and grading.
 */
@Immutable
internal data class MockPalette(
    val isDark: Boolean,
    val canvas: Color,
    val header: Color,
    val headerCompact: Color,
    val surface: Color,
    val surfaceSubtle: Color,
    val chipFill: Color,
    val track: Color,
    val border: Color,
    val borderSubtle: Color,
    val borderStrong: Color,
    val ink: Color,
    val inkMuted: Color,
    val inkSubtle: Color,
    val accent: Color,
    val onAccent: Color,
    val selBg: Color,
    val selFg: Color,
    val rowTint: Color,
    val positive: Color,
    val warning: Color,
    val danger: Color,
    val review: Color,
    val badgeAnswered: Color,
    val badgeUnanswered: Color,
    val badgeMarked: Color,
    val badgeMarkedDot: Color,
    val seriesPhysics: Color,
    val seriesChemistry: Color,
    val seriesMath: Color,
)

/** Subtle CSS tint applied to the live ExamSIDE sheet when night-invert is off. */
internal enum class MockWebTint(val id: String) {
    NONE("none"),
    SEPIA("sepia"),
    HIGH_CONTRAST("high_contrast"),
}

/** Mini preview swatch colors shown inside the Mock Tests theme picker. */
@Immutable
internal data class MockThemeSwatch(
    val canvas: Color,
    val surface: Color,
    val accent: Color,
    val ink: Color,
    val secondary: Color,
)

/** Selectable palette styles for Mock Tests (all adapt to Light, Dark, and OLED appearances). */
internal enum class MockThemeStyle(
    val id: String,
    val webTint: MockWebTint = MockWebTint.NONE,
) {
    EXAMSIDE("examside"),
    APP("app"),
    NTA_CBT("nta_cbt"),
    PAPER_SEPIA("paper_sepia", MockWebTint.SEPIA),
    MIDNIGHT_INK("midnight_ink"),
    EMERALD("emerald"),
    AMBER_SLATE("amber_slate"),
    HIGH_CONTRAST("high_contrast", MockWebTint.HIGH_CONTRAST),
    ;

    fun next(): MockThemeStyle = entries[(ordinal + 1) % entries.size]

    companion object {
        fun fromId(id: String?): MockThemeStyle = entries.firstOrNull { it.id == id } ?: EXAMSIDE
    }
}

internal val LocalMockThemeStyle = staticCompositionLocalOf { MockThemeStyle.EXAMSIDE }

private fun buildMockPalette(
    isDark: Boolean,
    canvas: Color,
    header: Color,
    headerCompact: Color,
    surface: Color,
    surfaceSubtle: Color,
    track: Color,
    border: Color,
    borderSubtle: Color,
    borderStrong: Color,
    ink: Color,
    inkMuted: Color,
    inkSubtle: Color,
    accent: Color,
    onAccent: Color,
    selBg: Color,
    selFg: Color,
    rowTint: Color,
    positive: Color = if (isDark) Color(0xFF4ADE80) else Color(0xFF16A34A),
    warning: Color = if (isDark) Color(0xFFFBBF24) else Color(0xFFD97706),
    danger: Color = if (isDark) Color(0xFFF87171) else Color(0xFFDC2626),
    review: Color = if (isDark) Color(0xFFA78BFA) else Color(0xFF7C3AED),
    seriesPhysics: Color = accent,
    seriesChemistry: Color = if (isDark) Color(0xFF2DD4BF) else Color(0xFF0D9488),
    seriesMath: Color = if (isDark) Color(0xFFFBBF24) else Color(0xFFD97706),
) = MockPalette(
    isDark = isDark,
    canvas = canvas,
    header = header,
    headerCompact = headerCompact,
    surface = surface,
    surfaceSubtle = surfaceSubtle,
    chipFill = surface,
    track = track,
    border = border,
    borderSubtle = borderSubtle,
    borderStrong = borderStrong,
    ink = ink,
    inkMuted = inkMuted,
    inkSubtle = inkSubtle,
    accent = accent,
    onAccent = onAccent,
    selBg = selBg,
    selFg = selFg,
    rowTint = rowTint,
    positive = positive,
    warning = warning,
    danger = danger,
    review = review,
    badgeAnswered = if (isDark) Color(0xFF16A34A) else Color(0xFF15803D),
    badgeUnanswered = if (isDark) Color(0xFFDC2626) else Color(0xFFB91C1C),
    badgeMarked = if (isDark) Color(0xFF7C3AED) else Color(0xFF6D28D9),
    badgeMarkedDot = Color(0xFF4ADE80),
    seriesPhysics = seriesPhysics,
    seriesChemistry = seriesChemistry,
    seriesMath = seriesMath,
)

private fun MockPalette.toOled(): MockPalette = copy(
    canvas = Color(0xFF000000),
    header = Color(0xFF000000),
    headerCompact = Color(0xFF000000),
    surface = Color(0xFF0C0F14),
    surfaceSubtle = Color(0xFF121720),
    chipFill = Color(0xFF0C0F14),
)

private val ExamSideLightPalette = buildMockPalette(
    isDark = false,
    canvas = Color(0xFFF3F5F8),
    header = Color(0xFFFFFFFF),
    headerCompact = Color(0xFFFFFFFF),
    surface = Color(0xFFFFFFFF),
    surfaceSubtle = Color(0xFFF8FAFC),
    track = Color(0xFFE2E8F0),
    border = Color(0xFFE2E8F0),
    borderSubtle = Color(0xFFEAEEF4),
    borderStrong = Color(0xFFCBD5E1),
    ink = Color(0xFF0F172A),
    inkMuted = Color(0xFF475569),
    inkSubtle = Color(0xFF64748B),
    accent = Color(0xFF2563EB),
    onAccent = Color(0xFFFFFFFF),
    selBg = Color(0xFFDBEAFE),
    selFg = Color(0xFF1D4ED8),
    rowTint = Color(0xFFEFF6FF),
)

private val ExamSideDarkPalette = buildMockPalette(
    isDark = true,
    canvas = Color(0xFF0B1120),
    header = Color(0xFF111827),
    headerCompact = Color(0xFF0F172A),
    surface = Color(0xFF151F32),
    surfaceSubtle = Color(0xFF1B2740),
    track = Color(0xFF1E293B),
    border = Color(0xFF24324A),
    borderSubtle = Color(0xFF1E2B40),
    borderStrong = Color(0xFF334155),
    ink = Color(0xFFF1F5F9),
    inkMuted = Color(0xFF94A3B8),
    inkSubtle = Color(0xFF64748B),
    accent = Color(0xFF3B82F6),
    onAccent = Color(0xFFFFFFFF),
    selBg = Color(0xFF1B355B),
    selFg = Color(0xFF93C5FD),
    rowTint = Color(0xFF172B4D),
    seriesPhysics = Color(0xFF60A5FA),
)

private val NtaCbtLightPalette = buildMockPalette(
    isDark = false,
    canvas = Color(0xFFEDF2F7),
    header = Color(0xFFF8FBFF),
    headerCompact = Color(0xFFF8FBFF),
    surface = Color(0xFFFFFFFF),
    surfaceSubtle = Color(0xFFF2F6FB),
    track = Color(0xFFD8E4F0),
    border = Color(0xFFCBD9E8),
    borderSubtle = Color(0xFFDEE8F3),
    borderStrong = Color(0xFFA8C0D9),
    ink = Color(0xFF0B1F3A),
    inkMuted = Color(0xFF3B5574),
    inkSubtle = Color(0xFF5D7694),
    accent = Color(0xFF0B57A4),
    onAccent = Color(0xFFFFFFFF),
    selBg = Color(0xFFD6E9FA),
    selFg = Color(0xFF08427D),
    rowTint = Color(0xFFEAF3FC),
    seriesPhysics = Color(0xFF0B57A4),
    seriesChemistry = Color(0xFF0F766E),
    seriesMath = Color(0xFFC2410C),
)

private val NtaCbtDarkPalette = buildMockPalette(
    isDark = true,
    canvas = Color(0xFF08121E),
    header = Color(0xFF0C1A2B),
    headerCompact = Color(0xFF0A1625),
    surface = Color(0xFF102238),
    surfaceSubtle = Color(0xFF162C47),
    track = Color(0xFF1B3452),
    border = Color(0xFF213E61),
    borderSubtle = Color(0xFF18304D),
    borderStrong = Color(0xFF315785),
    ink = Color(0xFFEBF3FC),
    inkMuted = Color(0xFF93B0CF),
    inkSubtle = Color(0xFF6B89AB),
    accent = Color(0xFF3898EC),
    onAccent = Color(0xFF041424),
    selBg = Color(0xFF163D63),
    selFg = Color(0xFF8CC8FF),
    rowTint = Color(0xFF12304F),
    seriesPhysics = Color(0xFF5EB2FF),
    seriesChemistry = Color(0xFF2DD4BF),
    seriesMath = Color(0xFFFB923C),
)

private val PaperSepiaLightPalette = buildMockPalette(
    isDark = false,
    canvas = Color(0xFFF4EFE4),
    header = Color(0xFFFAF6EC),
    headerCompact = Color(0xFFFAF6EC),
    surface = Color(0xFFFFFCF5),
    surfaceSubtle = Color(0xFFF7F2E7),
    track = Color(0xFFE5DCCB),
    border = Color(0xFFE2D8C5),
    borderSubtle = Color(0xFFECE4D4),
    borderStrong = Color(0xFFC9BBA2),
    ink = Color(0xFF2B2218),
    inkMuted = Color(0xFF605140),
    inkSubtle = Color(0xFF806F5B),
    accent = Color(0xFF8C4A1F),
    onAccent = Color(0xFFFFFCF5),
    selBg = Color(0xFFEFDFCC),
    selFg = Color(0xFF6E3713),
    rowTint = Color(0xFFF6ECDE),
    positive = Color(0xFF2E6F40),
    warning = Color(0xFFB4690E),
    danger = Color(0xFFB4322A),
    review = Color(0xFF6B4C8C),
    seriesPhysics = Color(0xFF8C4A1F),
    seriesChemistry = Color(0xFF2E6F5E),
    seriesMath = Color(0xFFB4690E),
)

private val PaperSepiaDarkPalette = buildMockPalette(
    isDark = true,
    canvas = Color(0xFF17130E),
    header = Color(0xFF1E1913),
    headerCompact = Color(0xFF1B1610),
    surface = Color(0xFF241E17),
    surfaceSubtle = Color(0xFF2C251C),
    track = Color(0xFF352C22),
    border = Color(0xFF3E3428),
    borderSubtle = Color(0xFF30281F),
    borderStrong = Color(0xFF574938),
    ink = Color(0xFFF3EBD9),
    inkMuted = Color(0xFFBBAE97),
    inkSubtle = Color(0xFF8E816C),
    accent = Color(0xFFD99152),
    onAccent = Color(0xFF1D1208),
    selBg = Color(0xFF3F2C1B),
    selFg = Color(0xFFF4BC89),
    rowTint = Color(0xFF2F2217),
    seriesPhysics = Color(0xFFE09F63),
    seriesChemistry = Color(0xFF5EC2A6),
    seriesMath = Color(0xFFE9C46A),
)

private val MidnightInkLightPalette = buildMockPalette(
    isDark = false,
    canvas = Color(0xFFF2F3FA),
    header = Color(0xFFFFFFFF),
    headerCompact = Color(0xFFFFFFFF),
    surface = Color(0xFFFFFFFF),
    surfaceSubtle = Color(0xFFF7F7FC),
    track = Color(0xFFE1E3F2),
    border = Color(0xFFDEDFF0),
    borderSubtle = Color(0xFFEAEBF6),
    borderStrong = Color(0xFFC2C5E2),
    ink = Color(0xFF161830),
    inkMuted = Color(0xFF4C5075),
    inkSubtle = Color(0xFF6F749B),
    accent = Color(0xFF4F46E5),
    onAccent = Color(0xFFFFFFFF),
    selBg = Color(0xFFE0E7FF),
    selFg = Color(0xFF3730A3),
    rowTint = Color(0xFFEEF2FF),
    seriesPhysics = Color(0xFF4F46E5),
    seriesChemistry = Color(0xFF0891B2),
    seriesMath = Color(0xFFD946EF),
)

private val MidnightInkDarkPalette = buildMockPalette(
    isDark = true,
    canvas = Color(0xFF0E0F1D),
    header = Color(0xFF141629),
    headerCompact = Color(0xFF111324),
    surface = Color(0xFF1A1C33),
    surfaceSubtle = Color(0xFF222542),
    track = Color(0xFF272B4D),
    border = Color(0xFF2F345C),
    borderSubtle = Color(0xFF242847),
    borderStrong = Color(0xFF444B80),
    ink = Color(0xFFEEF0FF),
    inkMuted = Color(0xFFA0A6D1),
    inkSubtle = Color(0xFF757CAB),
    accent = Color(0xFF818CF8),
    onAccent = Color(0xFF10122A),
    selBg = Color(0xFF2A2E66),
    selFg = Color(0xFFC7D2FE),
    rowTint = Color(0xFF20234E),
    seriesPhysics = Color(0xFF818CF8),
    seriesChemistry = Color(0xFF38BDF8),
    seriesMath = Color(0xFFE879F9),
)

private val EmeraldLightPalette = buildMockPalette(
    isDark = false,
    canvas = Color(0xFFF0F6F3),
    header = Color(0xFFFFFFFF),
    headerCompact = Color(0xFFFFFFFF),
    surface = Color(0xFFFFFFFF),
    surfaceSubtle = Color(0xFFF5FAF7),
    track = Color(0xFFD9EAE1),
    border = Color(0xFFD5E6DD),
    borderSubtle = Color(0xFFE4F0E9),
    borderStrong = Color(0xFFB3D1C1),
    ink = Color(0xFF0E241B),
    inkMuted = Color(0xFF3B5E4F),
    inkSubtle = Color(0xFF5D8070),
    accent = Color(0xFF059669),
    onAccent = Color(0xFFFFFFFF),
    selBg = Color(0xFFD1FAE5),
    selFg = Color(0xFF047857),
    rowTint = Color(0xFFECFDF5),
    seriesPhysics = Color(0xFF0284C7),
    seriesChemistry = Color(0xFF059669),
    seriesMath = Color(0xFFD97706),
)

private val EmeraldDarkPalette = buildMockPalette(
    isDark = true,
    canvas = Color(0xFF091611),
    header = Color(0xFF0E1F18),
    headerCompact = Color(0xFF0B1A14),
    surface = Color(0xFF12271E),
    surfaceSubtle = Color(0xFF183227),
    track = Color(0xFF1D3B2F),
    border = Color(0xFF234738),
    borderSubtle = Color(0xFF1A362A),
    borderStrong = Color(0xFF33634F),
    ink = Color(0xFFECFDF5),
    inkMuted = Color(0xFF93BBA9),
    inkSubtle = Color(0xFF68917F),
    accent = Color(0xFF34D399),
    onAccent = Color(0xFF042016),
    selBg = Color(0xFF134232),
    selFg = Color(0xFFA7F3D0),
    rowTint = Color(0xFF103326),
    seriesPhysics = Color(0xFF38BDF8),
    seriesChemistry = Color(0xFF34D399),
    seriesMath = Color(0xFFFBBF24),
)

private val AmberSlateLightPalette = buildMockPalette(
    isDark = false,
    canvas = Color(0xFFF6F4F0),
    header = Color(0xFFFFFFFF),
    headerCompact = Color(0xFFFFFFFF),
    surface = Color(0xFFFFFFFF),
    surfaceSubtle = Color(0xFFFAF8F5),
    track = Color(0xFFE7E2D8),
    border = Color(0xFFE4DED3),
    borderSubtle = Color(0xFFEFEAE1),
    borderStrong = Color(0xFFCCC4B4),
    ink = Color(0xFF1C1917),
    inkMuted = Color(0xFF57534E),
    inkSubtle = Color(0xFF78716C),
    accent = Color(0xFFD97706),
    onAccent = Color(0xFFFFFFFF),
    selBg = Color(0xFFFEF3C7),
    selFg = Color(0xFF92400E),
    rowTint = Color(0xFFFFFBEB),
    seriesPhysics = Color(0xFF2563EB),
    seriesChemistry = Color(0xFF0D9488),
    seriesMath = Color(0xFFD97706),
)

private val AmberSlateDarkPalette = buildMockPalette(
    isDark = true,
    canvas = Color(0xFF141210),
    header = Color(0xFF1B1916),
    headerCompact = Color(0xFF181613),
    surface = Color(0xFF221F1B),
    surfaceSubtle = Color(0xFF2A2621),
    track = Color(0xFF332E28),
    border = Color(0xFF3C362F),
    borderSubtle = Color(0xFF2F2A24),
    borderStrong = Color(0xFF544B41),
    ink = Color(0xFFFAF8F5),
    inkMuted = Color(0xFFB5ADA3),
    inkSubtle = Color(0xFF8A8278),
    accent = Color(0xFFF59E0B),
    onAccent = Color(0xFF1C1102),
    selBg = Color(0xFF452E0A),
    selFg = Color(0xFFFDE68A),
    rowTint = Color(0xFF332308),
    seriesPhysics = Color(0xFF60A5FA),
    seriesChemistry = Color(0xFF2DD4BF),
    seriesMath = Color(0xFFF59E0B),
)

private val HighContrastLightPalette = buildMockPalette(
    isDark = false,
    canvas = Color(0xFFFFFFFF),
    header = Color(0xFFFFFFFF),
    headerCompact = Color(0xFFFFFFFF),
    surface = Color(0xFFFFFFFF),
    surfaceSubtle = Color(0xFFF1F5F9),
    track = Color(0xFFCBD5E1),
    border = Color(0xFF475569),
    borderSubtle = Color(0xFF94A3B8),
    borderStrong = Color(0xFF000000),
    ink = Color(0xFF000000),
    inkMuted = Color(0xFF1E293B),
    inkSubtle = Color(0xFF334155),
    accent = Color(0xFF0038B8),
    onAccent = Color(0xFFFFFFFF),
    selBg = Color(0xFF0038B8),
    selFg = Color(0xFFFFFFFF),
    rowTint = Color(0xFFDBEAFE),
    positive = Color(0xFF006B2E),
    warning = Color(0xFF8F4700),
    danger = Color(0xFFB00020),
    review = Color(0xFF5B1FA6),
)

private val HighContrastDarkPalette = buildMockPalette(
    isDark = true,
    canvas = Color(0xFF000000),
    header = Color(0xFF000000),
    headerCompact = Color(0xFF000000),
    surface = Color(0xFF0A0A0A),
    surfaceSubtle = Color(0xFF141414),
    track = Color(0xFF262626),
    border = Color(0xFF94A3B8),
    borderSubtle = Color(0xFF52525B),
    borderStrong = Color(0xFFFFFFFF),
    ink = Color(0xFFFFFFFF),
    inkMuted = Color(0xFFE4E4E7),
    inkSubtle = Color(0xFFD4D4D8),
    accent = Color(0xFF7DD3FC),
    onAccent = Color(0xFF000000),
    selBg = Color(0xFF7DD3FC),
    selFg = Color(0xFF000000),
    rowTint = Color(0xFF0C2D48),
    positive = Color(0xFF4ADE80),
    warning = Color(0xFFFDE047),
    danger = Color(0xFFFF6B6B),
    review = Color(0xFFD8B4FE),
)

internal fun mockThemeSwatch(style: MockThemeStyle, isDark: Boolean, appFallback: MockPalette): MockThemeSwatch {
    val pal = paletteForStyle(style, dark = isDark, oled = false) ?: appFallback
    return MockThemeSwatch(
        canvas = pal.canvas,
        surface = pal.surface,
        accent = pal.accent,
        ink = pal.ink,
        secondary = pal.positive,
    )
}

private fun paletteForStyle(style: MockThemeStyle, dark: Boolean, oled: Boolean): MockPalette? {
    val base = when (style) {
        MockThemeStyle.APP -> return null
        MockThemeStyle.EXAMSIDE -> if (dark) ExamSideDarkPalette else ExamSideLightPalette
        MockThemeStyle.NTA_CBT -> if (dark) NtaCbtDarkPalette else NtaCbtLightPalette
        MockThemeStyle.PAPER_SEPIA -> if (dark) PaperSepiaDarkPalette else PaperSepiaLightPalette
        MockThemeStyle.MIDNIGHT_INK -> if (dark) MidnightInkDarkPalette else MidnightInkLightPalette
        MockThemeStyle.EMERALD -> if (dark) EmeraldDarkPalette else EmeraldLightPalette
        MockThemeStyle.AMBER_SLATE -> if (dark) AmberSlateDarkPalette else AmberSlateLightPalette
        MockThemeStyle.HIGH_CONTRAST -> if (dark) HighContrastDarkPalette else HighContrastLightPalette
    }
    return if (oled && dark && style != MockThemeStyle.HIGH_CONTRAST) base.toOled() else base
}

@Composable
@ReadOnlyComposable
internal fun mockColors(): MockPalette {
    val p = LocalPalette.current
    val dark = p.isDark
    val oled = dark && p.bg.toComposeColor() == Color.Black
    paletteForStyle(LocalMockThemeStyle.current, dark = dark, oled = oled)?.let { return it }
    val m = p.materialColors
    val accent = p.accent.toComposeColor()
    val border = p.border.toComposeColor()
    val textDim = p.textDim.toComposeColor()
    return MockPalette(
        isDark = dark,
        canvas = p.desk.toComposeColor(),
        header = p.menuBg.toComposeColor(),
        headerCompact = p.panel.toComposeColor(),
        surface = p.menuBg.toComposeColor(),
        surfaceSubtle = (if (dark) p.surface else p.bg).toComposeColor(),
        chipFill = p.chipFill.toComposeColor(),
        track = (if (dark) p.surfaceHi else m.surfaceContainerHighest).toComposeColor(),
        border = border,
        borderSubtle = border.copy(alpha = if (dark) 0.65f else 0.72f),
        borderStrong = m.outline.toComposeColor().copy(alpha = if (dark) 0.65f else 0.55f),
        ink = p.text.toComposeColor(),
        inkMuted = textDim,
        inkSubtle = textDim.copy(alpha = 0.78f),
        accent = accent,
        onAccent = p.onAccent.toComposeColor(),
        selBg = p.selectionBackground.toComposeColor(),
        selFg = p.selectionForeground.toComposeColor(),
        rowTint = accent.copy(alpha = if (dark) 0.14f else 0.08f),
        positive = if (dark) Color(0xFF6DD58C) else Color(0xFF1B7A43),
        warning = if (dark) Color(0xFFE5B567) else Color(0xFF9A6700),
        danger = p.danger.toComposeColor(),
        review = if (dark) Color(0xFFB69DF8) else Color(0xFF6750A4),
        badgeAnswered = Color(0xFF1E7E45),
        badgeUnanswered = Color(0xFFC0392B),
        badgeMarked = Color(0xFF6750A4),
        badgeMarkedDot = Color(0xFF6DD58C),
        seriesPhysics = m.primary.toComposeColor(),
        seriesChemistry = m.tertiary.toComposeColor(),
        seriesMath = m.secondary.toComposeColor(),
    )
}

internal fun subjectSeriesColor(subject: JeeSubject, c: MockPalette): Color = when (subject) {
    JeeSubject.PHYSICS -> c.seriesPhysics
    JeeSubject.CHEMISTRY -> c.seriesChemistry
    JeeSubject.MATHEMATICS -> c.seriesMath
}

/** Quiet, flat section heading sitting above a grouped [MockCard]. */
@Composable
internal fun MockSectionHeader(
    title: String,
    modifier: Modifier = Modifier,
    trailing: (@Composable () -> Unit)? = null,
) {
    val c = mockColors()
    Row(
        modifier = modifier.fillMaxWidth().padding(horizontal = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = title,
            color = c.inkMuted,
            fontSize = 12.5.sp,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = 0.1.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (trailing != null) trailing()
    }
}

/** Flat surface block framed by Nitepad's hairline border and active corner style. */
@Composable
internal fun MockCard(
    modifier: Modifier = Modifier,
    shape: Shape = MaterialTheme.shapes.medium,
    padding: Dp = 16.dp,
    backgroundColor: Color? = null,
    borderColor: Color? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val c = mockColors()
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(backgroundColor ?: c.surface)
            .border(1.dp, borderColor ?: c.border, shape)
            .padding(padding),
        content = content,
    )
}

/** Flat notice strip with a restrained 3dp leading stripe instead of a bright tinted box. */
@Composable
internal fun MockCallout(
    stripeColor: Color,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val c = mockColors()
    val shape = MaterialTheme.shapes.medium
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min)
            .clip(shape)
            .background(c.surface)
            .border(1.dp, c.border, shape),
    ) {
        Box(
            Modifier
                .width(3.dp)
                .fillMaxHeight()
                .background(stripeColor),
        )
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            content = content,
        )
    }
}

/** Single-row metric bar sharing one bordered container, separated by hairline dividers. */
@Composable
internal fun MockMetricStrip(
    items: List<Triple<String, String, Color?>>,
    modifier: Modifier = Modifier,
) {
    val c = mockColors()
    val shape = MaterialTheme.shapes.medium
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min)
            .clip(shape)
            .background(c.surface)
            .border(1.dp, c.border, shape),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        items.forEachIndexed { idx, (label, value, tint) ->
            if (idx > 0) {
                VerticalDivider(
                    color = c.borderSubtle,
                    modifier = Modifier.fillMaxHeight().padding(vertical = 10.dp),
                )
            }
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 8.dp, vertical = 11.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = value,
                    color = tint ?: c.ink,
                    fontSize = 15.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = label,
                    color = c.inkMuted,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/**
 * Borderless segmented control matching Nitepad's sliding tab-bar pill: a soft recessed track
 * with a filled pill that glides smoothly to the active option, avoiding harsh outline rings
 * and ripple flashes in dark and OLED themes.
 */
@Composable
internal fun <T> MockSegmented(
    options: List<Pair<T, String>>,
    selected: T,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    fillWidth: Boolean = false,
    prominent: Boolean = false,
) {
    val c = mockColors()
    val density = LocalDensity.current
    val outer = MaterialTheme.shapes.small
    val inner = outer.nested(3.dp, density)
    val activeIndex = options.indexOfFirst { it.first == selected }
    val xs = remember(options.size) { FloatArray(options.size) }
    val ws = remember(options.size) { FloatArray(options.size) }
    var targetX by remember(options.size) { mutableFloatStateOf(0f) }
    var targetW by remember(options.size) { mutableFloatStateOf(0f) }
    var hasSnapped by remember(options.size) { mutableStateOf(false) }
    val pillX = remember(options.size) { Animatable(0f) }
    val pillW = remember(options.size) { Animatable(0f) }

    SideEffect {
        if (activeIndex in ws.indices && ws[activeIndex] > 0f) {
            targetX = xs[activeIndex]
            targetW = ws[activeIndex]
        }
    }

    LaunchedEffect(activeIndex, targetX, targetW) {
        if (targetW <= 0f) return@LaunchedEffect
        if (!hasSnapped) {
            pillX.snapTo(targetX)
            pillW.snapTo(targetW)
            hasSnapped = true
        } else {
            val spec = spring<Float>(
                stiffness = Spring.StiffnessMediumLow,
                dampingRatio = Spring.DampingRatioNoBouncy,
            )
            launch { pillX.animateTo(targetX, spec) }
            launch { pillW.animateTo(targetW, spec) }
        }
    }

    val pillColor by animateColorAsState(
        targetValue = if (prominent) c.accent else c.selBg,
        animationSpec = tween(160),
        label = "segPill",
    )
    val activeFg = if (prominent) c.onAccent else c.selFg

    Box(
        modifier = modifier
            .then(if (fillWidth) Modifier.fillMaxWidth() else Modifier)
            .clip(outer)
            .background(c.track.copy(alpha = if (c.isDark) 0.78f else 0.68f))
            .padding(3.dp),
    ) {
        if (activeIndex >= 0 && hasSnapped && pillW.value > 0f) {
            Box(Modifier.matchParentSize()) {
                Box(
                    Modifier
                        .offset { IntOffset(pillX.value.roundToInt(), 0) }
                        .width(with(density) { pillW.value.toDp() })
                        .fillMaxHeight()
                        .clip(inner)
                        .background(pillColor),
                )
            }
        }
        Row(
            modifier = if (fillWidth) Modifier.fillMaxWidth() else Modifier,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            options.forEachIndexed { idx, (value, label) ->
                val active = idx == activeIndex
                val textColor by animateColorAsState(
                    targetValue = if (active) activeFg else c.inkMuted,
                    animationSpec = tween(150),
                    label = "segFg",
                )
                Box(
                    modifier = Modifier
                        .then(if (fillWidth) Modifier.weight(1f) else Modifier)
                        .heightIn(min = 32.dp)
                        .clip(inner)
                        .then(if (active && !hasSnapped) Modifier.background(pillColor) else Modifier)
                        .onGloballyPositioned { coords ->
                            val x = coords.positionInParent().x
                            val w = coords.size.width.toFloat()
                            xs[idx] = x
                            ws[idx] = w
                            if (idx == activeIndex) {
                                targetX = x
                                targetW = w
                            }
                        }
                        .semantics { this.selected = active }
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            role = Role.Tab,
                        ) { onSelect(value) }
                        .padding(horizontal = 12.dp, vertical = 5.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = label,
                        color = textColor,
                        fontSize = 12.5.sp,
                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/** Shared motion tokens for smooth, cohesive 60/120 Hz Mock Test animations. */
internal object MockMotion {
    val EaseOut = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)
    val Standard = CubicBezierEasing(0.2f, 0f, 0f, 1f)
    fun <T> snappySpring() = spring<T>(dampingRatio = 0.78f, stiffness = Spring.StiffnessMediumLow)
    fun <T> gentleSpring() = spring<T>(dampingRatio = 0.86f, stiffness = Spring.StiffnessLow)
    fun <T> pressSpring() = spring<T>(dampingRatio = 0.68f, stiffness = Spring.StiffnessMedium)
    fun <T> fastTween(ms: Int = 180) = tween<T>(durationMillis = ms, easing = EaseOut)
    fun <T> mediumTween(ms: Int = 260) = tween<T>(durationMillis = ms, easing = EaseOut)
}

/** GPU-composited spring press scale with zero relayout. */
@Composable
internal fun Modifier.mockPressScale(
    interactionSource: InteractionSource,
    enabled: Boolean = true,
    pressedScale: Float = 0.96f,
): Modifier {
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (enabled && pressed) pressedScale else 1f,
        animationSpec = MockMotion.pressSpring(),
        label = "pressScale",
    )
    return graphicsLayer {
        scaleX = scale
        scaleY = scale
    }
}

/** Borderless-when-selected filter / choice chip matching Nitepad's tonal selection fill. */
@Composable
internal fun MockChip(
    label: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val c = mockColors()
    val shape = MaterialTheme.shapes.small
    val interactionSource = remember { MutableInteractionSource() }
    val bg by animateColorAsState(
        targetValue = if (selected) c.selBg else c.chipFill,
        animationSpec = MockMotion.fastTween(180),
        label = "chipBg",
    )
    val fg by animateColorAsState(
        targetValue = if (selected) c.selFg else c.ink,
        animationSpec = MockMotion.fastTween(180),
        label = "chipFg",
    )
    val borderCol by animateColorAsState(
        targetValue = if (selected) Color.Transparent else c.borderSubtle,
        animationSpec = MockMotion.fastTween(180),
        label = "chipBorder",
    )
    Box(
        modifier = modifier
            .mockPressScale(interactionSource, pressedScale = 0.955f)
            .heightIn(min = 32.dp)
            .clip(shape)
            .background(bg)
            .border(1.dp, borderCol, shape)
            .semantics { this.selected = selected }
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = 12.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = fg,
            fontSize = 12.5.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Primary filled or quiet outlined button aligned with Nitepad's shape and accent roles. */
@Composable
internal fun MockButton(
    label: String,
    primary: Boolean,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    tint: Color? = null,
    horizontalPadding: Dp = 16.dp,
    compact: Boolean = false,
    onClick: () -> Unit,
) {
    val c = mockColors()
    val shape = MaterialTheme.shapes.small
    val interactionSource = remember { MutableInteractionSource() }
    val targetFill = if (primary) (tint ?: c.accent) else Color.Transparent
    val targetFg = when {
        primary && tint != null -> if (tint.luminance() > 0.45f) Color(0xFF0E1410) else Color.White
        primary -> c.onAccent
        tint != null -> tint
        else -> c.ink
    }
    val targetBorder = when {
        primary -> Color.Transparent
        tint != null -> tint.copy(alpha = 0.45f)
        else -> c.borderStrong
    }
    val fill by animateColorAsState(
        targetValue = if (enabled) targetFill else targetFill.copy(alpha = 0.35f),
        animationSpec = MockMotion.fastTween(170),
        label = "btnFill",
    )
    val fg by animateColorAsState(
        targetValue = if (enabled) targetFg else c.inkMuted.copy(alpha = 0.55f),
        animationSpec = MockMotion.fastTween(170),
        label = "btnFg",
    )
    val border by animateColorAsState(
        targetValue = if (enabled) targetBorder else targetBorder.copy(alpha = 0.30f),
        animationSpec = MockMotion.fastTween(170),
        label = "btnBorder",
    )
    Box(
        modifier = modifier
            .mockPressScale(interactionSource, enabled = enabled, pressedScale = if (compact) 0.96f else 0.965f)
            .heightIn(min = if (compact) 34.dp else 38.dp)
            .clip(shape)
            .background(fill)
            .then(if (!primary) Modifier.border(1.dp, border, shape) else Modifier)
            .clickable(
                interactionSource = interactionSource,
                indication = LocalIndication.current,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = horizontalPadding, vertical = if (compact) 6.dp else 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = fg,
            fontSize = if (compact) 12.5.sp else 13.sp,
            fontWeight = if (primary) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Subtle flat inline label reserved sparingly for meaningful statuses (e.g. New best, outcome). */
@Composable
internal fun MockTag(
    label: String,
    color: Color? = null,
    modifier: Modifier = Modifier,
) {
    val c = mockColors()
    val fg = color ?: c.inkMuted
    val bg = if (color != null) color.copy(alpha = if (c.isDark) 0.14f else 0.09f) else c.surfaceSubtle
    val shape = MaterialTheme.shapes.extraSmall
    Box(
        modifier = modifier
            .clip(shape)
            .background(bg)
            .padding(horizontal = 6.dp, vertical = 2.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = fg,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            softWrap = false,
        )
    }
}
