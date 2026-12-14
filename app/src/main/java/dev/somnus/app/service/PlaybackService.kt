package dev.somnus.app.service

import android.app.PendingIntent
import android.content.Intent
import android.os.PowerManager
import androidx.media3.common.Player
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import dev.somnus.app.MainActivity
import dev.somnus.app.audio.MixPlayer
import dev.somnus.app.data.MixRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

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
    }
}
