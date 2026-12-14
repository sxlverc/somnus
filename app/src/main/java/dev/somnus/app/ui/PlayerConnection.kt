package dev.somnus.app.ui

import android.content.ComponentName
import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.MoreExecutors
import dev.somnus.app.service.PlaybackService

/** What the UI needs to know about the running mix. */
data class PlaybackUiState(
    val isPlaying: Boolean = false,
    val title: String = "",
    val connected: Boolean = false,
)

/**
 * Binds the UI to [PlaybackService] through a [MediaController].
 *
 * Going through a controller rather than touching MixPlayer directly means the
 * UI is just another client of the session, exactly like the notification and
 * the lock screen. There is one source of truth, and it survives the Activity.
 */
@Composable
fun rememberPlaybackController(): Pair<State<PlaybackUiState>, (Boolean) -> Unit> {
    val context = LocalContext.current
    val uiState = remember { mutableStateOf(PlaybackUiState()) }
    var controller by remember { mutableStateOf<MediaController?>(null) }

    DisposableEffect(context) {
        val token = SessionToken(context, ComponentName(context, PlaybackService::class.java))
        val future = MediaController.Builder(context, token).buildAsync()

        val listener = object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) {
                uiState.value = PlaybackUiState(
                    isPlaying = player.isPlaying,
                    title = player.mediaMetadata.title?.toString().orEmpty(),
                    connected = true,
                )
            }
        }

        future.addListener({
            val c = runCatching { future.get() }.getOrNull()
            if (c != null) {
                controller = c
                c.addListener(listener)
                uiState.value = PlaybackUiState(
                    isPlaying = c.isPlaying,
                    title = c.mediaMetadata.title?.toString().orEmpty(),
                    connected = true,
                )
            }
        }, MoreExecutors.directExecutor())

        onDispose {
            controller?.removeListener(listener)
            MediaController.releaseFuture(future)
            controller = null
        }
    }

    val toggle: (Boolean) -> Unit = { shouldPlay ->
        controller?.let { if (shouldPlay) it.play() else it.pause() }
    }
    return uiState to toggle
}

/** True once the app may post the playback notification. */
fun needsNotificationPermission(context: Context): Boolean =
    android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU &&
        context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) !=
        android.content.pm.PackageManager.PERMISSION_GRANTED
