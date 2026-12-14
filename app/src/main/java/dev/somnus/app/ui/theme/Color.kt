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

// Text: never pure white. Dimmed to about 80% so it doesn't glare.
val SomnusTextPrimary = Color(0xFFCCC7D1)
val SomnusTextSecondary = Color(0xFF8A8491)
