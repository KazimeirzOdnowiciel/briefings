package dev.lukat.briefing

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.material3.Typography
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight

/**
 * "Broadsheet" design language (2026-12, v0.46): a morning paper, not a dashboard of cards.
 * Newsprint by day, ink-black by night; hairline rules divide things instead of rounded boxes;
 * Fraunces sets the headlines, Inter the interface; one vermilion accent, used sparingly.
 *
 * Colours are state-backed getters, so flipping the theme recomposes the whole tree
 * without threading a CompositionLocal through sixty call sites.
 */
internal object Palette {
    var light by mutableStateOf(false)

    // surfaces
    val bg get() = if (light) Color(0xFFF3EEE4) else Color(0xFF0E0D0B)
    val panel get() = if (light) Color(0xFFFBF8F1) else Color(0xFF181613)
    val panel2 get() = if (light) Color(0xFFEAE3D5) else Color(0xFF221F1A)
    val panel3 get() = if (light) Color(0xFFDFD6C5) else Color(0xFF2C2822)
    val line get() = if (light) Color(0xFFD9D0BF) else Color(0xFF2A2621)

    // text
    val ink get() = if (light) Color(0xFF14120F) else Color(0xFFF1EADD)
    val body get() = if (light) Color(0xFF3F3B34) else Color(0xFFCFC7B8)
    val dim get() = if (light) Color(0xFF746D61) else Color(0xFF968E80)
    val faint get() = if (light) Color(0xFF9C9486) else Color(0xFF665F54)

    // accents
    val accent get() = if (light) Color(0xFFC2410C) else Color(0xFFFF7A45)
    val accentInk get() = if (light) Color(0xFFFFFFFF) else Color(0xFF1C0C04)
    val accentSoft get() = if (light) Color(0xFFF4DCCB) else Color(0xFF34200F)
    val amber get() = if (light) Color(0xFFB7791F) else Color(0xFFF5A524)
    val up get() = if (light) Color(0xFF1F8A4C) else Color(0xFF5FD38D)
    val down get() = if (light) Color(0xFFC93A3A) else Color(0xFFFF7A70)
}

internal val Bg: Color get() = Palette.bg
internal val Panel: Color get() = Palette.panel
internal val Panel2: Color get() = Palette.panel2
internal val Panel3: Color get() = Palette.panel3
internal val Line: Color get() = Palette.line
internal val Ink: Color get() = Palette.ink
internal val Dim: Color get() = Palette.dim
internal val Body: Color get() = Palette.body
internal val Accent: Color get() = Palette.accent
internal val AccentInk: Color get() = Palette.accentInk
internal val AccentSoft: Color get() = Palette.accentSoft
internal val Amber: Color get() = Palette.amber
internal val Faint: Color get() = Palette.faint
internal val Up: Color get() = Palette.up
internal val Down: Color get() = Palette.down

@OptIn(ExperimentalTextApi::class)
private fun fraunces(weight: Int, opsz: Float, italic: Boolean = false) = Font(
    R.font.fraunces, FontWeight(weight), if (italic) FontStyle.Italic else FontStyle.Normal,
    variationSettings = FontVariation.Settings(
        FontVariation.weight(weight), FontVariation.Setting("opsz", opsz), FontVariation.Setting("SOFT", 30f)
    )
)

@OptIn(ExperimentalTextApi::class)
private fun inter(weight: Int) = Font(
    R.font.inter, FontWeight(weight),
    variationSettings = FontVariation.Settings(FontVariation.weight(weight), FontVariation.Setting("opsz", 16f))
)

/** Big headlines: the masthead, the lead story, a section title. Fraunces at display optical size. */
internal val Display: FontFamily = FontFamily(fraunces(400, 96f), fraunces(500, 96f), fraunces(600, 96f), fraunces(700, 96f), fraunces(800, 96f))

/** Headlines at card size and reading text: Fraunces at text optical size, which opens up the counters. */
internal val Serif: FontFamily = FontFamily(fraunces(400, 18f), fraunces(500, 18f), fraunces(600, 20f), fraunces(700, 20f))

/** Interface: labels, kickers, numbers. */
internal val Sans: FontFamily = FontFamily(inter(400), inter(500), inter(600), inter(700), inter(800))

/** Material's text styles with Inter, so any Text without a family is set in it. */
internal fun briefingTypography(): Typography = Typography().let { t ->
    fun TextStyle.sans() = copy(fontFamily = Sans)
    t.copy(
        displayLarge = t.displayLarge.sans(), displayMedium = t.displayMedium.sans(), displaySmall = t.displaySmall.sans(),
        headlineLarge = t.headlineLarge.sans(), headlineMedium = t.headlineMedium.sans(), headlineSmall = t.headlineSmall.sans(),
        titleLarge = t.titleLarge.sans(), titleMedium = t.titleMedium.sans(), titleSmall = t.titleSmall.sans(),
        bodyLarge = t.bodyLarge.sans(), bodyMedium = t.bodyMedium.sans(), bodySmall = t.bodySmall.sans(),
        labelLarge = t.labelLarge.sans(), labelMedium = t.labelMedium.sans(), labelSmall = t.labelSmall.sans(),
    )
}

/**
 * One fixed hue per section, the same as the web app, so World is always blue and
 * Polska always red on both surfaces. Unknown sections fall back to the accent.
 */
internal fun sectionHue(name: String): Color {
    val n = name.lowercase()
    return when {
        "warcraft" in n || Regex("\\bwow\\b").containsMatchIn(n) -> Color(0xFFE09A1A)
        n.contains("world") -> Color(0xFF4F7FE0)
        "polska" in n || "poland" in n -> Color(0xFFE5484D)
        "warszawa" in n || "warsaw" in n -> Color(0xFFC9A227)
        "science" in n -> Color(0xFF0EA5E9)
        Regex("\\bf1\\b|formula").containsMatchIn(n) -> Color(0xFF94A3B8)
        "money" in n || "market" in n -> Color(0xFF2F9E66)
        Regex("\\bai\\b").containsMatchIn(n) || "tech" in n -> Color(0xFF8E4EC6)
        "gaming" in n -> Color(0xFFC026D3)
        "games" in n || "dev" in n -> Color(0xFF12A594)
        "music" in n -> Color(0xFFD6409F)
        "culture" in n || "film" in n -> Color(0xFFF76B15)
        "brussels" in n -> Color(0xFF3E63DD)
        "tonight" in n || "football" in n || "nba" in n || "sport" in n -> Color(0xFF65A30D)
        "long read" in n -> Color(0xFFA18072)
        else -> Palette.accent
    }
}
