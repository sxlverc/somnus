package dev.somnus.app.service

import android.app.PendingIntent
import android.content.Intent
import android.os.PowerManager
import androidx.media3.common.Player
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import dev.somnus.app.MainActivity
import dev.somnus.app.audio.Layer
import dev.somnus.app.audio.Mix
import dev.somnus.app.audio.MixPlayer
import dev.somnus.app.audio.Sound

/**
 * The foreground service that keeps a mix playing with the screen off.
 *
 * Media3 supplies the notification and lock-screen controls from the
 * [MediaSession]; what this class adds is the wakelock discipline and the
 * decision to keep playing when the app is swiped away.
 */
class PlaybackService : MediaSessionService() {

    private var session: MediaSession? = null
    private var player: MixPlayer? = null
    private var wakeLock: PowerManager.WakeLock? = null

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

        // Phase 3 starts with a single generated layer so playback can be
        // tested before any recording exists. Phase 4 replaces this with the
        // last mix restored from DataStore.
        mixPlayer.setMix(Mix(listOf(Layer(Sound.BROWN_NOISE, volume = 0.6f))))
        mixPlayer.prepare()

        wakeLock = getSystemService(PowerManager::class.java)
            ?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, WAKE_LOCK_TAG)
            ?.apply { setReferenceCounted(false) }

        session = MediaSession.Builder(this, mixPlayer)
            .setSessionActivity(openAppIntent())
            .build()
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
    }
}
