package dev.somnus.app.audio

import androidx.annotation.StringRes
import dev.somnus.app.R

/**
 * Every sound Somnus can play.
 *
 * A sound is either synthesised ([noise] non-null) or backed by an Ogg file in
 * assets. The distinction only matters when building the MediaSource; from
 * [MixPlayer] upwards they behave identically.
 */
enum class Sound(
    val id: String,
    @param:StringRes val labelRes: Int,
    val noise: NoiseKind? = null,
    val assetPath: String? = null,
) {
    BROWN_NOISE("brown_noise", R.string.sound_brown_noise, noise = NoiseKind.BROWN),
    PINK_NOISE("pink_noise", R.string.sound_pink_noise, noise = NoiseKind.PINK),
    ;

    companion object {
        fun byId(id: String): Sound? = entries.firstOrNull { it.id == id }
    }
}

/** One sound in a mix, with its own level. */
data class Layer(val sound: Sound, val volume: Float = 0.6f)

/** A set of layers played together, e.g. rain + campfire. */
data class Mix(val layers: List<Layer> = emptyList()) {
    val isEmpty: Boolean get() = layers.isEmpty()
    fun volumeOf(sound: Sound): Float? = layers.firstOrNull { it.sound == sound }?.volume
}
