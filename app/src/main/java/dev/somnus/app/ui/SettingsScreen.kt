package dev.somnus.app.ui

import android.content.Intent
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.somnus.app.BuildConfig
import dev.somnus.app.R
import dev.somnus.app.data.BetaFeature
import dev.somnus.app.data.SettingsRepository
import dev.somnus.app.data.loadCredits
import dev.somnus.app.ui.theme.Accent
import dev.somnus.app.update.AvailableUpdate
import dev.somnus.app.update.CheckResult
import dev.somnus.app.update.UpdateChecker
import dev.somnus.app.update.UpdateDialog
import kotlinx.coroutines.launch

/**
 * Settings and credits.
 *
 * Kept short on purpose: every option here is a decision someone has to make
 * at bedtime, so it holds only the things people genuinely differ on.
 */
@Composable
fun SettingsScreen(onBack: () -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val settings = remember { SettingsRepository.get(context) }
    val credits = remember { loadCredits(context) }
    val scope = rememberCoroutineScope()

    val accent by settings.accent.collectAsStateWithLifecycle()
    val fadeIn by settings.fadeInSeconds.collectAsStateWithLifecycle()
    val autoUpdates by settings.autoCheckUpdates.collectAsStateWithLifecycle()
    val beta by settings.beta.collectAsStateWithLifecycle()

    var checking by remember { mutableStateOf(false) }
    // The outcome is kept as a value and turned into text when drawn, so
    // every string is resolved from the composition rather than off
    // LocalContext, which is not configuration-aware.
    var lastCheck by remember { mutableStateOf<CheckResult?>(null) }
    // Set when the manual check finds something, so the offer can actually
    // be accepted rather than merely announced.
    var offered by remember { mutableStateOf<AvailableUpdate?>(null) }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(
            start = 20.dp, end = 20.dp, top = 24.dp, bottom = 32.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onBack) { Text(stringResource(R.string.back)) }
            }
            Text(
                stringResource(R.string.settings),
                style = MaterialTheme.typography.displaySmall,
                color = MaterialTheme.colorScheme.onBackground,
            )
            Spacer(Modifier.height(16.dp))
        }

        // ------------------------------------------------------ appearance
        item { SectionHeading(stringResource(R.string.settings_appearance)) }
        item {
            Text(
                stringResource(R.string.settings_accent_explain),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Accent.entries.forEach { option ->
                    AccentSwatch(
                        option = option,
                        selected = option == accent,
                        onPick = { settings.setAccent(option) },
                    )
                }
            }
            Spacer(Modifier.height(20.dp))
        }

        // -------------------------------------------------------- playback
        item { SectionHeading(stringResource(R.string.settings_playback)) }
        item {
            Text(
                stringResource(R.string.settings_fade_in, fadeIn),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                stringResource(R.string.settings_fade_in_explain),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Slider(
                value = fadeIn,
                onValueChange = { settings.setFadeInSeconds(it) },
                valueRange = 0f..SettingsRepository.MAX_FADE_IN_SECONDS,
                colors = SliderDefaults.colors(
                    thumbColor = MaterialTheme.colorScheme.primary,
                    activeTrackColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.75f),
                    inactiveTrackColor = MaterialTheme.colorScheme.outline,
                ),
            )
            Spacer(Modifier.height(20.dp))
        }

        // --------------------------------------------------------- updates
        item { SectionHeading(stringResource(R.string.settings_updates)) }
        item {
            Row(
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(Modifier.weight(1f).padding(end = 12.dp)) {
                    Text(
                        stringResource(R.string.settings_auto_updates),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        stringResource(R.string.settings_auto_updates_explain),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = autoUpdates,
                    onCheckedChange = { settings.setAutoCheckUpdates(it) },
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = MaterialTheme.colorScheme.primary,
                        checkedTrackColor = MaterialTheme.colorScheme.primaryContainer,
                    ),
                )
            }
            TextButton(
                enabled = !checking,
                onClick = {
                    checking = true
                    lastCheck = null
                    scope.launch {
                        val result = UpdateChecker.check(BuildConfig.VERSION_NAME, beta)
                        lastCheck = result
                        checking = false
                        if (result is CheckResult.Update) offered = result.update
                    }
                },
            ) {
                Text(
                    stringResource(
                        if (checking) R.string.settings_checking else R.string.settings_check_now,
                    ),
                )
            }
            lastCheck?.let { result ->
                when (result) {
                    is CheckResult.Update ->
                        // Tappable, so dismissing the dialog does not strand
                        // you with a version number and no way to get it.
                        Text(
                            stringResource(R.string.update_available, result.update.version),
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.primary,
                            textDecoration = TextDecoration.Underline,
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .clickable { offered = result.update }
                                .padding(vertical = 12.dp),
                        )
                    CheckResult.UpToDate -> Text(
                        stringResource(R.string.settings_up_to_date),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    CheckResult.Failed -> Text(
                        stringResource(R.string.settings_check_failed),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Spacer(Modifier.height(20.dp))
        }

        // ------------------------------------------------------------ beta
        item { SectionHeading(stringResource(R.string.settings_beta)) }
        item {
            Row(
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(Modifier.weight(1f).padding(end = 12.dp)) {
                    Text(
                        stringResource(R.string.settings_beta_toggle),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        stringResource(R.string.settings_beta_explain),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = beta,
                    onCheckedChange = { settings.setBeta(it) },
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = MaterialTheme.colorScheme.primary,
                        checkedTrackColor = MaterialTheme.colorScheme.primaryContainer,
                    ),
                )
            }

            // Named rather than implied. Asking someone to accept an unknown
            // amount of risk is not a choice they can actually make.
            Spacer(Modifier.height(8.dp))
            if (BetaFeature.all.isEmpty()) {
                Text(
                    stringResource(R.string.settings_beta_none),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                Text(
                    stringResource(R.string.settings_beta_includes).uppercase(),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
                )
                BetaFeature.all.forEach { feature ->
                    Column(modifier = Modifier.padding(top = 8.dp)) {
                        Text(
                            stringResource(feature.labelRes),
                            style = MaterialTheme.typography.bodyLarge,
                            // Lit only when it is actually switched on, so the
                            // list reads as what you have, not just what exists.
                            color = if (beta) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurface
                            },
                        )
                        Text(
                            stringResource(feature.explainRes),
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            if (beta) {
                Text(
                    stringResource(R.string.settings_beta_downgrade),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 12.dp),
                )
            }
            Spacer(Modifier.height(20.dp))
        }

        // ------------------------------------------- recordings, then author
        item { SectionHeading(stringResource(R.string.settings_recordings)) }
        item {
            Text(
                stringResource(R.string.credits_intro, credits.licence),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(12.dp))
        }
        items(credits.sounds.size) { index ->
            val credit = credits.sounds[index]
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { context.openLink(credit.page) }
                    .padding(vertical = 8.dp),
            ) {
                Text(
                    credit.title,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                    textDecoration = TextDecoration.Underline,
                )
                Text(
                    stringResource(R.string.credits_by, credit.author),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        item {
            Spacer(Modifier.height(12.dp))
            Text(
                stringResource(R.string.credits_generated),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        item { SectionHeading(stringResource(R.string.settings_about)) }
        item {
            Text(
                stringResource(R.string.settings_built_by, stringResource(R.string.settings_author)),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                stringResource(R.string.settings_version, BuildConfig.VERSION_NAME),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            Text(
                stringResource(R.string.settings_source),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textDecoration = TextDecoration.Underline,
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .clickable { context.openLink(SOURCE_URL) }
                    .padding(vertical = 12.dp),
            )
            Spacer(Modifier.height(16.dp))
        }
    }

    offered?.let { update ->
        UpdateDialog(update = update, onDismiss = { offered = null })
    }
}

private const val SOURCE_URL = "https://github.com/sxlverc/somnus"

@Composable
private fun SectionHeading(text: String) {
    Text(
        text.uppercase(),
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(bottom = 8.dp),
    )
}

@Composable
private fun AccentSwatch(option: Accent, selected: Boolean, onPick: () -> Unit) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.clickable(onClick = onPick).padding(4.dp),
    ) {
        Spacer(
            Modifier
                .size(44.dp)
                .clip(CircleShape)
                .border(
                    width = if (selected) 2.dp else 0.dp,
                    color = if (selected) {
                        MaterialTheme.colorScheme.onSurface
                    } else {
                        Color.Transparent
                    },
                    shape = CircleShape,
                )
                .padding(4.dp)
                .clip(CircleShape)
                .border(22.dp, option.accent, CircleShape),
        )
    }
}

private fun android.content.Context.openLink(url: String) {
    runCatching {
        startActivity(
            Intent(Intent.ACTION_VIEW, url.toUri())
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }
}
