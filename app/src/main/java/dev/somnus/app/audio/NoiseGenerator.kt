package dev.somnus.app.audio

import kotlin.random.Random

/**
 * Noise Somnus synthesises rather than ships as a file.
 *
 * Generating it has three advantages over a recording: the app works before a
 * single sound file has been downloaded, the asset costs no APK space, and
 * above all there is no loop point, so there is no seam that could click.
 */
enum class NoiseKind {
    /** -6 dB/octave. Deep and dull; the one most people mean by "sleep noise". */
    BROWN,

    /** -3 dB/octave. Brighter than brown, closer to rainfall or a fan. */
    PINK,
}

/**
 * Level calibration.
 *
 * Generated noise has no natural level, so it has to be matched to the
 * recordings by hand or it will not sit in a mix. Measured raw, the generators
 * came out at -12.5 LUFS (brown) and -11.7 LUFS (pink) with peaks at full
 * scale, against a median of -24.9 LUFS across the shipped recordings: 12-13 dB
 * louder than a typical layer, 28 dB louder than campfire, and using all of the
 * headroom that process-sounds.sh leaves for mixing several layers.
 *
 * These factors bring each generator to that same -24.9 LUFS reference, which
 * is also what their defaultVolume assumes. Re-measure with
 * scripts/measure-noise.py if either algorithm changes.
 */
private const val BROWN_LEVEL = 0.239f
private const val PINK_LEVEL = 0.218f

/** Produces one sample at a time, in [-1, 1]. */
internal interface NoiseSource {
    fun next(): Float
}

/**
 * Brown (Brownian) noise: the running integral of white noise.
 *
 * Integrating plain white noise is a random walk, which drifts away from zero
 * without bound and eventually clips. The division by 1.02 makes the
 * integrator "leaky", pulling the value gently back towards zero so the signal
 * stays centred over hours of playback.
 */
internal class BrownNoise(seed: Long) : NoiseSource {
    private val rng = Random(seed)
    private var last = 0f

    override fun next(): Float {
        val white = rng.nextFloat() * 2f - 1f
        last = (last + 0.02f * white) / 1.02f
        // 3.5 restores roughly unity peak amplitude after the leak; the
        // level factor then matches it to the recorded sounds.
        return (last * 3.5f * BROWN_LEVEL).coerceIn(-1f, 1f)
    }
}

/**
 * Pink noise via Paul Kellett's filter: six one-pole filters summed to
 * approximate a -3 dB/octave slope to within about ±0.05 dB across the audio
 * band. Far cheaper than an FFT approach and perfectly adequate here.
 */
internal class PinkNoise(seed: Long) : NoiseSource {
    private val rng = Random(seed)
    private var b0 = 0f
    private var b1 = 0f
    private var b2 = 0f
    private var b3 = 0f
    private var b4 = 0f
    private var b5 = 0f
    private var b6 = 0f

    override fun next(): Float {
        val white = rng.nextFloat() * 2f - 1f
        b0 = 0.99886f * b0 + white * 0.0555179f
        b1 = 0.99332f * b1 + white * 0.0750759f
        b2 = 0.96900f * b2 + white * 0.1538520f
        b3 = 0.86650f * b3 + white * 0.3104856f
        b4 = 0.55000f * b4 + white * 0.5329522f
        b5 = -0.7616f * b5 - white * 0.0168980f
        val pink = (b0 + b1 + b2 + b3 + b4 + b5 + b6 + white * 0.5362f) * 0.11f
        b6 = white * 0.115926f
        return (pink * PINK_LEVEL).coerceIn(-1f, 1f)
    }
}

internal fun noiseSource(kind: NoiseKind, seed: Long): NoiseSource = when (kind) {
    NoiseKind.BROWN -> BrownNoise(seed)
    NoiseKind.PINK -> PinkNoise(seed)
}
