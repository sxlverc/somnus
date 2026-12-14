package dev.lull.app.ui.theme

import androidx.compose.ui.graphics.Color

/**
 * Palette for a dark bedroom. Backgrounds are true black so OLED pixels are
 * switched off, and every foreground tone is deliberately desaturated and dim:
 * nothing here should read as "bright" when your eyes are dark-adapted.
 */

// True black: OLED pixels off, no glow.
val LullBlack = Color(0xFF000000)

// Raised surfaces: barely-there warm greys, not blue-greys.
val LullSurface = Color(0xFF0E0D0F)
val LullSurfaceHigh = Color(0xFF17151A)
val LullOutline = Color(0xFF2A272E)

// Muted lavender accent: visible against black without being a light source.
val LullAccent = Color(0xFF8B7FA8)
val LullAccentDim = Color(0xFF5A5270)
val LullOnAccent = Color(0xFF14111A)

// Text: never pure white. Dimmed to about 80% so it doesn't glare.
val LullTextPrimary = Color(0xFFCCC7D1)
val LullTextSecondary = Color(0xFF8A8491)
