package dev.somnus.app.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dev.somnus.app.audio.Effects
import dev.somnus.app.audio.Layer
import dev.somnus.app.audio.Mix
import dev.somnus.app.audio.Sound
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "somnus")

@Serializable
private data class LayerDto(val id: String, val volume: Float)

@Serializable
private data class MixDto(val layers: List<LayerDto> = emptyList())

@Serializable
private data class SavedMixDto(val name: String, val mix: MixDto)

@Serializable
private data class SavedMixesDto(val mixes: List<SavedMixDto> = emptyList())

data class SavedMix(val name: String, val mix: Mix)

/**
 * The single source of truth for what is playing and what has been saved.
 *
 * Both the UI and [dev.somnus.app.service.PlaybackService] read these flows,
 * which is what lets the mixer screen change a layer without inventing custom
 * MediaSession commands: the UI edits the repository, the service observes it
 * and applies the change to the player. Play and pause still go through the
 * MediaController as ordinary Player commands.
 *
 * State lives in memory as [StateFlow] and is mirrored to DataStore. Slider
 * drags therefore cost nothing but a flow emission; persistence happens in the
 * background and never blocks the UI.
 *
 * Sounds are persisted by their string id rather than by enum ordinal, so
 * reordering or renaming the [Sound] entries cannot corrupt a saved mix.
 */
class MixRepository private constructor(private val appContext: Context) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val json = Json { ignoreUnknownKeys = true }

    private val _currentMix = MutableStateFlow(Mix())
    val currentMix: StateFlow<Mix> = _currentMix.asStateFlow()

    private val _masterVolume = MutableStateFlow(1f)
    val masterVolume: StateFlow<Float> = _masterVolume.asStateFlow()

    private val _effects = MutableStateFlow(Effects.NONE)
    val effects: StateFlow<Effects> = _effects.asStateFlow()

    private val _savedMixes = MutableStateFlow<List<SavedMix>>(emptyList())
    val savedMixes: StateFlow<List<SavedMix>> = _savedMixes.asStateFlow()

    /** False until the stored state has been read, so the UI can avoid a flash of defaults. */
    private val _loaded = MutableStateFlow(false)
    val loaded: StateFlow<Boolean> = _loaded.asStateFlow()

    init {
        scope.launch { restore() }
    }

    private suspend fun restore() {
        val prefs = appContext.dataStore.data.first()
        // Mixes stored before the files were re-levelled carry no version.
        val levels = prefs[KEY_LEVELS_VERSION] ?: LevelMigration.UNVERSIONED
        var migratedCurrent: MixDto? = null
        var migratedSaved: SavedMixesDto? = null

        prefs[KEY_CURRENT_MIX]?.let { stored ->
            runCatching { json.decodeFromString<MixDto>(stored) }
                .getOrNull()
                ?.let {
                    _currentMix.value = LevelMigration.migrate(it.toMix(), levels)
                    migratedCurrent = _currentMix.value.toDto()
                }
        }
        prefs[KEY_MASTER_VOLUME]?.let { _masterVolume.value = it.coerceIn(0f, 1f) }
        prefs[KEY_EFFECTS]?.let { stored ->
            runCatching { json.decodeFromString<Effects>(stored) }
                .onSuccess { _effects.value = it.coerced() }
        }
        prefs[KEY_SAVED_MIXES]?.let { stored ->
            runCatching { json.decodeFromString<SavedMixesDto>(stored) }
                .getOrNull()
                ?.let { dto ->
                    _savedMixes.value = dto.mixes.map {
                        SavedMix(it.name, LevelMigration.migrate(it.mix.toMix(), levels))
                    }
                    migratedSaved = SavedMixesDto(
                        _savedMixes.value.map { SavedMixDto(it.name, it.mix.toDto()) },
                    )
                }
        }

        if (levels < LevelMigration.CURRENT) {
            // The migrated mixes and the version that says they are migrated
            // go in one transaction: a crash between two writes would either
            // lose the migration or run it twice, and running it twice would
            // turn every moved slider down by the level change again. Only
            // what was read and migrated is written back; anything unreadable
            // is left exactly as it was.
            val current = migratedCurrent
            val saved = migratedSaved
            appContext.dataStore.edit {
                if (current != null) it[KEY_CURRENT_MIX] = json.encodeToString(current)
                if (saved != null) it[KEY_SAVED_MIXES] = json.encodeToString(saved)
                it[KEY_LEVELS_VERSION] = LevelMigration.CURRENT
            }
        }
        _loaded.value = true
    }

    // ------------------------------------------------------------- mutations

    fun toggle(sound: Sound) {
        val mix = _currentMix.value
        _currentMix.value = if (mix.contains(sound)) {
            Mix(mix.layers.filterNot { it.sound == sound })
        } else {
            Mix(mix.layers + Layer(sound))
        }
        persistCurrent()
    }

    fun setLayerVolume(sound: Sound, volume: Float) {
        val clamped = volume.coerceIn(0f, 1f)
        _currentMix.value = Mix(
            _currentMix.value.layers.map {
                if (it.sound == sound) it.copy(volume = clamped) else it
            },
        )
        persistCurrent()
    }

    fun setEffects(effects: Effects) {
        val clamped = effects.coerced()
        if (clamped == _effects.value) return
        _effects.value = clamped
        scope.launch {
            appContext.dataStore.edit { it[KEY_EFFECTS] = json.encodeToString(clamped) }
        }
    }

    fun setMasterVolume(volume: Float) {
        _masterVolume.value = volume.coerceIn(0f, 1f)
        scope.launch {
            appContext.dataStore.edit { it[KEY_MASTER_VOLUME] = _masterVolume.value }
        }
    }

    fun apply(mix: Mix) {
        _currentMix.value = mix
        persistCurrent()
    }

    fun saveCurrentAs(name: String) {
        val trimmed = name.trim().ifEmpty { return }
        val existing = _savedMixes.value.filterNot { it.name.equals(trimmed, ignoreCase = true) }
        _savedMixes.value = existing + SavedMix(trimmed, _currentMix.value)
        persistSaved()
    }

    fun delete(name: String) {
        _savedMixes.value = _savedMixes.value.filterNot { it.name == name }
        persistSaved()
    }

    private fun persistCurrent() {
        val dto = _currentMix.value.toDto()
        scope.launch {
            appContext.dataStore.edit { it[KEY_CURRENT_MIX] = json.encodeToString(dto) }
        }
    }

    private fun persistSaved() {
        val dto = SavedMixesDto(_savedMixes.value.map { SavedMixDto(it.name, it.mix.toDto()) })
        scope.launch {
            appContext.dataStore.edit { it[KEY_SAVED_MIXES] = json.encodeToString(dto) }
        }
    }

    private fun MixDto.toMix(): Mix =
        Mix(layers.mapNotNull { dto -> Sound.byId(dto.id)?.let { Layer(it, dto.volume) } })

    private fun Mix.toDto(): MixDto = MixDto(layers.map { LayerDto(it.sound.id, it.volume) })

    companion object {
        private val KEY_CURRENT_MIX = stringPreferencesKey("current_mix")
        private val KEY_SAVED_MIXES = stringPreferencesKey("saved_mixes")
        private val KEY_MASTER_VOLUME = floatPreferencesKey("master_volume")
        private val KEY_EFFECTS = stringPreferencesKey("effects")

        /** Which master of the sound files the stored volumes were set against. */
        private val KEY_LEVELS_VERSION = intPreferencesKey("levels_version")

        @Volatile
        private var instance: MixRepository? = null

        /**
         * One instance per process. The UI and the playback service are in the
         * same process, so this is what keeps them looking at identical state.
         */
        fun get(context: Context): MixRepository =
            instance ?: synchronized(this) {
                instance ?: MixRepository(context.applicationContext).also { instance = it }
            }
    }
}
