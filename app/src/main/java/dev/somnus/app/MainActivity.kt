package dev.somnus.app

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import dev.somnus.app.ui.MixerScreen
import dev.somnus.app.ui.needsNotificationPermission
import dev.somnus.app.ui.theme.SomnusTheme
import dev.somnus.app.update.UpdatePrompt

class MainActivity : ComponentActivity() {

    /**
     * Set when the launcher shortcut asked for playback.
     *
     * The Activity cannot start the mix itself: playback belongs to the
     * session, which the UI reaches through a MediaController that takes a
     * moment to connect. So the request is recorded here and the mixer acts
     * on it once it has a controller.
     */
    private val playRequest = mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        handleIntent(intent)
        setContent {
            SomnusTheme {
                val context = LocalContext.current
                // Without POST_NOTIFICATIONS there is no playback notification
                // and no lock-screen controls, so ask once on first launch.
                val permissionLauncher = rememberLauncherForActivityResult(
                    ActivityResultContracts.RequestPermission(),
                ) { }
                LaunchedEffect(Unit) {
                    if (needsNotificationPermission(context)) {
                        permissionLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                    }
                }

                Scaffold(modifier = Modifier.fillMaxSize()) { inner ->
                    MixerScreen(Modifier.padding(inner), playRequest = playRequest)
                }
                // Offers a newer release if one exists; silent otherwise.
                UpdatePrompt()
            }
        }
    }

    /** The app is singleTop in practice, so a second tap arrives here. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        if (intent?.action == ACTION_PLAY) playRequest.value = true
    }

    private companion object {
        const val ACTION_PLAY = "dev.somnus.app.action.PLAY"
    }
}
