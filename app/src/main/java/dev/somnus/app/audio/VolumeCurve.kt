package dev.somnus.app.audio

import kotlin.math.log10
import kotlin.math.pow

/**
 * Translation between where a slider sits and how loud that is.
 *
 * Loudness is perceived roughly logarithmically, but a player's volume is a
 * linear amplitude scalar. Wiring a slider straight to it puts every quiet
 * setting in the bottom slice of the travel: at a linear 0.05 and 0.10 the
 * difference is already 6 dB, a doubling, inside five percent of the slider,
 * while the whole top half is barely distinguishable. That is unusable for an
 * app whose entire job happens at low volume in a dark room.
 *
 * So the slider is spread evenly in decibels instead: [RANGE_DB] across the
 * full travel, a quarter of the slider per 10 dB. Stored values stay true
 * amplitude gains, which keeps them meaningful to the media session and keeps
 * the per-sound levels measured by scripts/measure-levels.py valid.
 */
object VolumeCurve {

    /** Total span of the slider. Below this, treat it as off. */
    const val RANGE_DB = 40f

    /** Slider position (0..1) to amplitude gain (0..1). */
    fun gainFor(position: Float): Float {
        val p = position.coerceIn(0f, 1f)
        if (p <= 0f) return 0f
        return 10f.pow(-(1f - p) * RANGE_DB / 20f).coerceIn(0f, 1f)
    }

    /** Amplitude gain (0..1) back to the slider position that produces it. */
    fun positionFor(gain: Float): Float {
        val g = gain.coerceIn(0f, 1f)
        if (g <= 0f) return 0f
        return (1f + 20f * log10(g) / RANGE_DB).coerceIn(0f, 1f)
    }
}
