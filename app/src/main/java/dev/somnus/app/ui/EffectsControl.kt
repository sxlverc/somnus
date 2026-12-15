package dev.somnus.app.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.somnus.app.R
import dev.somnus.app.audio.Effects

/**
 * The three mix-wide effects, behind a row you have to open.
 *
 * Folded away by default. Most nights are a sound and a volume, and three
 * sliders sitting permanently under the grid would make the resting screen
 * busier for a control that is rarely touched - the same reason a sound tile
 * only shows its slider once the sound is on.
 *
 * The header is lit whenever any effect is non-zero, so a glance says the mix
 * is being coloured even with the section closed. Otherwise a distance left on
 * from last night would be an unexplained dullness with its cause hidden one
 * tap away.
 *
 * Opening it scrolls it into view. This section is the last thing in the list,
 * so its three sliders unfold below the bottom of the screen: without this the
 * header reads as a control that does nothing when tapped.
 */
@Composable
fun EffectsControl(
    effects: Effects,
    onChange: (Effects) -> Unit,
    modifier: Modifier = Modifier,
) {
    var expanded by remember { mutableStateOf(false) }
    val active = !effects.isNeutral
    val bringIntoView = remember { BringIntoViewRequester() }

    val headerColor by animateColorAsState(
        if (active) {
            MaterialTheme.colorScheme.primary
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant
        },
        animationSpec = tween(220),
        label = "effectsHeader",
    )

    Column(
        modifier = modifier
            .fillMaxWidth()
            .bringIntoViewRequester(bringIntoView)
            .clip(RoundedCornerShape(20.dp))
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .padding(horizontal = 16.dp, vertical = 4.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { expanded = !expanded }
                // A target that can be hit in the dark without looking.
                .heightIn(min = 48.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                stringResource(R.string.effects),
                style = MaterialTheme.typography.labelLarge,
                color = headerColor,
            )
            Text(
                // An arrow rather than an icon: the app ships no icon font,
                // and this is legible at a glance either way.
                text = if (expanded) "⌃" else "⌄",
                style = MaterialTheme.typography.labelLarge,
                color = headerColor,
            )
        }

        AnimatedVisibility(visible = expanded) {
            // Asked for once the expansion has settled, not when it starts:
            // during the animation the card is still growing, so a request
            // made then scrolls to a height the section is about to outgrow
            // and leaves the last slider under the edge of the screen again.
            val settled = transition.currentState == transition.targetState
            LaunchedEffect(settled) {
                if (settled && transition.targetState == EnterExitState.Visible) {
                    bringIntoView.bringIntoView()
                }
            }

            Column(modifier = Modifier.padding(bottom = 8.dp)) {
                Text(
                    stringResource(R.string.effects_explain),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
                    modifier = Modifier.padding(bottom = 4.dp),
                )
                EffectSlider(
                    label = stringResource(R.string.effect_enclosure),
                    value = effects.enclosure,
                    onValueChange = { onChange(effects.copy(enclosure = it)) },
                )
                EffectSlider(
                    label = stringResource(R.string.effect_distance),
                    value = effects.distance,
                    onValueChange = { onChange(effects.copy(distance = it)) },
                )
                EffectSlider(
                    label = stringResource(R.string.effect_reverb),
                    value = effects.reverb,
                    onValueChange = { onChange(effects.copy(reverb = it)) },
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
                    TextButton(
                        onClick = { onChange(Effects.NONE) },
                        enabled = active,
                    ) { Text(stringResource(R.string.effects_reset)) }
                }
            }
        }
    }
}

/**
 * One effect's row.
 *
 * Linear, unlike the volume sliders. These are not loudness: "half as closed
 * in" is a meaningful position on the travel, so there is no perceptual curve
 * to undo and [dev.somnus.app.audio.VolumeCurve] would only make the top of
 * each control crowded.
 */
@Composable
private fun EffectSlider(
    label: String,
    value: Float,
    onValueChange: (Float) -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            // A fixed column, so the three sliders start on the same line
            // rather than stepping in and out with the length of each word.
            modifier = Modifier.width(76.dp),
        )
        Slider(
            value = value,
            onValueChange = onValueChange,
            modifier = Modifier.weight(1f).padding(start = 8.dp),
            colors = SliderDefaults.colors(
                thumbColor = MaterialTheme.colorScheme.primary,
                activeTrackColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.75f),
                inactiveTrackColor = MaterialTheme.colorScheme.outline,
            ),
        )
    }
}
