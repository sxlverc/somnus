package dev.somnus.app

import dev.somnus.app.data.SleepTimer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SleepTimerTest {

    @Test
    fun `a long timer fades for the full three minutes`() {
        assertEquals(SleepTimer.MAX_FADE_MS, SleepTimer.fadeMsFor(90 * 60_000L))
        assertEquals(SleepTimer.MAX_FADE_MS, SleepTimer.fadeMsFor(30 * 60_000L))
    }

    @Test
    fun `a short timer does not spend most of itself fading`() {
        // A five minute nap fading for three of them would be absurd.
        val total = 5 * 60_000L
        assertEquals(total / 4, SleepTimer.fadeMsFor(total))
        assertTrue(SleepTimer.fadeMsFor(total) < SleepTimer.MAX_FADE_MS)
    }

    @Test
    fun `the shortest timer the UI offers still fades for a quarter of itself`() {
        // One minute is the floor SleepTimer.start clamps to.
        assertEquals(15_000L, SleepTimer.fadeMsFor(60_000L))
    }

    @Test
    fun `the fade never collapses to nothing`() {
        // Guards durations the UI cannot currently produce, so that a future
        // caller passing something tiny gets a fade rather than a hard cut.
        assertTrue(SleepTimer.fadeMsFor(1_000L) >= SleepTimer.MIN_FADE_MS)
        assertTrue(SleepTimer.fadeMsFor(0L) >= SleepTimer.MIN_FADE_MS)
    }

    @Test
    fun `the fade is never longer than the timer itself`() {
        listOf(1, 5, 15, 30, 45, 60, 90).forEach { minutes ->
            val total = minutes * 60_000L
            assertTrue(
                "fade outlasts a $minutes minute timer",
                SleepTimer.fadeMsFor(total) <= total,
            )
        }
    }

    @Test
    fun `the offered presets are the ones the brief asked for`() {
        assertEquals(listOf(15, 30, 45, 60, 90), SleepTimer.PRESET_MINUTES)
    }
}
