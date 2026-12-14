package dev.somnus.app.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.somnus.app.R
import dev.somnus.app.audio.Sound
import dev.somnus.app.audio.VolumeCurve

/**
 * One sound in the grid.
 *
 * Active tiles do not get brighter, they get *warmer*: a faint accent wash and
 * an outline, so the difference reads clearly in a dark room without anything
 * on screen becoming a light source. The volume slider only appears once the
 * sound is on, which keeps the resting grid calm.
 */
@Composable
fun SoundTile(
    sound: Sound,
    active: Boolean,
    enabled: Boolean,
    volume: Float,
    onToggle: () -> Unit,
    onVolumeChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    val background by animateColorAsState(
        when {
            !enabled -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
            active -> MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
            else -> MaterialTheme.colorScheme.surfaceContainer
        },
        animationSpec = tween(220),
        label = "tileBackground",
    )
    val outline by animateColorAsState(
        if (active) MaterialTheme.colorScheme.primary.copy(alpha = 0.55f) else Color.Transparent,
        animationSpec = tween(220),
        label = "tileOutline",
    )

    Column(
        modifier = modifier
            .clip(RoundedCornerShape(20.dp))
            .background(background)
            .border(1.dp, outline, RoundedCornerShape(20.dp))
            .clickable(enabled = enabled, role = Role.Switch, onClick = onToggle)
            .padding(horizontal = 16.dp, vertical = 14.dp)
            .heightIn(min = 92.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            ActivityDot(active = active, enabled = enabled)
            Text(
                text = stringResource(sound.labelRes),
                style = MaterialTheme.typography.bodyLarge,
                color = if (enabled) {
                    MaterialTheme.colorScheme.onSurface
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                modifier = Modifier.padding(start = 10.dp),
            )
        }

        if (!enabled) {
            Text(
                text = stringResource(R.string.not_yet_available),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                modifier = Modifier.padding(top = 6.dp, start = 18.dp),
                textAlign = TextAlign.Start,
            )
        }

        AnimatedVisibility(visible = active && enabled) {
            Slider(
                // Decibels on the slider, amplitude gain in the mix; see
                // VolumeCurve for why a linear slider is unusable here.
                value = VolumeCurve.positionFor(volume),
                onValueChange = { onVolumeChange(VolumeCurve.gainFor(it)) },
                modifier = Modifier.fillMaxWidth(),
                colors = SliderDefaults.colors(
                    thumbColor = MaterialTheme.colorScheme.primary,
                    activeTrackColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.75f),
                    inactiveTrackColor = MaterialTheme.colorScheme.outline,
                ),
            )
        }
    }
}

/** A small dot that fills in when the sound is part of the mix. */
@Composable
private fun ActivityDot(active: Boolean, enabled: Boolean) {
    val alpha by animateFloatAsState(
        if (active) 1f else 0.28f,
        animationSpec = tween(220),
        label = "dotAlpha",
    )
    Box(
        modifier = Modifier
            .size(8.dp)
            .alpha(if (enabled) alpha else 0.2f)
            .clip(RoundedCornerShape(4.dp))
            .background(
                if (active) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
            ),
    )
}
