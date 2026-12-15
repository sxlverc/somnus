@file:Suppress("DEPRECATION")

package dev.somnus.app

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import dev.somnus.app.audio.MuffleProcessor
import dev.somnus.app.audio.ReverbProcessor
import dev.somnus.app.audio.StereoWidthProcessor
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.max
import kotlin.random.Random

/**
 * The audio stages, driven the way the sink drives them.
 *
 * These run in a plain JVM test because media3's processors are ordinary
 * ByteBuffer code; nothing here needs a device. That matters, because the
 * failures these stages can produce are not compile errors. A processor that
 * returns a short buffer stalls the renderer and the layer sticks on
 * "buffering" - the note in [MuffleProcessor.queueInput] records exactly that
 * bug - and a feedback path slightly over unity is inaudible for a minute and
 * deafening by morning.
 */
class AudioProcessorTest {

    private val format = AudioProcessor.AudioFormat(48_000, 2, C.ENCODING_PCM_16BIT)

    /** Push one block through a configured processor and collect what comes out. */
    private fun AudioProcessor.push(frames: ShortArray): ShortArray {
        val input = ByteBuffer
            .allocateDirect(frames.size * 2)
            .order(ByteOrder.nativeOrder())
        input.asShortBuffer().put(frames)
        input.limit(frames.size * 2)

        queueInput(input)
        assertFalse("the processor left input unconsumed", input.hasRemaining())

        val out = getOutput()
        val result = ShortArray(out.remaining() / 2)
        out.order(ByteOrder.nativeOrder()).asShortBuffer().get(result)
        return result
    }

    /** Interleaved stereo noise, loud enough that rounding is not the story. */
    private fun noise(frames: Int, seed: Int = 1): ShortArray {
        val rng = Random(seed)
        return ShortArray(frames * 2) { (rng.nextInt(-12_000, 12_000)).toShort() }
    }

    private fun stereo(vararg pairs: Pair<Int, Int>): ShortArray =
        ShortArray(pairs.size * 2) { i ->
            val (l, r) = pairs[i / 2]
            (if (i % 2 == 0) l else r).toShort()
        }

    private fun peak(samples: ShortArray): Int =
        samples.fold(0) { acc, s -> max(acc, abs(s.toInt())) }

    // ------------------------------------------------------------- width

    @Test
    fun `width leaves the signal untouched when nothing is narrowing`() {
        val p = StereoWidthProcessor().apply { configure(format); flush() }
        val input = noise(256)
        // Sample-for-sample identical, not merely similar: the bypass is the
        // path taken all night, so it must not even round.
        assertArrayEquals(input, p.push(input))
    }

    @Test
    fun `width returns as many frames as it was given`() {
        val p = StereoWidthProcessor().apply { configure(format) }
        p.setNarrowing(1f)
        p.flush()
        val input = noise(512)
        assertEquals(input.size, p.push(input).size)
    }

    @Test
    fun `narrowing shrinks what the two channels disagree about`() {
        val p = StereoWidthProcessor().apply { configure(format) }
        p.setNarrowing(1f)
        // flush lands on the target instead of gliding, so this measures the
        // settled width rather than the first 40 ms of the move.
        p.flush()

        // Equal and opposite is pure side signal: all disagreement, no centre.
        val out = p.push(stereo(*Array(64) { 8_000 to -8_000 }))
        val narrowed = abs(out[0].toInt())
        assertTrue("side signal should shrink (was $narrowed of 8000)", narrowed < 8_000)
        assertTrue("side signal should not collapse to mono (was $narrowed)", narrowed > 0)
    }

    @Test
    fun `narrowing does not touch what the two channels agree about`() {
        val p = StereoWidthProcessor().apply { configure(format) }
        p.setNarrowing(1f)
        p.flush()

        // Identical channels are pure mid. If this moved, the control would be
        // a volume knob rather than a width control.
        val input = stereo(*Array(64) { 8_000 to 8_000 })
        val out = p.push(input)
        assertEquals(8_000, out[0].toInt().toLong().toInt())
        assertArrayEquals(input, out)
    }

    @Test
    fun `width stands aside for mono, which has no image to narrow`() {
        val mono = AudioProcessor.AudioFormat(48_000, 1, C.ENCODING_PCM_16BIT)
        val p = StereoWidthProcessor()
        p.configure(mono)
        assertFalse("mono should leave the stage inactive", p.isActive)
    }

    // ------------------------------------------------------------ reverb

    @Test
    fun `reverb leaves the signal untouched when there is no room`() {
        val p = ReverbProcessor().apply { configure(format); flush() }
        val input = noise(256)
        assertArrayEquals(input, p.push(input))
    }

    @Test
    fun `reverb returns as many frames as it was given`() {
        val p = ReverbProcessor().apply { configure(format) }
        p.setAmount(1f)
        p.flush()
        val input = noise(512)
        assertEquals(input.size, p.push(input).size)
    }

    @Test
    fun `reverb keeps sounding after the sound stops`() {
        val p = ReverbProcessor().apply { configure(format) }
        p.setAmount(1f)
        p.flush()

        p.push(noise(24_000))
        // Half a second of digital silence. Anything coming out of it is a
        // reflection, which is the whole claim this stage makes.
        val tail = p.push(ShortArray(24_000 * 2))
        assertTrue("a room should ring after the source stops", peak(tail) > 0)
    }

    @Test
    fun `the tail decays instead of accumulating`() {
        val p = ReverbProcessor().apply { configure(format) }
        p.setAmount(1f)
        p.flush()

        p.push(noise(48_000))
        val first = peak(p.push(ShortArray(48_000 * 2)))
        val later = peak(p.push(ShortArray(48_000 * 2)))
        // Feedback at or above unity is the one failure mode that gets worse
        // the longer the app is left running, which here is all night.
        assertTrue("tail grew from $first to $later", later < first)
    }

    @Test
    fun `a long loud run at full room never saturates the output`() {
        val p = ReverbProcessor().apply { configure(format) }
        p.setAmount(1f)
        p.flush()

        var clipped = 0
        repeat(20) { block ->
            val out = p.push(noise(24_000, seed = block + 2))
            clipped += out.count { abs(it.toInt()) >= 32_767 }
        }
        // Ten seconds of material at a level a real mix never reaches. The
        // clamp in the processor would hide a runaway as distortion rather
        // than as a crash, so the check is that the clamp is not being used.
        assertEquals("output hit the clamp $clipped times", 0, clipped)
    }

    @Test
    fun `a flush drops the previous room rather than ringing it over the next`() {
        val p = ReverbProcessor().apply { configure(format) }
        p.setAmount(1f)
        p.flush()

        p.push(noise(24_000))
        p.flush()
        // After a seek or a loop point, whatever was in the delay lines
        // belongs to audio that is no longer playing.
        assertEquals(0, peak(p.push(ShortArray(4_800 * 2))))
    }

    // ------------------------------------------------------------ muffle

    @Test
    fun `muffle leaves the signal untouched when nothing is enclosing`() {
        // Not new, but it shares the bypass and buffer handling the two new
        // stages copied, so it is worth pinning down here too.
        val p = MuffleProcessor().apply { configure(format); flush() }
        val input = noise(256)
        assertArrayEquals(input, p.push(input))
    }

    @Test
    fun `muffle returns as many frames as it was given`() {
        val p = MuffleProcessor().apply { configure(format) }
        p.setAmount(1f)
        p.flush()
        val input = noise(512)
        assertEquals(input.size, p.push(input).size)
    }

    @Test
    fun `being shut in costs treble`() {
        val p = MuffleProcessor().apply { configure(format) }
        p.setAmount(1f)
        p.flush()

        // Alternating sign at every frame is the Nyquist rate: as high as a
        // sampled signal goes, so a low-pass should all but remove it.
        val input = stereo(*Array(2_048) { i -> if (i % 2 == 0) 10_000 to 10_000 else -10_000 to -10_000 })
        val out = p.push(input)
        // Measured past the filter's settling time at the start of the block.
        val settled = peak(out.copyOfRange(2_048, out.size))
        assertTrue("full enclosure should kill treble (peak was $settled)", settled < 1_000)
    }
}
