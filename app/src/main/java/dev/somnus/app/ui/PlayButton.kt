package dev.somnus.app.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.somnus.app.R

/**
 * Deliberately large (112 dp, well past the 48 dp minimum): it is pressed in
 * the dark, half asleep, without looking. The glyphs are drawn rather than
 * taken from material-icons-extended, which would add megabytes for two
 * shapes and give less control over their weight.
 */
@Composable
fun PlayButton(
    isPlaying: Boolean,
    enabled: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val background by animateColorAsState(
        if (isPlaying) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceContainerHigh
        },
        label = "playButtonBackground",
    )
    val tint = MaterialTheme.colorScheme.onSurface
    val label = stringResource(if (isPlaying) R.string.pause else R.string.play)

    Box(
        modifier = modifier
            .size(112.dp)
            .alpha(if (enabled) 1f else 0.35f)
            .clip(CircleShape)
            .background(background)
            .clickable(
                enabled = enabled,
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onToggle,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(
            modifier = Modifier
                .size(42.dp)
                .semantics { contentDescription = label },
        ) {
            if (isPlaying) drawPause(tint) else drawPlay(tint)
        }
    }
}

/** Two rounded bars. */
private fun DrawScope.drawPause(color: Color) {
    val barWidth = size.width * 0.28f
    val gap = size.width * 0.16f
    val left = (size.width - (barWidth * 2 + gap)) / 2f
    val radius = CornerRadius(barWidth * 0.35f)
    drawRoundRect(color, Offset(left, 0f), Size(barWidth, size.height), radius)
    drawRoundRect(color, Offset(left + barWidth + gap, 0f), Size(barWidth, size.height), radius)
}

/** A triangle, nudged right so it looks optically centred in the circle. */
private fun DrawScope.drawPlay(color: Color) {
    val w = size.width * 0.82f
    val left = (size.width - w) / 2f + size.width * 0.06f
    val path = Path().apply {
        moveTo(left, 0f)
        lineTo(left + w, size.height / 2f)
        lineTo(left, size.height)
        close()
    }
    drawPath(path, color)
}
