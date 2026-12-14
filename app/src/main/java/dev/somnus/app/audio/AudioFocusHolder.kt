package dev.somnus.app.audio

import android.media.AudioFocusRequest
import android.media.AudioManager
import androidx.media3.common.AudioAttributes

/**
 * The mix's single audio focus request.
 *
 * Kept separate from [MixPlayer] so the focus lifecycle is readable on its
 * own: one request for the whole mix, acquired when playback starts and
 * abandoned when it stops, never one per layer.
 */
internal class AudioFocusHolder(
    private val audioManager: AudioManager?,
    private val onChange: (Int) -> Unit,
) {
    private var request: AudioFocusRequest? = null

    private val listener = AudioManager.OnAudioFocusChangeListener { change ->
        onChange(change)
    }

    fun request(attributes: AudioAttributes): Boolean {
        val manager = audioManager ?: return true
        val existing = request
        if (existing != null) return true

        val focusRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(attributes.audioAttributesV21.audioAttributes)
            // We handle a transient loss by pausing outright rather than
            // ducking: a half-volume rain loop under a phone call is worse
            // than silence.
            .setWillPauseWhenDucked(true)
            .setOnAudioFocusChangeListener(listener)
            .build()

        val result = manager.requestAudioFocus(focusRequest)
        return if (result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
            request = focusRequest
            true
        } else {
            false
        }
    }

    fun abandon() {
        val manager = audioManager ?: return
        request?.let {
            manager.abandonAudioFocusRequest(it)
            request = null
        }
    }
}
