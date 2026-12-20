package dev.somnus.app.data

import dev.somnus.app.audio.Effects
import dev.somnus.app.audio.Layer
import dev.somnus.app.audio.Mix
import dev.somnus.app.audio.Sound
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
private data class LayerDto(val id: String, val volume: Float)

@Serializable
private data class MixDto(val layers: List<LayerDto> = emptyList())

/**
 * [effects] is null for a mix saved without them: before saved mixes kept
 * their effects, or while the effects were hidden behind the beta switch.
 * Loading such a mix leaves the effects as they are, which is what it always
 * did; only a mix saved with effects puts them back.
 */
@Serializable
private data class SavedMixDto(val name: String, val mix: MixDto, val effects: Effects? = null)

@Serializable
private data class SavedMixesDto(val mixes: List<SavedMixDto> = emptyList())

/**
 * A saved mix: the sounds and their levels, and the effects it was made with,
 * if it was saved with them.
 */
data class SavedMix(val name: String, val mix: Mix, val effects: Effects? = null)

/**
 * How the current mix and the saved mixes are written to DataStore.
 *
 * Sounds are stored by their string id rather than by enum ordinal, so
 * reordering or renaming the [Sound] entries cannot corrupt a saved mix, and
 * a sound this version does not know is dropped rather than failing the whole
 * mix. Unknown fields are ignored, so a newer version's mixes still load.
 */
internal object MixCodec {

    private val json = Json { ignoreUnknownKeys = true }

    fun encodeMix(mix: Mix): String = json.encodeToString(mix.toDto())

    /** Null if [stored] cannot be read, so the caller can leave it untouched. */
    fun decodeMix(stored: String, levels: Int): Mix? =
        runCatching { json.decodeFromString<MixDto>(stored) }
            .getOrNull()
            ?.let { LevelMigration.migrate(it.toMix(), levels) }

    fun encodeSaved(saved: List<SavedMix>): String =
        json.encodeToString(
            SavedMixesDto(saved.map { SavedMixDto(it.name, it.mix.toDto(), it.effects?.coerced()) }),
        )

    /** Null if [stored] cannot be read, so the caller can leave it untouched. */
    fun decodeSaved(stored: String, levels: Int): List<SavedMix>? =
        runCatching { json.decodeFromString<SavedMixesDto>(stored) }
            .getOrNull()
            ?.mixes
            ?.map { SavedMix(it.name, LevelMigration.migrate(it.mix.toMix(), levels), it.effects?.coerced()) }

    private fun MixDto.toMix(): Mix =
        Mix(layers.mapNotNull { dto -> Sound.byId(dto.id)?.let { Layer(it, dto.volume) } })

    private fun Mix.toDto(): MixDto = MixDto(layers.map { LayerDto(it.sound.id, it.volume) })
}
