package dev.somnus.app.data

import dev.somnus.app.audio.Layer
import dev.somnus.app.audio.Mix
import kotlin.math.abs
import kotlin.math.pow

/**
 * Carries stored volumes across a change in the sound files' own levels.
 *
 * A stored volume is a plain amplitude gain, so it only means something
 * together with the level of the file it is applied to. When the files were
 * re-mastered (levels version 2) campfire came up 21 dB and crickets went down
 * 4: a mix saved before that, replayed unchanged, would be a different mix -
 * and the first thing heard after the update would be a campfire 21 dB louder
 * than the night before.
 *
 * Two cases, because a stored volume can mean two different things:
 *
 * - **Still at the old default.** The user never chose this level; the app
 *   did, and the default was the broken part - campfire sat pinned at 1.00 and
 *   was still too quiet. Moved to the new default, where every sound is
 *   equally loud. (Detected exactly: an untouched layer stores the default
 *   float itself.)
 * - **Moved by the user.** That is a balance someone chose by ear. Rescaled by
 *   exactly how much that file changed, so it sounds as it did. Never louder
 *   than the slider allows: clamped to 1, which can only make it quieter.
 *
 * Generated noise is untouched: it was already calibrated to the reference
 * the files now share.
 */
object LevelMigration {

    /** Bump when the files' levels change again, and add a table for it. */
    const val CURRENT = 2

    /** Version assumed when nothing was ever recorded: everything before this existed. */
    const val UNVERSIONED = 1

    /** defaultVolume of each recorded sound in levels version 1. */
    internal val V1_DEFAULTS: Map<String, Float> = mapOf(
        "rain" to 0.78f,
        "thunderstorm" to 1.00f,
        "muffled_rain" to 0.89f,
        "car" to 0.45f,
        "wipers" to 0.41f,
        "campfire" to 1.00f,
        "fireplace" to 0.91f,
        "rainforest" to 0.92f,
        "wind" to 0.60f,
        "ocean" to 0.44f,
        "stream" to 0.53f,
        "crickets" to 0.39f,
    )

    /**
     * How far each file's level moved from version 1 to 2, in dB (new minus
     * old), measured the way the files are mastered: the median of EBU R128
     * short-term loudness. From scripts/remaster-assets.py's input and output.
     */
    internal val V2_CHANGE_DB: Map<String, Float> = mapOf(
        "rain" to 3.4f,           // -28.4 -> -25.0 LUFS (a new recording)
        "thunderstorm" to 17.1f,  // -42.1 -> -25.0
        "muffled_rain" to 4.2f,   // -32.6 -> -28.4 (a new recording, kept 3.4 dB under: its slider also drives the muffle)
        "car" to -0.4f,           // -22.1 -> -22.5 (kept 2.5 dB over, same reason)
        "wipers" to -3.0f,        // -22.0 -> -25.0
        "campfire" to 21.5f,      // -46.5 -> -25.0 (a new recording)
        "fireplace" to 3.7f,      // -28.7 -> -25.0 (a new recording)
        "rainforest" to 4.7f,     // -29.6 -> -24.9
        "wind" to 0.9f,           // -25.9 -> -25.0
        "ocean" to -2.8f,         // -22.3 -> -25.1
        "stream" to -1.3f,        // -23.8 -> -25.1
        "crickets" to -3.9f,      // -21.1 -> -25.0
    )

    fun migrate(mix: Mix, from: Int): Mix {
        if (from >= CURRENT) return mix
        return Mix(mix.layers.map { migrate(it) })
    }

    private fun migrate(layer: Layer): Layer {
        val id = layer.sound.id
        val change = V2_CHANGE_DB[id] ?: return layer
        val oldDefault = V1_DEFAULTS[id]
        val volume = if (oldDefault != null && abs(layer.volume - oldDefault) < DEFAULT_MATCH) {
            layer.sound.defaultVolume
        } else {
            (layer.volume * 10f.pow(-change / 20f)).coerceIn(0f, 1f)
        }
        return layer.copy(volume = volume)
    }

    /** Stored defaults are the float itself, so this only absorbs float noise. */
    private const val DEFAULT_MATCH = 1e-4f
}
