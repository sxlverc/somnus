package dev.somnus.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.Canvas
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.somnus.app.ui.PlaybackUiState
import dev.somnus.app.ui.needsNotificationPermission
import dev.somnus.app.ui.rememberPlaybackController
import dev.somnus.app.ui.theme.SomnusTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent {
            SomnusTheme {
                Scaffold(modifier = Modifier.fillMaxSize()) { inner ->
                    HomeScreen(Modifier.padding(inner))
                }
            }
        }
    }
}

@Composable
private fun HomeScreen(modifier: Modifier = Modifier) {
    val (state, toggle) = rememberPlaybackController()
    val ui by state

    // Without POST_NOTIFICATIONS there is no playback notification and no
    // lock-screen controls, so ask once on first launch.
    val context = androidx.compose.ui.platform.LocalContext.current
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { }
    LaunchedEffect(Unit) {
        if (needsNotificationPermission(context)) {
            permissionLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    Column(
        modifier = modifier.fillMaxSize(),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            stringResource(R.string.app_name),
            style = MaterialTheme.typography.displaySmall,
        )
        Text(
            if (ui.title.isNotEmpty()) ui.title else stringResource(R.string.app_tagline),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        androidx.compose.foundation.layout.Spacer(Modifier.size(56.dp))
        PlayButton(isPlaying = ui.isPlaying, onToggle = { toggle(!ui.isPlaying) })
    }
}

/**
 * Deliberately large (128 dp, well past the 48 dp minimum): it is pressed in
 * the dark, half asleep, without looking.
 */
@Composable
private fun PlayButton(isPlaying: Boolean, onToggle: () -> Unit) {
    val background by animateColorAsState(
        if (isPlaying) MaterialTheme.colorScheme.primaryContainer
        else MaterialTheme.colorScheme.surfaceContainerHigh,
        label = "playButtonBackground",
    )
    Box(
        modifier = Modifier
            .size(128.dp)
            .clip(CircleShape)
            .background(background)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onToggle,
            ),
        contentAlignment = Alignment.Center,
    ) {
        val tint = MaterialTheme.colorScheme.onSurface
        val label = stringResource(if (isPlaying) R.string.pause else R.string.play)
        Canvas(
            modifier = Modifier
                .size(48.dp)
                .semantics { contentDescription = label },
        ) {
            if (isPlaying) drawPause(tint) else drawPlay(tint)
        }
    }
}

/** Two rounded bars. */
private fun DrawScope.drawPause(color: Color) {
    val barWidth = size.width * 0.28f
    val gap = size.width * 0.16f
    val height = size.height * 0.92f
    val top = (size.height - height) / 2f
    val radius = androidx.compose.ui.geometry.CornerRadius(barWidth * 0.35f)
    drawRoundRect(
        color = color,
        topLeft = Offset((size.width - (barWidth * 2 + gap)) / 2f, top),
        size = Size(barWidth, height),
        cornerRadius = radius,
    )
    drawRoundRect(
        color = color,
        topLeft = Offset((size.width - (barWidth * 2 + gap)) / 2f + barWidth + gap, top),
        size = Size(barWidth, height),
        cornerRadius = radius,
    )
}

/** A triangle, nudged right so it looks optically centred in the circle. */
private fun DrawScope.drawPlay(color: Color) {
    val w = size.width * 0.82f
    val h = size.height * 0.92f
    val left = (size.width - w) / 2f + size.width * 0.06f
    val top = (size.height - h) / 2f
    val path = Path().apply {
        moveTo(left, top)
        lineTo(left + w, top + h / 2f)
        lineTo(left, top + h)
        close()
    }
    drawPath(path, color)
}
