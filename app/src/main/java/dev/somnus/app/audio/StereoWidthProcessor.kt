package dev.somnus.app.audio

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs

/**
 * Narrows one layer's stereo image, used to push that layer further away.
 *
 * Distance is not only quieter and duller. The further a source is, the less
 * the two ears disagree about it: at arm's length the difference between what
 * each ear hears is large, across a field it is almost nothing, which is why a
 * distant source feels like it is coming from one point rather than from
 * around you. Dropping the level and rolling off the treble without this
 * leaves the sound wide and close while pretending to be far, and the ear
 * notices the contradiction even when the listener cannot name it.
 *
 * Works in mid/side: the mid is what the two channels agree on, the side is
 * what they do not, and scaling the side alone changes the width without
 * touching the centre or the level of a mono source.
 *
 * The side is never scaled all the way to zero. Hard mono is its own
 * artefact - the mix collapses to a line between the ears, which sounds like
 * a fault rather than like distance - and real distant sound keeps some
 * spaciousness from the room it crosses.
 */
class StereoWidthProcessor : BaseAudioProcessor() {

    /** Width the listener is moving toward. Written from the player thread. */
    @Volatile
    private var targetWidth: Float = FULL

    /** Width actually in use; chases the target to avoid a jump in the image. */
    private var currentWidth: Float = FULL

    private var channelCount: Int = 2

    /**
     * How much to narrow this layer, 0 (untouched) to 1 (narrowest offered).
     *
     * An amount rather than a width, matching [MuffleProcessor.setAmount] and
     * [ReverbProcessor.setAmount]: every stage in the chain is handed the same
     * kind of number, zero always means "do nothing", and how far the far end
     * actually goes stays a tuning decision inside the stage.
     */
    fun setNarrowing(amount: Float) {
        val a = amount.coerceIn(0f, 1f)
        targetWidth = FULL - (FULL - NARROWEST) * a
    }

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat):
        AudioProcessor.AudioFormat {
        // Stereo 16-bit PCM only. Anything else has no image to narrow, and
        // returning NOT_SET leaves this processor inactive so the sink passes
        // the layer through untouched - the right failure for a non-essential
        // stage.
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT ||
            inputAudioFormat.channelCount != 2
        ) {
            return AudioProcessor.AudioFormat.NOT_SET
        }
        channelCount = inputAudioFormat.channelCount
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

        // Full width at both ends of this block: copy through. This is the
        // common case, because distance sits at zero unless someone moves it.
        if (currentWidth >= FULL && targetWidth >= FULL) {
            out.put(inputBuffer)
            out.flip()
            return
        }

        inputBuffer.order(ByteOrder.nativeOrder())
        val input = inputBuffer.asShortBuffer()
        val outShorts = out.asShortBuffer()
        for (f in 0 until frames) {
            // Glide, for the same reason the muffle does: a step change in
            // width is a step change in level on anything off-centre.
            if (currentWidth != targetWidth) {
                currentWidth += (targetWidth - currentWidth) * GLIDE
                if (abs(targetWidth - currentWidth) < 1e-4f) currentWidth = targetWidth
            }

            val left = input.get().toFloat()
            val right = input.get().toFloat()
            val mid = (left + right) * 0.5f
            val side = (left - right) * 0.5f * currentWidth
            outShorts.put((mid + side).coerceIn(-32768f, 32767f).toInt().toShort())
            outShorts.put((mid - side).coerceIn(-32768f, 32767f).toInt().toShort())
        }

        inputBuffer.position(limit)
        // asShortBuffer() is a view and does not advance the parent's
        // position; without this the sink is handed an empty buffer. See the
        // same note in MuffleProcessor.
        out.position(byteCount)
        out.flip()
    }

    override fun onFlush() {
        // A flush is a discontinuity already, so land on the target rather
        // than gliding from a stale width across the seam.
        currentWidth = targetWidth
    }

    override fun onReset() {
        currentWidth = FULL
        targetWidth = FULL
    }

    private companion object {
        /** The width that changes nothing. */
        const val FULL = 1f

        /**
         * How much of the stereo image survives at the far end of the travel.
         *
         * Keeping a third of the side signal reads as "across the room"
         * without collapsing to the dead centre line that hard mono gives.
         */
        const val NARROWEST = 0.35f

        /** Per-frame glide: ~40 ms to settle at 48 kHz, as for the muffle. */
        const val GLIDE = 0.0005f
    }
}
