package dev.somnus.app.audio

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import androidx.core.content.ContextCompat

/**
 * Pauses the mix when the audio route is about to get loud.
 *
 * Android sends ACTION_AUDIO_BECOMING_NOISY just before it reroutes audio to
 * the built-in speaker, which happens when headphones are unplugged or a
 * Bluetooth device disconnects or runs out of battery.
 *
 * For most apps ignoring it is merely rude. For this one it is the worst
 * thing the app could do: earbuds dying at 3am would move a sleep mix from
 * her ears to the phone's speaker at full volume, beside her head.
 *
 * ExoPlayer can handle this itself, but only per player, and each child would
 * then pause without the facade's own state changing - so the notification
 * and the UI would still claim to be playing. Watching for it once at the
 * facade keeps one source of truth, exactly as with audio focus.
 */
internal class BecomingNoisyWatcher(
    private val context: Context,
    private val onBecomingNoisy: () -> Unit,
) {
    private var registered = false

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) {
                onBecomingNoisy()
            }
        }
    }

    /** Listen only while sound is actually coming out. */
    fun start() {
        if (registered) return
        ContextCompat.registerReceiver(
            context,
            receiver,
            IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY),
            // The sender is the system; nothing else may deliver this to us.
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        registered = true
    }

    fun stop() {
        if (!registered) return
        context.unregisterReceiver(receiver)
        registered = false
    }
}
