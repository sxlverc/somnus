package dev.somnus.app.data

import android.os.SystemClock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * When the mix should fade out and stop.
 *
 * Process-wide and deliberately not persisted: a sleep timer is about tonight.
 * Restoring "47 minutes left" after the service has been killed and restarted
 * would be restoring a promise the app already broke.
 *
 * The deadline is an [SystemClock.elapsedRealtime] value, not a wall-clock
 * time. Wall clock jumps when the network corrects it or the user crosses a
 * timezone, and either would silently move the deadline on a device that is
 * meant to be left running all night. elapsedRealtime also keeps counting
 * while the device is asleep, which matters because the point of the timer is
 * to fire when nobody is looking.
 *
 * This holds state only. [dev.somnus.app.service.PlaybackService] runs it, so
 * the timer survives the UI being destroyed - which, with the screen off, is
 * the normal case rather than the exception.
 */
object SleepTimer {

    /** Offered durations, in minutes. */
    val PRESET_MINUTES = listOf(15, 30, 45, 60, 90)

    /** Longest custom timer accepted, in minutes. */
    const val MAX_MINUTES = 600

    private val _deadline = MutableStateFlow<Long?>(null)

    /** elapsedRealtime at which playback should have stopped, or null if off. */
    val deadline: StateFlow<Long?> = _deadline.asStateFlow()

    private val _totalMs = MutableStateFlow(0L)

    /** How long the running timer was set for; fixes the fade length. */
    val totalMs: StateFlow<Long> = _totalMs.asStateFlow()

    fun start(minutes: Int) {
        val clamped = minutes.coerceIn(1, MAX_MINUTES)
        val durationMs = clamped * 60_000L
        _totalMs.value = durationMs
        _deadline.value = SystemClock.elapsedRealtime() + durationMs
    }

    fun cancel() {
        _deadline.value = null
        _totalMs.value = 0L
    }

    /** Milliseconds left, or null when no timer is running. */
    fun remainingMs(): Long? =
        _deadline.value?.let { (it - SystemClock.elapsedRealtime()).coerceAtLeast(0L) }

    /**
     * How long the fade should last for a timer of [totalMs].
     *
     * A few minutes is long enough to be imperceptible, but a fixed few minutes
     * would be absurd on a short timer - a 5-minute nap timer should not spend
     * three of those minutes fading. So it is capped at a quarter of the total.
     */
    fun fadeMsFor(totalMs: Long): Long =
        minOf(MAX_FADE_MS, totalMs / 4).coerceAtLeast(MIN_FADE_MS)

    const val MAX_FADE_MS = 3 * 60_000L
    const val MIN_FADE_MS = 5_000L
}
