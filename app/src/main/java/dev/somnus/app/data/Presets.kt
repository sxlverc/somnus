package dev.somnus.app.data

import androidx.annotation.StringRes
import dev.somnus.app.R
import dev.somnus.app.audio.Layer
import dev.somnus.app.audio.Mix
import dev.somnus.app.audio.Sound

/**
 * Built-in mixes.
 *
 * Levels are deliberately uneven: the bed of a mix sits loud and the
 * punctuating sounds (thunder, crickets) sit well under it, so nothing
 * startles someone who is already half asleep.
 */
data class Preset(@param:StringRes val labelRes: Int, val mix: Mix)

val PRESETS: List<Preset> = listOf(
    Preset(
        R.string.preset_rainforest,
        Mix(
            listOf(
                Layer(Sound.RAINFOREST, 0.70f),
                Layer(Sound.RAIN, 0.35f),
                Layer(Sound.CRICKETS, 0.25f),
            ),
        ),
    ),
    Preset(
        R.string.preset_campfire,
        Mix(
            listOf(
                Layer(Sound.CAMPFIRE, 0.75f),
                Layer(Sound.WIND, 0.30f),
                Layer(Sound.CRICKETS, 0.20f),
            ),
        ),
    ),
    Preset(
        R.string.preset_cozy_storm,
        Mix(
            listOf(
                Layer(Sound.RAIN, 0.75f),
                Layer(Sound.THUNDERSTORM, 0.30f),
                Layer(Sound.WIND, 0.35f),
            ),
        ),
    ),
    Preset(
        R.string.preset_seaside,
        Mix(
            listOf(
                Layer(Sound.OCEAN, 0.80f),
                Layer(Sound.WIND, 0.30f),
            ),
        ),
    ),
    Preset(
        R.string.preset_hearth,
        Mix(
            listOf(
                Layer(Sound.FIREPLACE, 0.75f),
                Layer(Sound.MUFFLED_RAIN, 0.30f),
            ),
        ),
    ),
    Preset(
        R.string.preset_night_drive,
        Mix(
            listOf(
                Layer(Sound.WIPERS, 0.70f),
                Layer(Sound.MUFFLED_RAIN, 0.30f),
                Layer(Sound.THUNDERSTORM, 0.15f),
            ),
        ),
    ),
)
