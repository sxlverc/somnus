package dev.somnus.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.somnus.app.R
import dev.somnus.app.audio.Mix
import dev.somnus.app.audio.Sound
import dev.somnus.app.audio.availableSounds
import dev.somnus.app.data.MixRepository
import dev.somnus.app.data.SettingsRepository
import dev.somnus.app.audio.VolumeCurve
import dev.somnus.app.data.PRESETS
import dev.somnus.app.data.SavedMix

@Composable
fun MixerScreen(
    modifier: Modifier = Modifier,
    playRequest: MutableState<Boolean>? = null,
    onOpenSettings: () -> Unit = {},
) {
    val context = LocalContext.current
    val repository = remember { MixRepository.get(context) }
    val settings = remember { SettingsRepository.get(context) }
    val available = remember { availableSounds(context) }

    val mix by repository.currentMix.collectAsStateWithLifecycle()
    val masterVolume by repository.masterVolume.collectAsStateWithLifecycle()
    val effects by repository.effects.collectAsStateWithLifecycle()
    val beta by settings.beta.collectAsStateWithLifecycle()
    val savedMixes by repository.savedMixes.collectAsStateWithLifecycle()

    val (playbackState, togglePlayback) = rememberPlaybackController()
    val playback by playbackState

    var showSaveDialog by remember { mutableStateOf(false) }

    // Honour a shortcut launch once the controller is actually connected;
    // calling play() before then would be dropped on the floor.
    LaunchedEffect(playRequest?.value, playback.connected) {
        if (playRequest?.value == true && playback.connected) {
            togglePlayback(true)
            playRequest.value = false
        }
    }

    Column(modifier = modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier.weight(1f),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(
                start = 20.dp, end = 20.dp, top = 24.dp, bottom = 12.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item { Header(mix, onOpenSettings) }

            item { SectionLabel(stringResource(R.string.presets)) }
            item {
                PresetRow(
                    available = available,
                    onApply = { repository.apply(it.restrictTo(available)) },
                )
            }

            item { SectionLabel(stringResource(R.string.sounds)) }
            items(Sound.entries.chunked(2)) { pair ->
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    pair.forEach { sound ->
                        SoundTile(
                            sound = sound,
                            active = mix.contains(sound),
                            enabled = sound in available,
                            volume = mix.volumeOf(sound) ?: 0.6f,
                            onToggle = { repository.toggle(sound) },
                            onVolumeChange = { repository.setLayerVolume(sound, it) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                }
            }

            // PlaybackService neutralises the effects when beta is off, so
            // hiding the section here does not leave them silently applied.
            if (beta) {
                item {
                    EffectsControl(
                        effects = effects,
                        onChange = { repository.setEffects(it) },
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
            }

            item {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    horizontalArrangement = Arrangement.End,
                ) {
                    TextButton(
                        onClick = { showSaveDialog = true },
                        enabled = !mix.isEmpty,
                    ) { Text(stringResource(R.string.save_mix)) }
                }
            }

            if (savedMixes.isNotEmpty()) {
                item { SectionLabel(stringResource(R.string.my_mixes)) }
                items(savedMixes) { saved ->
                    SavedMixRow(
                        saved = saved,
                        showEffects = beta,
                        onApply = { repository.apply(saved, available) },
                        onDelete = { repository.delete(saved.name) },
                    )
                }
            }
        }

        BottomControls(
            masterVolume = masterVolume,
            onMasterVolumeChange = { repository.setMasterVolume(it) },
            isPlaying = playback.isPlaying,
            canPlay = !mix.isEmpty,
            onTogglePlayback = { togglePlayback(!playback.isPlaying) },
        )
    }

    if (showSaveDialog) {
        SaveMixDialog(
            onDismiss = { showSaveDialog = false },
            onSave = {
                // Effects are saved only where they can be seen; see saveCurrentAs.
                repository.saveCurrentAs(it, withEffects = beta)
                showSaveDialog = false
            },
        )
    }
}

@Composable
private fun Header(mix: Mix, onOpenSettings: () -> Unit) {
    Column {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                stringResource(R.string.app_name),
                style = MaterialTheme.typography.displaySmall,
            )
            TextButton(onClick = onOpenSettings) {
                Text(stringResource(R.string.settings))
            }
        }
        val names = mix.layers.map { stringResource(it.sound.labelRes) }
        Text(
            text = if (names.isEmpty()) {
                stringResource(R.string.nothing_selected)
            } else {
                names.joinToString(" + ")
            },
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 4.dp),
        )
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text = text.uppercase(),
        style = MaterialTheme.typography.labelLarge,
        fontWeight = FontWeight.Medium,
        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
        modifier = Modifier.padding(top = 12.dp),
    )
}

@Composable
private fun PresetRow(available: Set<Sound>, onApply: (Mix) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        PRESETS.chunked(2).forEach { pair ->
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                pair.forEach { preset ->
                    // A preset whose sounds all lack recordings cannot play,
                    // so it is shown but not selectable.
                    val usable = preset.mix.layers.any { it.sound in available }
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(16.dp))
                            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                            .alpha(if (usable) 1f else 0.4f)
                            .clickable(enabled = usable) { onApply(preset.mix) }
                            .padding(vertical = 16.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            stringResource(preset.labelRes),
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun SavedMixRow(
    saved: SavedMix,
    showEffects: Boolean,
    onApply: () -> Unit,
    onDelete: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .clickable(onClick = onApply)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val names = saved.mix.layers.map { stringResource(it.sound.labelRes) }
        // Say so when loading this mix will also move the effects, so that
        // the change is not a surprise.
        val withEffects = showEffects && saved.effects?.isNeutral == false
        Column(modifier = Modifier.weight(1f)) {
            Text(saved.name, style = MaterialTheme.typography.bodyLarge)
            Text(
                names.joinToString(" + ") +
                    if (withEffects) " · " + stringResource(R.string.saved_mix_with_effects) else "",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        TextButton(onClick = onDelete) { Text(stringResource(R.string.delete)) }
    }
}

@Composable
private fun BottomControls(
    masterVolume: Float,
    onMasterVolumeChange: (Float) -> Unit,
    isPlaying: Boolean,
    canPlay: Boolean,
    onTogglePlayback: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface)
            .padding(horizontal = 20.dp, vertical = 12.dp),
    ) {
        SleepTimerControl()
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(R.string.master_volume),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Slider(
                // The slider moves in decibels; the stored value is a gain.
                value = VolumeCurve.positionFor(masterVolume),
                onValueChange = { onMasterVolumeChange(VolumeCurve.gainFor(it)) },
                modifier = Modifier.weight(1f).padding(start = 12.dp),
                colors = SliderDefaults.colors(
                    thumbColor = MaterialTheme.colorScheme.primary,
                    activeTrackColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.75f),
                    inactiveTrackColor = MaterialTheme.colorScheme.outline,
                ),
            )
        }
        Spacer(Modifier.height(8.dp))
        Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            PlayButton(
                isPlaying = isPlaying,
                enabled = canPlay,
                onToggle = onTogglePlayback,
            )
        }
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun SaveMixDialog(onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var name by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.save_mix_title)) },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                singleLine = true,
            )
        },
        confirmButton = {
            TextButton(onClick = { onSave(name) }, enabled = name.isNotBlank()) {
                Text(stringResource(R.string.save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        },
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
    )
}
