package dev.somnus.app.ui.theme

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat

private fun somnusColorScheme(accent: Accent) = darkColorScheme(
    primary = accent.accent,
    onPrimary = accent.onAccent,
    primaryContainer = accent.dim,
    onPrimaryContainer = SomnusTextPrimary,
    secondary = accent.dim,
    onSecondary = SomnusTextPrimary,
    background = SomnusBlack,
    onBackground = SomnusTextPrimary,
    surface = SomnusBlack,
    onSurface = SomnusTextPrimary,
    surfaceVariant = SomnusSurface,
    onSurfaceVariant = SomnusTextSecondary,
    surfaceContainer = SomnusSurface,
    surfaceContainerHigh = SomnusSurfaceHigh,
    outline = SomnusOutline,
    outlineVariant = SomnusOutline,
)

private val SomnusTypography = Typography(
    displaySmall = TextStyle(fontSize = 34.sp, fontWeight = FontWeight.Light, letterSpacing = 0.5.sp),
    titleLarge = TextStyle(fontSize = 21.sp, fontWeight = FontWeight.Normal, letterSpacing = 0.3.sp),
    bodyLarge = TextStyle(fontSize = 16.sp, fontWeight = FontWeight.Normal, letterSpacing = 0.2.sp),
    labelLarge = TextStyle(fontSize = 14.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.4.sp),
)

/**
 * Somnus is dark-only on purpose. [darkTheme] exists so previews can be forced,
 * but there is no light scheme to fall back to: a light theme would defeat
 * the point of the app.
 */
@Composable
fun SomnusTheme(
    accent: Accent = Accent.DEFAULT,
    @Suppress("UNUSED_PARAMETER") darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as Activity).window
            WindowCompat.getInsetsController(window, view).isAppearanceLightStatusBars = false
        }
    }
    MaterialTheme(
        colorScheme = somnusColorScheme(accent),
        typography = SomnusTypography,
        content = content,
    )
}
