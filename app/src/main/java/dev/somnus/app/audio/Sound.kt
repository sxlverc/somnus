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
) {
    // Declaration order is the order of the tiles on screen, paired into rows,
    // so related textures sit next to each other. Reordering is safe: mixes are
    // persisted by `id`, never by ordinal.
    RAIN("rain", R.string.sound_rain, assetPath = "sounds/rain.ogg"),
    THUNDERSTORM("thunderstorm", R.string.sound_thunderstorm, assetPath = "sounds/thunderstorm.ogg"),
    MUFFLED_RAIN("muffled_rain", R.string.sound_muffled_rain, assetPath = "sounds/muffled_rain.ogg"),
    WIPERS("wipers", R.string.sound_wipers, assetPath = "sounds/wipers.ogg"),
    CAMPFIRE("campfire", R.string.sound_campfire, assetPath = "sounds/campfire.ogg"),
    FIREPLACE("fireplace", R.string.sound_fireplace, assetPath = "sounds/fireplace.ogg"),
    RAINFOREST("rainforest", R.string.sound_rainforest, assetPath = "sounds/rainforest.ogg"),
    WIND("wind", R.string.sound_wind, assetPath = "sounds/wind.ogg"),
    OCEAN("ocean", R.string.sound_ocean, assetPath = "sounds/ocean.ogg"),
    STREAM("stream", R.string.sound_stream, assetPath = "sounds/stream.ogg"),
    CRICKETS("crickets", R.string.sound_crickets, assetPath = "sounds/crickets.ogg"),
    BROWN_NOISE("brown_noise", R.string.sound_brown_noise, noise = NoiseKind.BROWN),
    PINK_NOISE("pink_noise", R.string.sound_pink_noise, noise = NoiseKind.PINK),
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
data class Layer(val sound: Sound, val volume: Float = 0.6f)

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
