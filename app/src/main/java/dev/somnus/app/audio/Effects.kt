package dev.somnus.app.audio

import kotlinx.serialization.Serializable

/**
 * How the mix is heard, as opposed to what is in it.
 *
 * A sound is something you add: rain, a fire, crickets. An effect is not a
 * sound at all, it is a property of the place you are hearing them from, and
 * it applies to the whole mix at once. Rain heard from inside a tent is the
 * same recording as rain heard in the open; what changed is where you are.
 *
 * Somnus could already do this, but only as a side effect of switching on
 * the car: the engine recording carried an [Sound.enclosure] value that
 * muffled every other layer. That made "indoors" inseparable from "engine
 * running", so being inside a tent with a fire was not expressible. These
 * are the same controls, pulled out and handed over.
 */
@Serializable
data class Effects(
    /**
     * How closed-in you are, 0 to 1.
     *
     * Drives the same low-pass as an enclosing sound does, and combines with
     * one by taking whichever is stronger: you cannot be in two places, so
     * the amounts do not add up.
     */
    val enclosure: Float = 0f,

    /**
     * How far away the mix is, 0 to 1.
     *
     * Distance is not just quieter. Air and walls absorb treble before bass,
     * and the further away a source is the less the two ears disagree about
     * it, so this darkens the sound and narrows the stereo image as well as
     * dropping the level. Doing only one of the three sounds like a volume
     * knob rather than distance.
     */
    val distance: Float = 0f,

    /**
     * How much room is around the sound, 0 to 1.
     *
     * Adds reflections, which is what makes a space feel large.
     */
    val reverb: Float = 0f,
) {
    /** True when nothing is being altered, so the processing can be skipped. */
    val isNeutral: Boolean
        get() = enclosure <= 0f && distance <= 0f && reverb <= 0f

    fun coerced(): Effects = Effects(
        enclosure = enclosure.coerceIn(0f, 1f),
        distance = distance.coerceIn(0f, 1f),
        reverb = reverb.coerceIn(0f, 1f),
    )

    /**
     * How much of the enclosure filter [distance] brings with it.
     *
     * Moving away puts air, and usually a wall, between you and the source,
     * so distance is partly enclosure. Not wholly: something in the next room
     * is dulled but not as closed-in as being inside a car, and taking
     * distance all the way to the enclosed extreme would leave no room to be
     * both at once.
     */
    val distanceEnclosure: Float
        get() = distance.coerceIn(0f, 1f) * DISTANCE_ENCLOSURE

    /**
     * The level [distance] leaves, as a fraction of the original.
     *
     * Stops short of silence: distance should move the mix to the far side of
     * the room, not out of the building. Past about this much the level alone
     * decides whether anything is audible, which makes the top of the control
     * useless.
     */
    val distanceGain: Float
        get() = 1f - distance.coerceIn(0f, 1f) * DISTANCE_ATTENUATION

    companion object {
        val NONE = Effects()

        /** See [distanceEnclosure]. */
        const val DISTANCE_ENCLOSURE = 0.7f

        /** See [distanceGain]. */
        const val DISTANCE_ATTENUATION = 0.65f
    }
}
