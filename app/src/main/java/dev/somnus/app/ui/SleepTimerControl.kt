package dev.somnus.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import dev.somnus.app.R
import dev.somnus.app.data.SleepTimer
import kotlinx.coroutines.delay

/**
 * The sleep-timer row and its picker.
 *
 * Reads [SleepTimer] directly rather than taking state from the mixer screen:
 * the timer belongs to the session, not to this screen, and the service keeps
 * running it when the UI is gone.
 */
@Composable
fun SleepTimerControl(modifier: Modifier = Modifier) {
    val deadline by SleepTimer.deadline.collectAsState()
    var showPicker by remember { mutableStateOf(false) }

    // Re-read the countdown once a second, and only while one is running, so
    // an idle screen is not recomposing all night for nothing.
    var remainingMs by remember { mutableStateOf(SleepTimer.remainingMs()) }
    LaunchedEffect(deadline) {
        if (deadline == null) {
            remainingMs = null
            return@LaunchedEffect
        }
        while (true) {
            remainingMs = SleepTimer.remainingMs()
            if ((remainingMs ?: 0L) <= 0L) break
            delay(1_000)
        }
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .clickable { showPicker = true }
            // A comfortable target to hit in the dark without looking.
            .heightIn(min = 48.dp)
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            stringResource(R.string.sleep_timer),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = remainingMs?.let(::formatRemaining)
                ?: stringResource(R.string.sleep_timer_off),
            style = MaterialTheme.typography.labelLarge,
            // Lit only while counting, so a glance says whether it is armed.
            color = if (remainingMs != null) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
        )
    }

    if (showPicker) {
        SleepTimerPicker(
            onDismiss = { showPicker = false },
            onPick = { minutes ->
                if (minutes == null) SleepTimer.cancel() else SleepTimer.start(minutes)
                showPicker = false
            },
        )
    }
}

/** Null means "off". */
@Composable
private fun SleepTimerPicker(onDismiss: () -> Unit, onPick: (Int?) -> Unit) {
    var custom by remember { mutableStateOf("") }
    val customMinutes = custom.toIntOrNull()?.takeIf { it in 1..SleepTimer.MAX_MINUTES }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.sleep_timer)) },
        text = {
            Column {
                TimerOption(stringResource(R.string.sleep_timer_off)) { onPick(null) }
                SleepTimer.PRESET_MINUTES.forEach { minutes ->
                    TimerOption(
                        stringResource(R.string.sleep_timer_minutes_fmt, minutes),
                    ) { onPick(minutes) }
                }
                OutlinedTextField(
                    value = custom,
                    onValueChange = { entered ->
                        custom = entered.filter { it.isDigit() }.take(3)
                    },
                    singleLine = true,
                    label = { Text(stringResource(R.string.sleep_timer_custom)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = customMinutes != null,
                onClick = { customMinutes?.let(onPick) },
            ) { Text(stringResource(R.string.sleep_timer_set)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        },
    )
}

@Composable
private fun TimerOption(label: String, onClick: () -> Unit) {
    Text(
        text = label,
        style = MaterialTheme.typography.bodyLarge,
        color = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .heightIn(min = 48.dp)
            .padding(vertical = 12.dp),
    )
}

/**
 * Round the countdown up, not down: showing "0 min" for most of the final
 * minute reads as though the timer has already failed to fire.
 */
private fun formatRemaining(ms: Long): String {
    val totalSeconds = (ms + 999L) / 1000L
    val hours = totalSeconds / 3600
    val minutes = (totalSeconds % 3600) / 60
    val seconds = totalSeconds % 60
    return if (hours > 0) {
        "%d:%02d:%02d".format(hours, minutes, seconds)
    } else {
        "%d:%02d".format(minutes, seconds)
    }
}
