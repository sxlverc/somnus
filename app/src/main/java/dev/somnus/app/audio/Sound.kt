package dev.somnus.app.audio

import android.content.Context
import androidx.annotation.StringRes
import dev.somnus.app.R

/**
 * Every sound Somnus can play.
 *
 * A sound is either synthesised ([noise] non-null) or backed by an Ogg file in
 * assets. The distinction only matters when building the MediaSource; from
 * [MixPlayer] upwards they behave identically.
 *
 * The file-backed sounds are declared here before the recordings exist. See
 * [availableSounds]: a sound whose asset is missing is shown but not
 * selectable, so the catalogue and the UI never disagree, and dropping files
 * into assets in Phase 6 is all that is needed to enable them.
 */
enum class Sound(
    val id: String,
    @param:StringRes val labelRes: Int,
    val noise: NoiseKind? = null,
    val assetPath: String? = null,
    /**
     * Where this sound's slider starts when it is switched on.
     *
     * Not a cosmetic default. The recordings cannot all be normalised to the
     * same perceived loudness: thunder measures ~9 dB quieter than rain on an
     * integrated basis because its peaks already sit at the ceiling, and
     * flattening that would need a limiter that squashes the thunderclap.
     * Rather than mangle the audio, the difference is absorbed here, so every
     * sound is roughly as loud as every other at its default and the sliders
     * stay useful across their whole travel. Values derive from the measured
     * loudness of the shipped assets - see scripts/process-sounds.sh.
     */
    val defaultVolume: Float = 0.6f,
    /**
     * How much this sound is a *place* rather than a sound, 0 to 1.
     *
     * Sitting in a car is not a noise you add to a mix, it is somewhere you
     * are: everything else should then be heard through the car. A non-zero
     * value low-passes every other layer, scaled by this sound's own slider,
     * so the slider reads as "how enclosed am I" as well as "how loud".
     * Enclosing sounds are not muffled by themselves or by each other - you
     * are inside them.
     */
    val enclosure: Float = 0f,
) {
    // Declaration order is the order of the tiles on screen, paired into rows,
    // so related textures sit next to each other. Reordering is safe: mixes are
    // persisted by `id`, never by ordinal.
    RAIN("rain", R.string.sound_rain, assetPath = "sounds/rain.ogg", defaultVolume = 0.93f),
    THUNDERSTORM("thunderstorm", R.string.sound_thunderstorm, assetPath = "sounds/thunderstorm.ogg", defaultVolume = 1.00f),
    MUFFLED_RAIN("muffled_rain", R.string.sound_muffled_rain, assetPath = "sounds/muffled_rain.ogg", defaultVolume = 0.89f, enclosure = 0.55f),
    CAR("car", R.string.sound_car, assetPath = "sounds/car.ogg", defaultVolume = 0.45f, enclosure = 1.0f),
    WIPERS("wipers", R.string.sound_wipers, assetPath = "sounds/wipers.ogg", defaultVolume = 0.41f),
    CAMPFIRE("campfire", R.string.sound_campfire, assetPath = "sounds/campfire.ogg", defaultVolume = 1.00f),
    FIREPLACE("fireplace", R.string.sound_fireplace, assetPath = "sounds/fireplace.ogg", defaultVolume = 0.91f),
    RAINFOREST("rainforest", R.string.sound_rainforest, assetPath = "sounds/rainforest.ogg", defaultVolume = 0.92f),
    WIND("wind", R.string.sound_wind, assetPath = "sounds/wind.ogg", defaultVolume = 0.60f),
    OCEAN("ocean", R.string.sound_ocean, assetPath = "sounds/ocean.ogg", defaultVolume = 0.44f),
    STREAM("stream", R.string.sound_stream, assetPath = "sounds/stream.ogg", defaultVolume = 0.53f),
    CRICKETS("crickets", R.string.sound_crickets, assetPath = "sounds/crickets.ogg", defaultVolume = 0.39f),
    // The generators are calibrated to the same loudness reference the recorded
    // assets are measured against, so these sit at the nominal slider position.
    BROWN_NOISE("brown_noise", R.string.sound_brown_noise, noise = NoiseKind.BROWN, defaultVolume = 0.60f),
    PINK_NOISE("pink_noise", R.string.sound_pink_noise, noise = NoiseKind.PINK, defaultVolume = 0.60f),
    ;

    /** Synthesised sounds are always available; file-backed ones need their asset. */
    val isGenerated: Boolean get() = noise != null

    companion object {
        fun byId(id: String): Sound? = entries.firstOrNull { it.id == id }
    }
}

/**
 * The sounds that can actually play right now: generated noise always, plus
 * whichever recordings are present in assets.
 */
fun availableSounds(context: Context): Set<Sound> {
    val present = runCatching {
        context.assets.list("sounds")?.toSet().orEmpty()
    }.getOrDefault(emptySet())

    return Sound.entries.filterTo(mutableSetOf()) { sound ->
        sound.isGenerated || sound.assetPath?.substringAfterLast('/') in present
    }
}

/** One sound in a mix, with its own level. */
data class Layer(val sound: Sound, val volume: Float = sound.defaultVolume)

/** A set of layers played together, e.g. rain + campfire. */
data class Mix(val layers: List<Layer> = emptyList()) {
    val isEmpty: Boolean get() = layers.isEmpty()
    fun volumeOf(sound: Sound): Float? = layers.firstOrNull { it.sound == sound }?.volume
    fun contains(sound: Sound): Boolean = layers.any { it.sound == sound }

    /**
     * Drop layers whose sound cannot currently play.
     *
     * Presets and saved mixes name sounds that may have no recording yet.
     * Applying one unfiltered would leave the UI showing an active mix and an
     * enabled play button for something that produces silence.
     */
    fun restrictTo(available: Set<Sound>): Mix = Mix(layers.filter { it.sound in available })
}
