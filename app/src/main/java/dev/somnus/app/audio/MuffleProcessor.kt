package dev.somnus.app.audio

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin

/**
 * A low-pass stage in one layer's audio path, used to put that layer *outside*
 * the space the listener is in.
 *
 * Some sounds in Somnus are not really sounds, they are places: sitting in a
 * car, lying in a tent. When one of those is in the mix, everything else should
 * be heard through it. Rain on a windscreen is not the same rain you hear
 * standing in a field, and a thunderclap heard from inside a car is a dull roll
 * rather than a crack. Rather than ship a second, pre-muffled copy of every
 * recording - which would double 47 MB of assets and still only offer one fixed
 * amount of muffling - the filtering happens live, and how enclosed you are is
 * continuous.
 *
 * Two cascaded Butterworth biquads give 24 dB/octave. One stage at 12 dB/octave
 * reads as "slightly dull" rather than "behind glass"; the ear needs the
 * steeper slope to place the sound on the other side of something.
 *
 * Cost is a handful of multiply-adds per sample, which matters because Somnus
 * runs all night: this must not be a reason for the CPU to wake more than
 * playback already requires. When nothing is muffling, the filter is skipped
 * entirely and the buffer is copied through.
 */
class MuffleProcessor : BaseAudioProcessor() {

    /** Cutoff the listener is moving toward, in Hz. Written from the player thread. */
    @Volatile
    private var targetCutoffHz: Float = OPEN_HZ

    /** Cutoff actually in use; chases the target to avoid zipper noise. */
    private var currentCutoffHz: Float = OPEN_HZ

    private var sampleRate: Int = 48_000
    private var channelCount: Int = 2

    /** [stage][channel]. Two stages cascaded for a 24 dB/octave slope. */
    private var stages: Array<Array<Biquad>> = emptyArray()
    private var coeffsCutoffHz: Float = Float.NaN

    /**
     * How enclosed the listener is, 0 (open air) to 1 (fully inside).
     *
     * Mapped to cutoff geometrically, because pitch is logarithmic: a linear
     * sweep in Hz spends most of its travel in a range the ear barely
     * distinguishes, and the slider would feel dead over half its length.
     */
    fun setAmount(amount: Float) {
        val a = amount.coerceIn(0f, 1f)
        targetCutoffHz = if (a <= 0f) OPEN_HZ else OPEN_HZ * (CLOSED_HZ / OPEN_HZ).pow(a)
    }

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat):
        AudioProcessor.AudioFormat {
        // Only 16-bit PCM is handled. Returning NOT_SET leaves the processor
        // inactive and the sink bypasses it, which is the right failure: the
        // layer plays unmuffled rather than not at all.
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT) {
            return AudioProcessor.AudioFormat.NOT_SET
        }
        sampleRate = inputAudioFormat.sampleRate
        channelCount = inputAudioFormat.channelCount
        stages = Array(STAGE_COUNT) { Array(channelCount) { Biquad() } }
        coeffsCutoffHz = Float.NaN
        return inputAudioFormat
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val limit = inputBuffer.limit()
        val byteCount = limit - inputBuffer.position()
        val frames = byteCount / (2 * channelCount)
        if (frames <= 0) {
            inputBuffer.position(limit)
            return
        }

        val out = replaceOutputBuffer(byteCount)

        // Fully open at both ends of this block: nothing to do but copy. This is
        // the common case - most of the time no "place" is in the mix.
        if (currentCutoffHz >= OPEN_HZ && targetCutoffHz >= OPEN_HZ) {
            // Bulk copy; this advances both buffers' positions.
            out.put(inputBuffer)
            out.flip()
            return
        }

        inputBuffer.order(ByteOrder.nativeOrder())
        val input = inputBuffer.asShortBuffer()
        val outShorts = out.asShortBuffer()
        for (f in 0 until frames) {
            // Glide the cutoff per frame. A step change in filter coefficients
            // is audible as a click, so the slider has to slew.
            if (currentCutoffHz != targetCutoffHz) {
                currentCutoffHz += (targetCutoffHz - currentCutoffHz) * GLIDE
                if (kotlin.math.abs(targetCutoffHz - currentCutoffHz) < 1f) {
                    currentCutoffHz = targetCutoffHz
                }
            }
            // Recomputing coefficients per sample would be wasteful; only do it
            // when the cutoff has moved enough to matter.
            if (coeffsCutoffHz.isNaN() ||
                kotlin.math.abs(currentCutoffHz - coeffsCutoffHz) > coeffsCutoffHz * 0.01f
            ) {
                updateCoefficients(currentCutoffHz)
            }

            for (c in 0 until channelCount) {
                var sample = input.get().toFloat()
                for (s in 0 until STAGE_COUNT) {
                    sample = stages[s][c].process(sample)
                }
                outShorts.put(
                    sample.coerceIn(-32768f, 32767f).toInt().toShort(),
                )
            }
        }

        inputBuffer.position(limit)
        // asShortBuffer() writes through a view, which does NOT advance the
        // parent buffer's position. Without this the flip() below would set the
        // limit to zero, the sink would be handed an empty buffer every block,
        // and the renderer would stall with the layer stuck buffering.
        out.position(byteCount)
        out.flip()
    }

    override fun onFlush() {
        for (stage in stages) for (b in stage) b.reset()
        // Land directly on the target: a flush means a discontinuity anyway,
        // and gliding from a stale value would be audible as a sweep.
        currentCutoffHz = targetCutoffHz
        coeffsCutoffHz = Float.NaN
    }

    override fun onReset() {
        stages = emptyArray()
        currentCutoffHz = OPEN_HZ
        targetCutoffHz = OPEN_HZ
        coeffsCutoffHz = Float.NaN
    }

    private fun updateCoefficients(cutoffHz: Float) {
        val f = cutoffHz.coerceIn(40f, sampleRate / 2.2f)
        val w0 = 2.0 * PI * f / sampleRate
        val cosW0 = cos(w0)
        val alpha = sin(w0) / (2.0 * Q)
        val a0 = 1.0 + alpha
        val b0 = ((1.0 - cosW0) / 2.0 / a0).toFloat()
        val b1 = ((1.0 - cosW0) / a0).toFloat()
        val b2 = b0
        val a1 = (-2.0 * cosW0 / a0).toFloat()
        val a2 = ((1.0 - alpha) / a0).toFloat()
        for (stage in stages) for (b in stage) b.setCoefficients(b0, b1, b2, a1, a2)
        coeffsCutoffHz = f
    }

    /** Direct Form I biquad. One instance per channel per stage. */
    private class Biquad {
        private var b0 = 1f
        private var b1 = 0f
        private var b2 = 0f
        private var a1 = 0f
        private var a2 = 0f
        private var x1 = 0f
        private var x2 = 0f
        private var y1 = 0f
        private var y2 = 0f

        fun setCoefficients(b0: Float, b1: Float, b2: Float, a1: Float, a2: Float) {
            this.b0 = b0; this.b1 = b1; this.b2 = b2; this.a1 = a1; this.a2 = a2
        }

        fun process(x: Float): Float {
            val y = b0 * x + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2
            x2 = x1; x1 = x
            y2 = y1; y1 = y
            return y
        }

        fun reset() {
            x1 = 0f; x2 = 0f; y1 = 0f; y2 = 0f
        }
    }

    private companion object {
        /** Above this the filter is a no-op for anything a person can hear. */
        const val OPEN_HZ = 20_000f

        /** Fully enclosed. Low enough to read as "through a windscreen". */
        const val CLOSED_HZ = 620f

        const val STAGE_COUNT = 2
        const val Q = 0.70710678 // Butterworth, flat passband

        /** Per-frame glide coefficient: ~40 ms to settle at 48 kHz. */
        const val GLIDE = 0.0005f
    }
}
