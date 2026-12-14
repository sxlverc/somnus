package dev.somnus.app.ui.theme

import androidx.compose.ui.graphics.Color

/**
 * Palette for a dark bedroom. Backgrounds are true black so OLED pixels are
 * switched off, and every foreground tone is deliberately desaturated and dim:
 * nothing here should read as "bright" when your eyes are dark-adapted.
 */

// True black: OLED pixels off, no glow.
val SomnusBlack = Color(0xFF000000)

// Raised surfaces: barely-there warm greys, not blue-greys.
val SomnusSurface = Color(0xFF0E0D0F)
val SomnusSurfaceHigh = Color(0xFF17151A)
val SomnusOutline = Color(0xFF2A272E)

// Muted lavender accent: visible against black without being a light source.
val SomnusAccent = Color(0xFF8B7FA8)
val SomnusAccentDim = Color(0xFF5A5270)
val SomnusOnAccent = Color(0xFF14111A)

/**
 * The accent choices.
 *
 * All four are matched to the same relative luminance as the original
 * lavender (0.235, and 0.094 for the dim variants), so changing the accent
 * changes the hue and nothing else. This is not fussiness: picked by eye,
 * the green came out 47% brighter than the lavender, because luminance is
 * mostly the green channel. In a black room at 2am that reads as the app
 * getting brighter, which is the one thing an accent must never do.
 *
 * Matched with a bisection in linear-light space, preserving hue; see the
 * luminance test for the invariant.
 *
 * Ember is first for a reason. Warm tones carry less short-wavelength light,
 * which is the part that suppresses melatonin, so it is the easiest of the
 * four to look at just before sleeping.
 */
enum class Accent(
    val id: String,
    val accent: Color,
    val dim: Color,
    val onAccent: Color,
) {
    EMBER("ember", Color(0xFF978173), Color(0xFF645347), Color(0xFF1A1411)),
    LAVENDER("lavender", Color(0xFF8B7FA8), Color(0xFF5A5270), Color(0xFF14111A)),
    MOSS("moss", Color(0xFF6A8E76), Color(0xFF435C4C), Color(0xFF111A14)),
    SLATE("slate", Color(0xFF77869D), Color(0xFF4B5767), Color(0xFF11141A)),
    ;

    companion object {
        val DEFAULT = LAVENDER
        fun fromId(id: String?): Accent = entries.firstOrNull { it.id == id } ?: DEFAULT
    }
}

// Text: never pure white. Dimmed to about 80% so it doesn't glare.
val SomnusTextPrimary = Color(0xFFCCC7D1)
val SomnusTextSecondary = Color(0xFF8A8491)
