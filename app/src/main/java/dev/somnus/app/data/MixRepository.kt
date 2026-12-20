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
import kotlinx.serialization.json.Json

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "somnus")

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
 * How mixes are written is [MixCodec]'s business.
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
        var migratedCurrent: String? = null
        var migratedSaved: String? = null

        prefs[KEY_CURRENT_MIX]?.let { stored ->
            MixCodec.decodeMix(stored, levels)?.let {
                _currentMix.value = it
                migratedCurrent = MixCodec.encodeMix(it)
            }
        }
        prefs[KEY_MASTER_VOLUME]?.let { _masterVolume.value = it.coerceIn(0f, 1f) }
        prefs[KEY_EFFECTS]?.let { stored ->
            runCatching { json.decodeFromString<Effects>(stored) }
                .onSuccess { _effects.value = it.coerced() }
        }
        prefs[KEY_SAVED_MIXES]?.let { stored ->
            MixCodec.decodeSaved(stored, levels)?.let {
                _savedMixes.value = it
                migratedSaved = MixCodec.encodeSaved(it)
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
                if (current != null) it[KEY_CURRENT_MIX] = current
                if (saved != null) it[KEY_SAVED_MIXES] = saved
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

    /**
     * Load a saved mix: its sounds, restricted to those that can play, and
     * its effects if it was saved with them.
     */
    fun apply(saved: SavedMix, available: Set<Sound>) {
        apply(saved.mix.restrictTo(available))
        saved.effects?.let { setEffects(it) }
    }

    /**
     * Save what is playing under [name], replacing a mix of the same name.
     *
     * With [withEffects], the effects are saved too - even when they are all
     * off, so that loading the mix later turns off whatever is on by then and
     * the scene comes back as it was. Without, loading it leaves the effects
     * alone: someone who cannot see the effects should not have a saved mix
     * quietly change them.
     */
    fun saveCurrentAs(name: String, withEffects: Boolean) {
        val trimmed = name.trim().ifEmpty { return }
        val existing = _savedMixes.value.filterNot { it.name.equals(trimmed, ignoreCase = true) }
        val effects = if (withEffects) _effects.value else null
        _savedMixes.value = existing + SavedMix(trimmed, _currentMix.value, effects)
        persistSaved()
    }

    fun delete(name: String) {
        _savedMixes.value = _savedMixes.value.filterNot { it.name == name }
        persistSaved()
    }

    private fun persistCurrent() {
        val stored = MixCodec.encodeMix(_currentMix.value)
        scope.launch {
            appContext.dataStore.edit { it[KEY_CURRENT_MIX] = stored }
        }
    }

    private fun persistSaved() {
        val stored = MixCodec.encodeSaved(_savedMixes.value)
        scope.launch {
            appContext.dataStore.edit { it[KEY_SAVED_MIXES] = stored }
        }
    }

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
