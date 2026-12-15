package dev.somnus.app.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dev.somnus.app.ui.theme.Accent
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

private val Context.settingsStore: DataStore<Preferences> by
    preferencesDataStore(name = "somnus_settings")

/**
 * The handful of preferences worth keeping.
 *
 * Deliberately small. Every option is one more decision to make at bedtime,
 * so this holds only things people genuinely differ on: how the app looks,
 * how abruptly it starts, whether it is allowed to touch the network, and
 * whether it should hand over things that are not finished yet.
 *
 * Kept apart from [MixRepository] and in its own DataStore file, because
 * settings and the current mix change for unrelated reasons and at very
 * different rates.
 */
class SettingsRepository private constructor(private val appContext: Context) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _accent = MutableStateFlow(Accent.DEFAULT)
    val accent: StateFlow<Accent> = _accent.asStateFlow()

    private val _fadeInSeconds = MutableStateFlow(DEFAULT_FADE_IN_SECONDS)
    val fadeInSeconds: StateFlow<Float> = _fadeInSeconds.asStateFlow()

    private val _autoCheckUpdates = MutableStateFlow(true)
    val autoCheckUpdates: StateFlow<Boolean> = _autoCheckUpdates.asStateFlow()

    /**
     * Whether to take the unfinished things: pre-release builds from the
     * updater, and the features listed in [BetaFeature] inside the app.
     *
     * Off by default, and off is the honest default - someone who has not
     * asked for half-finished work should not be given it by an app whose
     * whole job is to be dull and reliable at 1 a.m.
     */
    private val _beta = MutableStateFlow(false)
    val beta: StateFlow<Boolean> = _beta.asStateFlow()

    /**
     * Completed once the stored values are in, so a caller that must not act
     * on a default can wait for the real one.
     *
     * The flows start at their defaults and are filled in asynchronously, so
     * anything reading `.value` during the first moments of a cold start gets
     * the default rather than the setting. For most of these that is a brief
     * cosmetic wrong colour. For [autoCheckUpdates] it is not: the default is
     * on, so an app opened and read too early would make exactly the network
     * request that someone turned off, which is the one promise this app
     * makes that a mistake cannot be taken back.
     */
    private val restored = CompletableDeferred<Unit>()

    init {
        scope.launch {
            try {
                restore()
            } finally {
                // In a finally, so a failed read leaves callers free to carry
                // on with the defaults rather than waiting for ever.
                restored.complete(Unit)
            }
        }
    }

    suspend fun awaitRestored() {
        restored.await()
    }

    private suspend fun restore() {
        val prefs = appContext.settingsStore.data.first()
        _accent.value = Accent.fromId(prefs[KEY_ACCENT])
        _fadeInSeconds.value = prefs[KEY_FADE_IN]?.coerceIn(0f, MAX_FADE_IN_SECONDS)
            ?: DEFAULT_FADE_IN_SECONDS
        _autoCheckUpdates.value = prefs[KEY_AUTO_UPDATES] ?: true
        _beta.value = prefs[KEY_BETA] ?: false
    }

    fun setAccent(accent: Accent) {
        _accent.value = accent
        scope.launch { appContext.settingsStore.edit { it[KEY_ACCENT] = accent.id } }
    }

    fun setFadeInSeconds(seconds: Float) {
        val clamped = seconds.coerceIn(0f, MAX_FADE_IN_SECONDS)
        _fadeInSeconds.value = clamped
        scope.launch { appContext.settingsStore.edit { it[KEY_FADE_IN] = clamped } }
    }

    fun setAutoCheckUpdates(enabled: Boolean) {
        _autoCheckUpdates.value = enabled
        scope.launch { appContext.settingsStore.edit { it[KEY_AUTO_UPDATES] = enabled } }
    }

    /**
     * Turning this off does not uninstall a beta that is already running. It
     * stops new ones being offered, and the next stable release higher than
     * the installed build takes over from there.
     */
    fun setBeta(enabled: Boolean) {
        _beta.value = enabled
        scope.launch { appContext.settingsStore.edit { it[KEY_BETA] = enabled } }
    }

    companion object {
        const val DEFAULT_FADE_IN_SECONDS = 2.5f
        const val MAX_FADE_IN_SECONDS = 20f

        private val KEY_ACCENT = stringPreferencesKey("accent")
        private val KEY_FADE_IN = floatPreferencesKey("fade_in_seconds")
        private val KEY_AUTO_UPDATES = booleanPreferencesKey("auto_check_updates")
        private val KEY_BETA = booleanPreferencesKey("beta_features")

        @Volatile
        private var instance: SettingsRepository? = null

        fun get(context: Context): SettingsRepository =
            instance ?: synchronized(this) {
                instance ?: SettingsRepository(context.applicationContext).also { instance = it }
            }
    }
}
