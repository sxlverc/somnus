package dev.somnus.app

import dev.somnus.app.audio.NoiseKind
import dev.somnus.app.audio.noiseSource
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.sqrt
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The generators against scripts/measure-noise.py, which transcribes them and
 * measured each at -25 LUFS. If the Kotlin and the transcription drift apart,
 * the level constants were derived for a sound the app does not make.
 */
class NoiseGeneratorTest {

    /** RMS each generator produces, from measure-noise.py's transcription. */
    private val expectedRmsDb = mapOf(
        NoiseKind.BROWN to -26.39,
        NoiseKind.PINK to -27.54,
        NoiseKind.DEEP_BROWN to -23.65,
        NoiseKind.GREEN to -27.64,
        NoiseKind.GREY to -30.51,
        NoiseKind.WHITE to -30.97,
    )

    private fun render(kind: NoiseKind, seconds: Int = 20): FloatArray {
        val source = noiseSource(kind, seed = 42L)
        // The first second is the filters settling; nobody hears it as level.
        repeat(48_000) { source.next() }
        return FloatArray(48_000 * seconds) { source.next() }
    }

    private fun db(v: Double) = 20 * log10(v)

    @Test
    fun `every kind has an expected level`() {
        assertTrue(NoiseKind.entries.all { it in expectedRmsDb })
    }

    @Test
    fun `each kind plays at the level its constant was derived for`() {
        for ((kind, expected) in expectedRmsDb) {
            val x = render(kind)
            val rms = db(sqrt(x.sumOf { it.toDouble() * it } / x.size))
            assertTrue("$kind: rms $rms dBFS, expected $expected", abs(rms - expected) < 0.5)
        }
    }

    @Test
    fun `no kind comes near the clamp`() {
        // A clamped sample is a click, the one thing this app must not make.
        for (kind in NoiseKind.entries) {
            val peak = db(render(kind).maxOf { abs(it) }.toDouble())
            assertTrue("$kind peaks at $peak dBFS", peak < -6.0)
        }
    }

    @Test
    fun `left and right are independent`() {
        // NoiseDataSource seeds the ears differently; the same seed twice would
        // collapse the noise to the middle of the head.
        for (kind in NoiseKind.entries) {
            val a = noiseSource(kind, 1L)
            val b = noiseSource(kind, 1L.inv() * 31)
            var same = 0
            repeat(10_000) { if (a.next() == b.next()) same++ }
            assertTrue("$kind: $same identical samples", same < 100)
        }
    }
}
