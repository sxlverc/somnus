package dev.somnus.app

import dev.somnus.app.audio.VolumeCurve
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.log10

class VolumeCurveTest {

    @Test
    fun `full travel is unity gain`() {
        assertEquals(1f, VolumeCurve.gainFor(1f), 1e-4f)
    }

    @Test
    fun `zero is silence, not merely quiet`() {
        // A slider at the bottom must actually stop, otherwise the quietest
        // setting still plays all night.
        assertEquals(0f, VolumeCurve.gainFor(0f), 0f)
    }

    @Test
    fun `the slider is evenly spaced in decibels`() {
        // This is the whole point of the curve: equal travel, equal dB.
        val quarters = listOf(1f, 0.75f, 0.5f, 0.25f)
            .map { 20f * log10(VolumeCurve.gainFor(it)) }
        quarters.zipWithNext().forEach { (louder, quieter) ->
            assertEquals(VolumeCurve.RANGE_DB / 4f, louder - quieter, 0.01f)
        }
    }

    @Test
    fun `mid travel is twenty decibels down, not half`() {
        // The bug this curve fixes: a linear slider put 0.5 at -6 dB and
        // crammed every usable bedroom level below 0.1.
        val gain = VolumeCurve.gainFor(0.5f)
        assertEquals(-20f, 20f * log10(gain), 0.01f)
        assertTrue("mid slider should be far below half amplitude", gain < 0.2f)
    }

    @Test
    fun `position and gain round trip`() {
        var p = 0.05f
        while (p <= 1f) {
            val back = VolumeCurve.positionFor(VolumeCurve.gainFor(p))
            assertTrue("round trip drifted at $p (got $back)", abs(back - p) < 1e-3f)
            p += 0.05f
        }
    }

    @Test
    fun `gain rises monotonically with the slider`() {
        var previous = -1f
        for (step in 0..100) {
            val gain = VolumeCurve.gainFor(step / 100f)
            assertTrue("gain went backwards at step $step", gain > previous)
            previous = gain
        }
    }

    @Test
    fun `out of range input is clamped rather than extrapolated`() {
        assertEquals(1f, VolumeCurve.gainFor(5f), 1e-4f)
        assertEquals(0f, VolumeCurve.gainFor(-5f), 0f)
        assertEquals(1f, VolumeCurve.positionFor(5f), 1e-4f)
        assertEquals(0f, VolumeCurve.positionFor(-5f), 0f)
    }
}
