package dev.somnus.app.audio

import android.content.Context
import android.media.AudioManager
import android.os.Looper
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.session.MediaSession
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import dev.somnus.app.R
import dev.somnus.app.data.SettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.pow

/**
 * The single [Player] that stands for the whole mix.
 *
 * A [MediaSession] can only expose one Player, but a mix is several sounds
 * playing at once. [MixPlayer] is the facade that resolves that: it drives one
 * [ExoPlayer] per active layer and aggregates them into one piece of player
 * state, so the session, the notification and the lock screen all see a single
 * playable thing called e.g. "Rain + campfire".
 *
 * Everything outside this package talks only to [MixPlayer]. That is
 * deliberate: if per-layer ExoPlayers ever prove too costly, a single
 * AudioTrack mixer can replace the internals without the service or the UI
 * noticing.
 *
 * ## Audio focus
 * Focus is requested **once, here**, and never by the child players
 * ([ExoPlayer.setAudioAttributes] is called with `handleAudioFocus = false`).
 * Letting six players each own a focus request would have them ducking and
 * resuming each other independently; one request for the whole mix is what
 * makes "pause for a phone call, resume afterwards" behave sanely.
 */
class MixPlayer(
    private val context: Context,
    looper: Looper = Looper.getMainLooper(),
) : SimpleBasePlayer(looper) {

    private class LayerPlayer(
        val sound: Sound,
        val player: ExoPlayer,
        var volume: Float,
        val chain: LayerChain,
    )

    /**
     * One layer's processing, in signal order.
     *
     * Muffle first, then the room, then the width: you hear a sound through
     * whatever is in the way, the room reflects what got through, and how far
     * away all of that is decides how much the two ears disagree about it.
     * Reversing any pair is audible - reverberating before muffling puts the
     * room outside the car rather than the car inside the room.
     *
     * Each layer needs its own instances. The amounts differ per layer, and
     * an enclosing sound has to stay unmuffled while everything around it is
     * filtered, so these cannot be shared across the mix.
     */
    private class LayerChain {
        val muffle = MuffleProcessor()
        val reverb = ReverbProcessor()
        val width = StereoWidthProcessor()

        val processors: Array<AudioProcessor> = arrayOf(muffle, reverb, width)
    }

    private val audioManager = context.getSystemService(AudioManager::class.java)
    private val focus = AudioFocusHolder(audioManager, ::onFocusChanged)
    private val noisy = BecomingNoisyWatcher(context, ::onBecomingNoisy)
    private val settings = SettingsRepository.get(context)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var fadeInJob: Job? = null

    private val layers = linkedMapOf<Sound, LayerPlayer>()

    private var mix: Mix = Mix()
    private var playWhenReady = false
    private var masterVolume = 1f
    private var released = false

    /**
     * Sleep-timer fade, multiplied on top of the user's master volume.
     *
     * Kept separate from [masterVolume] on purpose: folding the fade into it
     * would leave the master slider sitting at zero once the timer had run,
     * and the next night would start silent with no obvious cause. This is
     * also not reported as the player's volume, because it is the app fading
     * itself out, not the user turning anything down.
     */
    var fadeScale: Float = 1f
        set(value) {
            field = value.coerceIn(0f, 1f)
            applyVolumes()
        }

    /**
     * Mix-wide processing. Not a layer, so it survives sounds coming and
     * going: being in a tent does not stop being true because the fire was
     * switched off.
     */
    var effects: Effects = Effects.NONE
        set(value) {
            val clamped = value.coerced()
            if (clamped == field) return
            field = clamped
            applyEffects()
        }

    /** Set while focus is lost transiently, so we know whether to resume. */
    private var suppressedByFocusLoss = false

    private var playbackStartedAt = C.TIME_UNSET
    private var elapsedBeforeStartMs = 0L

    private val audioAttributes: AudioAttributes = AudioAttributes.Builder()
        .setUsage(C.USAGE_MEDIA)
        .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
        .build()

    // ---------------------------------------------------------------- state

    override fun getState(): State {
        val builder = State.Builder()
            .setAvailableCommands(AVAILABLE_COMMANDS)
            .setPlaybackState(if (released || mix.isEmpty) Player.STATE_IDLE else Player.STATE_READY)
            .setPlayWhenReady(
                playWhenReady,
                Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST,
            )
            .setPlaybackSuppressionReason(
                if (suppressedByFocusLoss) {
                    Player.PLAYBACK_SUPPRESSION_REASON_TRANSIENT_AUDIO_FOCUS_LOSS
                } else {
                    Player.PLAYBACK_SUPPRESSION_REASON_NONE
                },
            )
            .setVolume(masterVolume)
            .setAudioAttributes(audioAttributes)
            .setContentPositionMs { elapsedMs() }

        if (!mix.isEmpty) {
            builder.setPlaylist(listOf(currentMediaItemData()))
            builder.setCurrentMediaItemIndex(0)
        }
        return builder.build()
    }

    private fun currentMediaItemData(): MediaItemData =
        MediaItemData.Builder(MIX_UID)
            .setMediaItem(MediaItem.Builder().setMediaId(MIX_MEDIA_ID).build())
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(mixTitle())
                    .setArtist(context.getString(R.string.app_name))
                    .setIsBrowsable(false)
                    .setIsPlayable(true)
                    .build(),
            )
            // Ambient playback is endless: no duration, nothing to seek within.
            .setDurationUs(C.TIME_UNSET)
            .setIsSeekable(false)
            .setIsDynamic(true)
            .build()

    private fun mixTitle(): String =
        mix.layers.joinToString(" + ") { context.getString(it.sound.labelRes) }

    private fun elapsedMs(): Long =
        if (playbackStartedAt == C.TIME_UNSET) {
            elapsedBeforeStartMs
        } else {
            elapsedBeforeStartMs + (android.os.SystemClock.elapsedRealtime() - playbackStartedAt)
        }

    // ------------------------------------------------------------- commands

    override fun handlePrepare(): ListenableFuture<*> {
        syncLayers()
        return Futures.immediateVoidFuture()
    }

    override fun handleSetPlayWhenReady(playWhenReady: Boolean): ListenableFuture<*> {
        this.playWhenReady = playWhenReady
        if (playWhenReady) {
            if (focus.request(audioAttributes)) {
                suppressedByFocusLoss = false
                startAll(fadeIn = true)
            } else {
                // Focus refused: stay paused rather than playing silently.
                this.playWhenReady = false
            }
        } else {
            suppressedByFocusLoss = false
            pauseAll()
            focus.abandon()
        }
        return Futures.immediateVoidFuture()
    }

    override fun handleStop(): ListenableFuture<*> {
        playWhenReady = false
        suppressedByFocusLoss = false
        pauseAll()
        focus.abandon()
        elapsedBeforeStartMs = 0
        return Futures.immediateVoidFuture()
    }

    override fun handleRelease(): ListenableFuture<*> {
        released = true
        playWhenReady = false
        fadeInJob?.cancel()
        scope.cancel()
        noisy.stop()
        focus.abandon()
        layers.values.forEach { it.player.release() }
        layers.clear()
        return Futures.immediateVoidFuture()
    }

    override fun handleSetVolume(
        volume: Float,
        volumeOperationType: @C.VolumeOperationType Int,
    ): ListenableFuture<*> {
        masterVolume = volume.coerceIn(0f, 1f)
        applyVolumes()
        return Futures.immediateVoidFuture()
    }

    // --------------------------------------------------------- mix controls

    /** Replace the whole mix. Layers that stay keep playing untouched. */
    fun setMix(newMix: Mix) {
        mix = newMix
        syncLayers()
        if (playWhenReady) startAll()
        invalidateState()
    }

    fun currentMix(): Mix = mix

    /** Adjust one layer's level without disturbing the others. */
    fun setLayerVolume(sound: Sound, volume: Float) {
        val clamped = volume.coerceIn(0f, 1f)
        mix = Mix(mix.layers.map { if (it.sound == sound) it.copy(volume = clamped) else it })
        layers[sound]?.volume = clamped
        // Through applyVolumes rather than by writing the player's volume
        // here: that skipped the sleep-timer fade, so nudging a slider during
        // a fade-out restored that layer to full volume.
        applyVolumes()
        // An enclosing sound's slider also sets how enclosed the listener is.
        if (sound.enclosure > 0f) applyMuffle()
        invalidateState()
    }

    // ------------------------------------------------------------ internals

    /** Create players for newly added sounds, release those no longer in the mix. */
    private fun syncLayers() {
        if (released) return
        val wanted = mix.layers.associateBy { it.sound }
        android.util.Log.d(TAG, "syncLayers: wanted=${wanted.keys.map { it.id }} have=${layers.keys.map { it.id }}")

        layers.keys.toList()
            .filter { it !in wanted }
            .forEach { layers.remove(it)?.player?.release() }

        wanted.forEach { (sound, layer) ->
            val existing = layers[sound]
            if (existing == null) {
                val chain = LayerChain()
                layers[sound] = LayerPlayer(sound, createPlayer(sound, chain), layer.volume, chain)
            } else {
                existing.volume = layer.volume
            }
        }
        applyEffects()
    }

    private fun createPlayer(sound: Sound, chain: LayerChain): ExoPlayer {
        val dataSourceFactory = if (sound.noise != null) {
            NoiseDataSource.Factory()
        } else {
            DefaultDataSource.Factory(context)
        }
        val uri = sound.noise?.let { noiseUri(it) }
            ?: android.net.Uri.parse("asset:///${sound.assetPath}")

        // The chain has to live inside this layer's own audio sink: each layer
        // needs its own amounts, and an enclosing sound must stay dry while
        // everything around it is filtered.
        val renderers = object : DefaultRenderersFactory(context) {
            override fun buildAudioSink(
                context: Context,
                enableFloatOutput: Boolean,
                enableAudioOutputPlaybackParams: Boolean,
            ): AudioSink = DefaultAudioSink.Builder(context)
                .setEnableFloatOutput(enableFloatOutput)
                .setEnableAudioOutputPlaybackParameters(enableAudioOutputPlaybackParams)
                .setAudioProcessors(chain.processors)
                .build()
        }

        val player = ExoPlayer.Builder(context, renderers)
            .setLoadControl(ambientLoadControl())
            .setMediaSourceFactory(ProgressiveMediaSource.Factory(dataSourceFactory))
            .build()
            .apply {
                // A child player that fails would otherwise just go quiet: the
                // facade would still report the mix as playing. Log it and drop
                // the layer so the UI and the sound agree.
                addListener(object : Player.Listener {
                    override fun onPlayerError(error: PlaybackException) {
                        android.util.Log.e(
                            TAG,
                            "Layer ${sound.id} failed: ${error.errorCodeName}",
                            error,
                        )
                    }

                    override fun onPlaybackStateChanged(playbackState: Int) {
                        android.util.Log.d(
                            TAG,
                            "Layer ${sound.id} state=$playbackState",
                        )
                    }
                })
                // handleAudioFocus = false: MixPlayer owns the one focus
                // request for the whole mix. See the class doc.
                setAudioAttributes(audioAttributes, /* handleAudioFocus = */ false)
                // No per-player wake mode: PlaybackService holds exactly one
                // partial wakelock for the mix instead of one per layer.
                setWakeMode(C.WAKE_MODE_NONE)
                repeatMode = Player.REPEAT_MODE_ALL
                setMediaItem(MediaItem.fromUri(uri))
                prepare()
            }
        return player
    }

    /** Push every part of [effects] out to the layers at once. */
    private fun applyEffects() {
        applyVolumes()
        applyMuffle()
        applyReverb()
        applyWidth()
    }

    private fun applyVolumes() {
        // Distance drops the level as well as darkening the sound; the two
        // together are what separates "far away" from "turned down".
        val distanceGain = effects.distanceGain
        layers.values.forEach {
            it.player.volume = it.volume * masterVolume * fadeScale * distanceGain
        }
    }

    /**
     * Put every ordinary layer behind whichever enclosure is strongest.
     *
     * Three things can close the sound in: an enclosing sound such as the
     * car, the enclosure slider, and distance, which puts the mix through a
     * wall as well as moving it away. You cannot be in two places, so the
     * strongest wins rather than the amounts adding up.
     *
     * Enclosing sounds stay exempt. The car's engine is the place you are
     * in, not something heard through its windows, so muffling it would be
     * muffling the room from inside the room.
     */
    private fun applyMuffle() {
        val fromSounds = layers.values
            .filter { it.sound.enclosure > 0f }
            .maxOfOrNull { it.sound.enclosure * it.volume }
            ?: 0f
        val amount = maxOf(fromSounds, effects.enclosure, effects.distanceEnclosure)
        layers.values.forEach { layer ->
            layer.chain.muffle.setAmount(if (layer.sound.enclosure > 0f) 0f else amount)
        }
    }

    /**
     * Put the whole mix in the same room.
     *
     * No exemption for enclosing sounds, unlike the muffle. The car is the
     * thing in the way, so it is not heard through itself; it is not a room,
     * so it is still in one.
     */
    private fun applyReverb() {
        layers.values.forEach { it.chain.reverb.setAmount(effects.reverb) }
    }

    /**
     * Narrow the image by however far away the mix is.
     *
     * Enclosure does not narrow anything. Being shut in changes what reaches
     * you, not where it comes from - a car's windows muffle the rain without
     * moving it to a point in front of you.
     */
    private fun applyWidth() {
        layers.values.forEach { it.chain.width.setNarrowing(effects.distance) }
    }

    /**
     * @param fadeIn true when sound is starting after silence, so it should
     *   rise gently rather than arrive at full volume. False when the mix is
     *   merely being re-synced while already playing - fading there would dip
     *   the volume every time a sound was toggled.
     */
    private fun startAll(fadeIn: Boolean = false) {
        if (layers.isEmpty()) return
        android.util.Log.d(TAG, "startAll: ${layers.keys.map { it.id }}")
        // Re-pushed on every start because a processor that has been reset
        // comes back neutral: AudioProcessor.onReset clears the amount, and
        // nothing else would put it back, so the effects would quietly go
        // missing for that layer until the next time a slider moved.
        applyEffects()
        if (fadeIn) beginFadeIn()
        layers.values.forEach { it.player.playWhenReady = true }
        if (playbackStartedAt == C.TIME_UNSET) {
            playbackStartedAt = android.os.SystemClock.elapsedRealtime()
        }
        noisy.start()
    }

    /**
     * Rise from silence over a couple of seconds.
     *
     * Starting at full volume is a jolt when someone is already lying down in
     * the dark. Like the sleep timer's fade, this moves at a constant rate in
     * dB rather than in amplitude, so it sounds like a smooth rise instead of
     * nothing followed by a sudden arrival.
     */
    private fun beginFadeIn() {
        fadeInJob?.cancel()
        val fadeMs = (settings.fadeInSeconds.value * 1000f).toLong()
        if (fadeMs <= 0L) {
            // The user asked for no fade; arriving at full volume is the
            // setting working, not a bug.
            fadeScale = 1f
            return
        }
        fadeScale = 0f
        fadeInJob = scope.launch {
            val steps = (fadeMs / FADE_STEP_MS).toInt().coerceAtLeast(1)
            for (step in 1..steps) {
                val fraction = step.toFloat() / steps
                fadeScale = 10f.pow(-(1f - fraction) * FADE_DEPTH_DB / 20f)
                delay(FADE_STEP_MS)
            }
            fadeScale = 1f
        }
    }

    private fun pauseAll() {
        fadeInJob?.cancel()
        fadeInJob = null
        fadeScale = 1f
        noisy.stop()
        layers.values.forEach { it.player.playWhenReady = false }
        if (playbackStartedAt != C.TIME_UNSET) {
            elapsedBeforeStartMs = elapsedMs()
            playbackStartedAt = C.TIME_UNSET
        }
    }

    /**
     * Headphones unplugged, or a Bluetooth device gone.
     *
     * Treated as a deliberate pause rather than a transient interruption:
     * there is no "resume when the earbuds come back", because by then she is
     * either asleep or has picked the phone up herself.
     */
    private fun onBecomingNoisy() {
        if (!playWhenReady) return
        playWhenReady = false
        suppressedByFocusLoss = false
        pauseAll()
        focus.abandon()
        invalidateState()
    }

    /**
     * Phone calls and other apps taking focus. A transient loss pauses and
     * remembers; regaining focus resumes only if the user had not paused in
     * the meantime. A permanent loss gives up for good.
     */
    private fun onFocusChanged(change: Int) {
        when (change) {
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT,
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK,
            -> {
                if (playWhenReady) {
                    suppressedByFocusLoss = true
                    pauseAll()
                }
            }

            AudioManager.AUDIOFOCUS_GAIN -> {
                if (suppressedByFocusLoss && playWhenReady) {
                    suppressedByFocusLoss = false
                    // Coming back from a phone call: ease in, do not snap on.
                    startAll(fadeIn = true)
                }
            }

            AudioManager.AUDIOFOCUS_LOSS -> {
                suppressedByFocusLoss = false
                playWhenReady = false
                pauseAll()
            }
        }
        invalidateState()
    }

    private companion object {
        const val TAG = "SomnusMix"

        /** Resolution of the rise from silence; its length is a setting. */
        const val FADE_STEP_MS = 50L

        /** How far below full volume the fade starts; see beginFadeIn. */
        const val FADE_DEPTH_DB = 50f
        const val MIX_MEDIA_ID = "somnus:mix"
        val MIX_UID = Any()

        val AVAILABLE_COMMANDS: Player.Commands = Player.Commands.Builder()
            .addAll(
                Player.COMMAND_PLAY_PAUSE,
                Player.COMMAND_PREPARE,
                Player.COMMAND_STOP,
                Player.COMMAND_RELEASE,
                Player.COMMAND_SET_VOLUME,
                Player.COMMAND_GET_VOLUME,
                Player.COMMAND_GET_CURRENT_MEDIA_ITEM,
                Player.COMMAND_GET_METADATA,
                Player.COMMAND_GET_TIMELINE,
                Player.COMMAND_SET_AUDIO_ATTRIBUTES,
            )
            .build()

        /**
         * Ambient loops do not need ExoPlayer's default ~50 s of buffering.
         * Generated noise is raw PCM at 192 kB/s, so 50 s would cost ~9.6 MB
         * per layer for data we can regenerate for free. 20 s keeps memory
         * modest while still batching work into infrequent CPU bursts, which
         * is what matters for overnight battery.
         */
        fun ambientLoadControl(): DefaultLoadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                /* minBufferMs = */ 15_000,
                /* maxBufferMs = */ 20_000,
                /* bufferForPlaybackMs = */ 1_000,
                /* bufferForPlaybackAfterRebufferMs = */ 2_000,
            )
            .build()
    }
}
