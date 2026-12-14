package dev.somnus.app.service

import android.content.ComponentName
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.MoreExecutors
import dev.somnus.app.R

/**
 * Quick Settings tile that starts or stops the last mix.
 *
 * The point of the tile is that it never opens the app: reaching for the
 * phone in the dark should not mean looking at a bright screen. So it talks
 * to the session through a [MediaController], exactly as the notification and
 * the lock screen do, rather than launching an Activity.
 */
class PlaybackTileService : TileService() {

    private var future: ListenableFuture<MediaController>? = null
    private var controller: MediaController? = null

    /**
     * A tap that arrived before the controller finished connecting.
     *
     * Connecting is asynchronous and also starts the service, so the very
     * first tap after a reboot would otherwise be swallowed - the one case
     * where the tile looks broken.
     */
    private var toggleWhenReady = false

    private val listener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) = refreshTile()
    }

    override fun onStartListening() {
        super.onStartListening()
        connect()
    }

    override fun onStopListening() {
        super.onStopListening()
        disconnect()
    }

    override fun onClick() {
        super.onClick()
        val connected = controller
        if (connected == null) {
            toggleWhenReady = true
            connect()
        } else {
            toggle(connected)
        }
    }

    override fun onDestroy() {
        disconnect()
        super.onDestroy()
    }

    private fun connect() {
        if (future != null) return
        val token = SessionToken(this, ComponentName(this, PlaybackService::class.java))
        val pending = MediaController.Builder(this, token).buildAsync()
        future = pending
        pending.addListener({
            val c = runCatching { pending.get() }.getOrNull() ?: return@addListener
            controller = c
            c.addListener(listener)
            if (toggleWhenReady) {
                toggleWhenReady = false
                toggle(c)
            }
            refreshTile()
        }, MoreExecutors.directExecutor())
    }

    private fun disconnect() {
        controller?.removeListener(listener)
        future?.let { MediaController.releaseFuture(it) }
        controller = null
        future = null
        toggleWhenReady = false
    }

    private fun toggle(c: MediaController) {
        if (c.isPlaying) c.pause() else c.play()
    }

    private fun refreshTile() {
        val tile = qsTile ?: return
        val playing = controller?.isPlaying == true
        tile.state = if (playing) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.contentDescription = getString(if (playing) R.string.pause else R.string.play)
        tile.updateTile()
    }
}
