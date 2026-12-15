package dev.somnus.app.update

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.somnus.app.BuildConfig
import dev.somnus.app.R
import dev.somnus.app.data.SettingsRepository
import kotlinx.coroutines.launch

/**
 * Remembers when we last asked GitHub, so launching the app repeatedly does
 * not mean a request every time.
 */
private object UpdatePrefs {
    private const val FILE = "updates"
    private const val KEY_LAST_CHECK = "last_check"
    /**
     * Twice a day rather than once.
     *
     * The window runs from the last check, not from midnight, so with a
     * 24-hour gap an app opened at roughly the same time each evening will
     * intermittently fall a few minutes short and skip a whole day. Twelve
     * hours removes that aliasing, and still means at most a couple of
     * requests a day from an app that is opened at bedtime.
     */
    private const val INTERVAL_MS = 12 * 60 * 60 * 1000L

    private fun prefs(context: Context) =
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun shouldCheck(context: Context): Boolean {
        val last = prefs(context).getLong(KEY_LAST_CHECK, 0L)
        return System.currentTimeMillis() - last > INTERVAL_MS
    }

    fun markChecked(context: Context) {
        prefs(context).edit()
            .putLong(KEY_LAST_CHECK, System.currentTimeMillis())
            .apply()
    }
}

/**
 * Offers an update when one exists, and otherwise does nothing at all.
 *
 * Deliberately a prompt rather than a silent background update. Somnus is
 * the app someone falls asleep to; it should never change itself underneath
 * her, and an update that replaced the running app mid-playback would stop
 * the sound. So the check happens at most twice a day when the app is opened,
 * the download only starts if she says yes, and the install is handed to
 * Android's own installer so the final confirmation is the system's.
 *
 * Failures are silent. On a phone with no connection this is a no-op, which
 * is the behaviour the rest of the app promises.
 */
@Composable
fun UpdatePrompt() {
    val context = LocalContext.current
    var update by remember { mutableStateOf<AvailableUpdate?>(null) }

    LaunchedEffect(Unit) {
        val settings = SettingsRepository.get(context)
        // The settings are read from disk asynchronously and start at their
        // defaults, and the default here is on. Asking before they have
        // arrived would make the request that someone had turned off.
        settings.awaitRestored()

        // Turning the setting off must mean exactly that: no request at all,
        // which is the only way to get the app's original offline behaviour
        // back once INTERNET exists in the manifest.
        if (!settings.autoCheckUpdates.value) return@LaunchedEffect
        if (!UpdatePrefs.shouldCheck(context)) return@LaunchedEffect

        val result = UpdateChecker.check(BuildConfig.VERSION_NAME, settings.beta.value)
        when (result) {
            // Only an answer from GitHub closes the window. A check that
            // could not reach the network has learned nothing, and must not
            // stop the next attempt from trying.
            is CheckResult.Update -> {
                UpdatePrefs.markChecked(context)
                update = result.update
            }
            CheckResult.UpToDate -> UpdatePrefs.markChecked(context)
            CheckResult.Failed -> Unit
        }
    }

    update?.let { pending ->
        UpdateDialog(update = pending, onDismiss = { update = null })
    }
}

/**
 * The offer itself: release notes, download progress, and the handover to
 * Android's installer.
 *
 * Shared by the automatic check and the manual one in Settings. Telling
 * someone a new version exists and then giving them nothing to press is
 * worse than not telling them, so there is exactly one of these and both
 * routes end at it.
 */
@Composable
fun UpdateDialog(update: AvailableUpdate, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    /** null while idle; otherwise the fraction done, or INDETERMINATE. */
    var progress by remember { mutableStateOf<Float?>(null) }
    var failed by remember { mutableStateOf(false) }
    val downloading = progress != null
    val pending = update

    AlertDialog(
        onDismissRequest = { if (!downloading) onDismiss() },
        title = { Text(stringResource(R.string.update_available, pending.version)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                val fraction = progress
                if (fraction != null) {
                    // The APK is tens of megabytes. Without this, a slow
                    // connection is indistinguishable from a hung app.
                    if (fraction >= 0f) {
                        LinearProgressIndicator(
                            progress = { fraction },
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            stringResource(
                                R.string.update_progress,
                                (fraction * 100).toInt(),
                            ),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    } else {
                        // The server did not say how big the file is, so all
                        // we can honestly show is that something is moving.
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                } else if (pending.notes.isNotEmpty()) {
                    Text(
                        pending.notes.lineSequence().take(12).joinToString("\n"),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                if (failed) {
                    Text(
                        stringResource(R.string.update_failed),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(top = 12.dp),
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !downloading,
                onClick = {
                    if (!UpdateInstaller.canInstall(context)) {
                        // Android will not let any app install an APK until
                        // this is granted; send her straight to that screen.
                        UpdateInstaller.requestInstallPermission(context)
                        return@TextButton
                    }
                    progress = UpdateInstaller.INDETERMINATE
                    failed = false
                    scope.launch {
                        val apk = UpdateInstaller.download(context, pending) { done ->
                            progress = done
                        }
                        progress = null
                        if (apk == null) {
                            failed = true
                        } else {
                            UpdateInstaller.install(context, apk)
                        }
                    }
                },
            ) {
                Text(
                    stringResource(
                        if (downloading) R.string.update_downloading else R.string.update_install,
                    ),
                )
            }
        },
        dismissButton = {
            TextButton(
                enabled = !downloading,
                onClick = onDismiss,
            ) { Text(stringResource(R.string.update_later)) }
        },
    )
}
