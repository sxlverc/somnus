package dev.somnus.app.audio

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Reflections, which is what makes a space feel large.
 *
 * [MuffleProcessor] puts a sound on the other side of something; this puts it
 * in a room. They are not the same: a car muffles because glass absorbs
 * treble, while a hall colours a sound because thousands of reflections arrive
 * behind it, slightly later and slightly different in each ear. Rain is the
 * clearest case - the same recording is a shower outside a window, a downpour
 * on a warehouse roof, or weather heard from a cathedral, and only the
 * reflections differ.
 *
 * A Schroeder-Moorer network: four comb filters in parallel build the dense
 * tail, two allpass filters in series smear what the combs leave regular. The
 * classic Freeverb tunings are used, scaled to the actual sample rate, with
 * the right channel's delays offset so the two ears are given something to
 * disagree about - a reverb identical in both channels sits inside the head
 * rather than around it.
 *
 * Four combs rather than Freeverb's eight. The missing density is audible on
 * transient material, which Somnus does not have: these are continuous
 * textures, and halving the delay lines halves the cost of a filter that runs
 * for eight hours a night. When nothing is being reverberated the whole
 * network is skipped and the buffer is copied through, which is the usual case
 * because the control rests at zero.
 *
 * Applied to every layer, enclosing sounds included. Being in a car does not
 * exempt the engine from the room the car is parked in, and because the
 * network is linear, reverberating each layer separately gives the same result
 * as reverberating the sum - it just costs more, which is why the bypass
 * matters.
 */
class ReverbProcessor : BaseAudioProcessor() {

    /** Amount the listener is moving toward. Written from the player thread. */
    @Volatile
    private var targetAmount: Float = 0f

    /** Amount actually in use; chases the target so the room fades, not cuts. */
    private var currentAmount: Float = 0f

    private var sampleRate: Int = 48_000
    private var channelCount: Int = 2

    private var tanks: Array<Tank> = emptyArray()

    /** Feedback the combs are currently set to, so it is only rewritten when it moves. */
    private var appliedFeedback: Float = Float.NaN

    /**
     * How much room is around the sound, 0 (none) to 1 (large).
     *
     * One control, not three. Room size, wet level and the loss of dry signal
     * all move together because they move together in life: a bigger room is
     * not merely a longer tail, it is one you hear more of relative to the
     * source. Splitting them would be three sliders that are only usable in
     * combination.
     */
    fun setAmount(amount: Float) {
        targetAmount = amount.coerceIn(0f, 1f)
    }

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat):
        AudioProcessor.AudioFormat {
        // 16-bit PCM only; NOT_SET leaves the processor inactive and the layer
        // plays dry rather than not at all.
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT) {
            return AudioProcessor.AudioFormat.NOT_SET
        }
        sampleRate = inputAudioFormat.sampleRate
        channelCount = inputAudioFormat.channelCount
        tanks = Array(channelCount) { channel -> Tank(sampleRate, channel) }
        appliedFeedback = Float.NaN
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

        // Dry at both ends of this block: copy through, and let the delay
        // lines keep whatever is in them. They are silent by the time this is
        // reached, because currentAmount only lands on zero after gliding
        // there, and the wet signal is scaled by it the whole way down.
        if (currentAmount <= 0f && targetAmount <= 0f) {
            out.put(inputBuffer)
            out.flip()
            return
        }

        inputBuffer.order(ByteOrder.nativeOrder())
        val input = inputBuffer.asShortBuffer()
        val outShorts = out.asShortBuffer()
        for (f in 0 until frames) {
            if (currentAmount != targetAmount) {
                currentAmount += (targetAmount - currentAmount) * GLIDE
                if (abs(targetAmount - currentAmount) < 1e-4f) currentAmount = targetAmount
            }

            val feedback = FEEDBACK_MIN + (FEEDBACK_MAX - FEEDBACK_MIN) * currentAmount
            // Rewriting the feedback on every comb every frame would be most
            // of the cost of the filter for a value that barely moves.
            if (appliedFeedback.isNaN() || abs(feedback - appliedFeedback) > 1e-3f) {
                for (tank in tanks) tank.setFeedback(feedback)
                appliedFeedback = feedback
            }

            val wet = WET_MAX * currentAmount
            // The dry signal gives way a little as the room comes up. Adding
            // wet on top of an untouched dry would make the slider a loudness
            // control as much as a space control, and the mix would get louder
            // every time someone asked for a larger room.
            val dry = 1f - DRY_LOSS * currentAmount

            for (c in 0 until channelCount) {
                val sample = input.get().toFloat()
                val reflected = tanks[c].process(sample * INPUT_GAIN)
                outShorts.put(
                    (sample * dry + reflected * wet)
                        .coerceIn(-32768f, 32767f).toInt().toShort(),
                )
            }
        }

        inputBuffer.position(limit)
        // asShortBuffer() is a view and does not advance the parent's
        // position; see the same note in MuffleProcessor.
        out.position(byteCount)
        out.flip()
    }

    override fun onFlush() {
        // Whatever is in the delay lines belongs to audio that is no longer
        // being played; keeping it would ring the old material over the new.
        for (tank in tanks) tank.reset()
        currentAmount = targetAmount
        appliedFeedback = Float.NaN
    }

    override fun onReset() {
        tanks = emptyArray()
        currentAmount = 0f
        targetAmount = 0f
        appliedFeedback = Float.NaN
    }

    /** One channel's reflections: combs in parallel, then allpasses in series. */
    private class Tank(private val sampleRate: Int, private val channel: Int) {
        // Freeverb's tunings are in samples at 44.1 kHz. Used at another rate
        // unscaled they would change the size of the room with the sample
        // rate of the file, so the same mix would sound different depending on
        // which recording was in it.
        private fun scaled(base: Int, spread: Int): Int =
            (((base + spread * channel) * sampleRate) / 44_100.0).roundToInt().coerceAtLeast(1)

        private val combs = Array(COMB_TUNINGS.size) { i ->
            Comb(scaled(COMB_TUNINGS[i], STEREO_SPREAD))
        }
        private val allpasses = Array(ALLPASS_TUNINGS.size) { i ->
            Allpass(scaled(ALLPASS_TUNINGS[i], STEREO_SPREAD))
        }

        fun setFeedback(feedback: Float) {
            for (comb in combs) comb.feedback = feedback
        }

        fun process(input: Float): Float {
            var sum = 0f
            for (comb in combs) sum += comb.process(input)
            for (allpass in allpasses) sum = allpass.process(sum)
            return sum
        }

        fun reset() {
            for (comb in combs) comb.reset()
            for (allpass in allpasses) allpass.reset()
        }
    }

    /**
     * A comb filter with a one-pole lowpass in its feedback path.
     *
     * The lowpass is what stops the tail sounding like a metal pipe: in any
     * real space the high frequencies are absorbed first, so each reflection
     * is duller than the one before it and the tail darkens as it decays.
     */
    private class Comb(size: Int) {
        private val buffer = FloatArray(size)
        private var index = 0
        private var filterStore = 0f
        var feedback = FEEDBACK_MIN

        fun process(input: Float): Float {
            val output = buffer[index]
            filterStore = output * (1f - DAMPING) + filterStore * DAMPING
            buffer[index] = input + filterStore * feedback
            index = (index + 1) % buffer.size
            return output
        }

        fun reset() {
            buffer.fill(0f)
            filterStore = 0f
            index = 0
        }
    }

    /**
     * An allpass filter: passes every frequency at the same level but delays
     * them by different amounts, which breaks up the regular spacing the combs
     * leave behind without colouring the result.
     */
    private class Allpass(size: Int) {
        private val buffer = FloatArray(size)
        private var index = 0

        fun process(input: Float): Float {
            val delayed = buffer[index]
            buffer[index] = input + delayed * ALLPASS_FEEDBACK
            index = (index + 1) % buffer.size
            return delayed - input
        }

        fun reset() {
            buffer.fill(0f)
            index = 0
        }
    }

    private companion object {
        /** Freeverb comb tunings, in samples at 44.1 kHz. Mutually prime. */
        val COMB_TUNINGS = intArrayOf(1116, 1277, 1422, 1617)

        /** Freeverb allpass tunings, in samples at 44.1 kHz. */
        val ALLPASS_TUNINGS = intArrayOf(556, 341)

        /** How far the right channel's delays are offset from the left's. */
        const val STEREO_SPREAD = 23

        /**
         * Comb feedback at each end of the control: a small room to a large
         * one. Stops well short of 1, where the tail stops decaying and the
         * network rings forever - which in an app that plays all night would
         * accumulate rather than merely sound wrong.
         */
        const val FEEDBACK_MIN = 0.70f
        const val FEEDBACK_MAX = 0.89f

        /**
         * How much treble each reflection loses. Fairly dark: a bedroom with
         * soft furnishings, not a tiled bathroom, which is both the kinder
         * sound before sleep and the more plausible room to be in.
         */
        const val DAMPING = 0.45f

        /** Conventional allpass coefficient; only the smearing is wanted. */
        const val ALLPASS_FEEDBACK = 0.5f

        /**
         * Scaling into the network, set so the reflections land about 12 dB
         * under the dry signal at the top of the control.
         *
         * This was 0.030, reasoned from the combs' combined gain of around
         * thirty. That figure is the gain for a steady tone, and nothing here
         * plays one: rain, fire and wind are noise, and a comb sums delayed
         * copies of noise that do not line up, so they add in power rather
         * than in amplitude. The real gain for this material is nearer four,
         * and the measured result was reflections 22 dB down - a room nobody
         * could hear, behind a control whose only audible effect was the 2.5 dB
         * the dry path was giving up for it.
         *
         * See EffectsMeasurementTest, which reports the level this produces.
         */
        const val INPUT_GAIN = 0.092f

        /** Wet level at the top of the control. */
        const val WET_MAX = 0.45f

        /**
         * How much dry signal is given up at the top of the control.
         *
         * Only enough to hold the level steady. Dry and wet are uncorrelated,
         * so they add in power: at the wet level above, giving up this much
         * leaves the sum within a tenth of a dB of the dry signal across the
         * whole travel. It was 0.25, which was a far larger cut than the wet
         * signal of the time was replacing, so asking for a bigger room made
         * the mix quieter and did very little else.
         */
        const val DRY_LOSS = 0.03f

        /**
         * Per-frame glide: a time constant of ~400 ms at 48 kHz, so a change
         * arrives over about two seconds.
         *
         * Ten times slower than the muffle's, because this fades the tail out
         * as well as the wet level. At the muffle's rate a room being turned
         * off disappears in 40 ms, which is heard as the reflections being cut
         * rather than the space being left.
         */
        const val GLIDE = 0.00005f
    }
}
