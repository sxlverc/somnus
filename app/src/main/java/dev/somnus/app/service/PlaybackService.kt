package dev.somnus.app.service

import android.app.PendingIntent
import android.content.Intent
import android.os.PowerManager
import android.os.SystemClock
import androidx.media3.common.Player
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import dev.somnus.app.MainActivity
import dev.somnus.app.audio.Effects
import dev.somnus.app.audio.MixPlayer
import dev.somnus.app.data.MixRepository
import dev.somnus.app.data.SettingsRepository
import dev.somnus.app.data.SleepTimer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlin.math.pow

/**
 * The foreground service that keeps a mix playing with the screen off.
 *
 * Media3 supplies the notification and lock-screen controls from the
 * [MediaSession]; what this class adds is the wakelock discipline, the
 * decision to keep playing when the app is swiped away, and the bridge from
 * [MixRepository] to the player.
 *
 * The mixer UI never talks to the player directly. It edits the repository,
 * and this collector applies the result. That avoids inventing custom
 * MediaSession commands for "change layer volume", and it means the mix the
 * user sees and the mix that is playing cannot drift apart.
 */
class PlaybackService : MediaSessionService() {

    private var session: MediaSession? = null
    private var player: MixPlayer? = null
    private var wakeLock: PowerManager.WakeLock? = null

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    /**
     * Exactly one partial wakelock for the whole mix, held only while sound is
     * actually coming out. Per-player wake modes would take one lock per
     * layer for the same job.
     */
    private val wakeLockListener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (isPlaying) acquireWakeLock() else releaseWakeLock()
        }
    }

    override fun onCreate() {
        super.onCreate()

        val mixPlayer = MixPlayer(this).also { player = it }
        mixPlayer.addListener(wakeLockListener)
        mixPlayer.prepare()

        wakeLock = getSystemService(PowerManager::class.java)
            ?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, WAKE_LOCK_TAG)
            ?.apply { setReferenceCounted(false) }

        session = MediaSession.Builder(this, mixPlayer)
            .setSessionActivity(openAppIntent())
            .build()

        val repository = MixRepository.get(this)
        scope.launch {
            combine(repository.currentMix, repository.masterVolume) { mix, volume ->
                mix to volume
            }.collect { (mix, volume) ->
                mixPlayer.volume = volume
                mixPlayer.setMix(mix)
            }
        }

        // Separate from the mix collector above, because effects are not part
        // of the mix: they outlast any one sound, and folding them into that
        // combine would re-apply the whole mix every time a slider moved.
        //
        // Gated here rather than only in the UI, and neutralised rather than
        // forgotten. Hiding the controls while still applying them would
        // leave someone who left beta with a permanently muffled, distant mix
        // and nothing on screen to explain it - the worst version of the very
        // problem the lit header in EffectsControl exists to avoid. The stored
        // amounts survive, so turning beta back on restores them.
        val settings = SettingsRepository.get(this)
        scope.launch {
            combine(repository.effects, settings.beta) { effects, beta ->
                if (beta) effects else Effects.NONE
            }.collect { mixPlayer.effects = it }
        }

        scope.launch { runSleepTimer(mixPlayer) }
    }

    /**
     * Fade the mix out over the end of the sleep timer, then stop it.
     *
     * collectLatest, so changing or cancelling the timer abandons a fade that
     * is already under way and restores full volume.
     *
     * No AlarmManager. The service holds a partial wakelock for as long as
     * sound is actually coming out, so the CPU is already awake and an
     * ordinary delay fires on time; adding an alarm would wake the device
     * more than playback needs, which is the one thing this app must not do.
     */
    private suspend fun runSleepTimer(mixPlayer: MixPlayer) {
        SleepTimer.deadline.collectLatest { deadline ->
            // Covers both "no timer" and "timer just cancelled mid-fade".
            mixPlayer.fadeScale = 1f
            if (deadline == null) return@collectLatest

            val fadeMs = SleepTimer.fadeMsFor(SleepTimer.totalMs.value)
            val untilFade = (deadline - fadeMs) - SystemClock.elapsedRealtime()
            // One wakeup for the whole quiet stretch, then one per fade step.
            if (untilFade > 0) delay(untilFade)

            while (true) {
                val left = deadline - SystemClock.elapsedRealtime()
                if (left <= 0) break
                val fraction = (left.toFloat() / fadeMs).coerceIn(0f, 1f)
                // Fade at a constant rate in dB, not in amplitude. A linear
                // amplitude ramp holds its level for most of its length and
                // then drops away in the last few seconds, which is noticeable
                // precisely when someone is on the edge of sleep.
                mixPlayer.fadeScale = 10f.pow(-(1f - fraction) * FADE_DEPTH_DB / 20f)
                delay(FADE_STEP_MS)
            }

            mixPlayer.fadeScale = 0f
            // Stop before clearing the timer: cancelling re-enters this
            // collector, which would restore full volume on a live mix.
            mixPlayer.stop()
            SleepTimer.cancel()
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    /**
     * Swiping the app away must not stop playback: she will close the launcher
     * and expect the sound to carry on. Only stop if nothing is playing, so an
     * idle service does not linger.
     */
    override fun onTaskRemoved(rootIntent: Intent?) {
        val current = player
        if (current == null || !current.isPlaying) {
            stopSelf()
        }
    }

    override fun onDestroy() {
        scope.cancel()
        releaseWakeLock()
        session?.run {
            player.removeListener(wakeLockListener)
            player.release()
            release()
        }
        session = null
        player = null
        super.onDestroy()
    }

    private fun openAppIntent(): PendingIntent =
        PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

    private fun acquireWakeLock() {
        wakeLock?.takeIf { !it.isHeld }?.acquire()
    }

    private fun releaseWakeLock() {
        wakeLock?.takeIf { it.isHeld }?.release()
    }

    private companion object {
        const val WAKE_LOCK_TAG = "Somnus::playback"

        /** How far down the fade travels before the mix is cut. */
        const val FADE_DEPTH_DB = 50f

        /**
         * 500 ms between fade steps. Over a three-minute fade that is about
         * 0.14 dB per step - far below audibility - while keeping the number
         * of wakeups in the hundreds rather than the tens of thousands.
         */
        const val FADE_STEP_MS = 500L
    }
}
