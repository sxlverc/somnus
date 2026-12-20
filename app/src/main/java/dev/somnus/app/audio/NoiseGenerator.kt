package dev.somnus.app.audio

import kotlin.math.PI
import kotlin.math.exp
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

    /**
     * Brown with the top rolled off again: -12 dB/octave above ~150 Hz. Almost
     * all rumble, like a distant engine or a plane cabin. Needs headphones or
     * a decent speaker; a phone speaker plays little of it.
     */
    DEEP_BROWN,

    /**
     * Pink narrowed to the middle of the spectrum, centred near 400 Hz with
     * both ends rolled off. Fuller than pink and with no hiss: the soft "nature"
     * hush sleep apps call green noise.
     */
    GREEN,

    /**
     * White tilted towards how the ear hears: lifted in the bass, dipped
     * around 3-4 kHz where hearing is most sensitive, so no band stands out.
     * Pink without the hiss, brown without the boom.
     */
    GREY,

    /** Flat: every frequency at the same power. The classic fan or static. */
    WHITE,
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
 * Deep brown, green, grey and white were measured the same way, at a factor
 * of 1 (scripts/measure-noise.py --raw).
 *
 * These factors bring each generator to that same -25 LUFS reference, which
 * is also what their defaultVolume assumes. Re-measure with
 * scripts/measure-noise.py if any algorithm changes. At that level every one
 * of them peaks well under full scale, so the clamp below never bites: a
 * clamped peak would be a click.
 */
private const val BROWN_LEVEL = 0.239f
private const val PINK_LEVEL = 0.218f
private const val DEEP_BROWN_LEVEL = 0.540f
private const val GREEN_LEVEL = 1.046f
private const val GREY_LEVEL = 0.049f
private const val WHITE_LEVEL = 0.049f

/** Produces one sample at a time, in [-1, 1]. */
internal interface NoiseSource {
    fun next(): Float
}

/**
 * One-pole low-pass, the building block of the shaped noises: stable in
 * floating point at any corner, which a biquad down at 90 Hz is not.
 * [highPass] is the input minus the low-pass, a matching one-pole high-pass.
 */
internal class OnePole(cornerHz: Float) {
    private val a = (1.0 - exp(-2.0 * PI * cornerHz / SAMPLE_RATE_HZ)).toFloat()
    private var y = 0f

    fun lowPass(x: Float): Float {
        y += a * (x - y)
        return y
    }

    fun highPass(x: Float): Float = x - lowPass(x)
}

/** The leaky integrator brown noise is made of, before any level factor. */
private class BrownCore(seed: Long) {
    private val rng = Random(seed)
    private var last = 0f

    fun next(): Float {
        val white = rng.nextFloat() * 2f - 1f
        last = (last + 0.02f * white) / 1.02f
        return last * 3.5f
    }
}

/** Paul Kellett's pink filter, before any level factor. */
private class PinkCore(seed: Long) {
    private val rng = Random(seed)
    private var b0 = 0f
    private var b1 = 0f
    private var b2 = 0f
    private var b3 = 0f
    private var b4 = 0f
    private var b5 = 0f
    private var b6 = 0f

    fun next(): Float {
        val white = rng.nextFloat() * 2f - 1f
        b0 = 0.99886f * b0 + white * 0.0555179f
        b1 = 0.99332f * b1 + white * 0.0750759f
        b2 = 0.96900f * b2 + white * 0.1538520f
        b3 = 0.86650f * b3 + white * 0.3104856f
        b4 = 0.55000f * b4 + white * 0.5329522f
        b5 = -0.7616f * b5 - white * 0.0168980f
        val pink = (b0 + b1 + b2 + b3 + b4 + b5 + b6 + white * 0.5362f) * 0.11f
        b6 = white * 0.115926f
        return pink
    }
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
    private val core = BrownCore(seed)

    // 3.5 in the core restores roughly unity peak amplitude after the leak;
    // the level factor then matches it to the recorded sounds.
    override fun next(): Float = (core.next() * BROWN_LEVEL).coerceIn(-1f, 1f)
}

/**
 * Pink noise via Paul Kellett's filter: six one-pole filters summed to
 * approximate a -3 dB/octave slope to within about ±0.05 dB across the audio
 * band. Far cheaper than an FFT approach and perfectly adequate here.
 */
internal class PinkNoise(seed: Long) : NoiseSource {
    private val core = PinkCore(seed)

    override fun next(): Float = (core.next() * PINK_LEVEL).coerceIn(-1f, 1f)
}

/** Brown through one more pole at 90 Hz: a second -6 dB/octave on top. */
internal class DeepBrownNoise(seed: Long) : NoiseSource {
    private val core = BrownCore(seed)
    private val lp = OnePole(90f)

    override fun next(): Float = (lp.lowPass(core.next()) * DEEP_BROWN_LEVEL).coerceIn(-1f, 1f)
}

/** Pink, high-passed twice at 330 Hz and low-passed twice at 900 Hz. */
internal class GreenNoise(seed: Long) : NoiseSource {
    private val core = PinkCore(seed)
    private val hp1 = OnePole(330f)
    private val hp2 = OnePole(330f)
    private val lp1 = OnePole(900f)
    private val lp2 = OnePole(900f)

    override fun next(): Float {
        val band = lp2.lowPass(lp1.lowPass(hp2.highPass(hp1.highPass(core.next()))))
        return (band * GREEN_LEVEL).coerceIn(-1f, 1f)
    }
}

/**
 * White with a bass shelf (+9 dB below ~200 Hz) and a dip of about 3 dB
 * around 3-4 kHz, cut from a band between two pairs of poles at 2.6 and
 * 4.2 kHz. Roughly the 40-phon equal-loudness contour turned upside down,
 * with the deep bass lift capped so it does not turn into brown.
 */
internal class GreyNoise(seed: Long) : NoiseSource {
    private val rng = Random(seed)
    private val shelf = OnePole(200f)
    private val lp1 = OnePole(4200f)
    private val lp2 = OnePole(4200f)
    private val hp1 = OnePole(2600f)
    private val hp2 = OnePole(2600f)

    override fun next(): Float {
        val white = rng.nextFloat() * 2f - 1f
        val lifted = white + 2.6f * shelf.lowPass(white)
        val presence = hp2.highPass(hp1.highPass(lp2.lowPass(lp1.lowPass(lifted))))
        return ((lifted - 0.62f * presence) * GREY_LEVEL).coerceIn(-1f, 1f)
    }
}

internal class WhiteNoise(seed: Long) : NoiseSource {
    private val rng = Random(seed)

    override fun next(): Float = ((rng.nextFloat() * 2f - 1f) * WHITE_LEVEL).coerceIn(-1f, 1f)
}

internal fun noiseSource(kind: NoiseKind, seed: Long): NoiseSource = when (kind) {
    NoiseKind.BROWN -> BrownNoise(seed)
    NoiseKind.PINK -> PinkNoise(seed)
    NoiseKind.DEEP_BROWN -> DeepBrownNoise(seed)
    NoiseKind.GREEN -> GreenNoise(seed)
    NoiseKind.GREY -> GreyNoise(seed)
    NoiseKind.WHITE -> WhiteNoise(seed)
}
