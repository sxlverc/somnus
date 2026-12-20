@file:Suppress("DEPRECATION")

package dev.somnus.app

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import dev.somnus.app.audio.Effects
import dev.somnus.app.audio.MuffleProcessor
import dev.somnus.app.audio.ReverbProcessor
import dev.somnus.app.audio.StereoWidthProcessor
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * What the effect constants actually do, measured rather than reasoned.
 *
 * [dev.somnus.app.data.BetaFeature.EFFECTS] is in beta because its amounts
 * were worked out on paper. This is the half of that which does not need
 * ears: decay times, level changes, filter corners and stereo width, taken
 * from the real processors driven the way the sink drives them. It says what
 * the numbers are, so listening can be about whether they are *right* rather
 * than about what they even are.
 *
 * Prints a report rather than asserting. Skipped unless asked for:
 *
 *     ./gradlew testDebugUnitTest --tests '*EffectsMeasurement*' \
 *         -Dsomnus.measure=true --info
 */
class EffectsMeasurementTest {

    private val rate = 48_000
    private val format = AudioProcessor.AudioFormat(rate, 2, C.ENCODING_PCM_16BIT)

    @Test
    fun `measure the effects`() {
        assumeTrue(System.getenv("SOMNUS_MEASURE") != null)

        report("REVERB: decay, level and colour") { reverbReport() }
        report("REVERB: how long a change takes to arrive") { reverbGlideReport() }
        report("MUFFLE: where the corner sits") { muffleReport() }
        report("STEREO WIDTH: how far the ears are pulled together") { widthReport() }
        report("DISTANCE: the three parts together") { distanceReport() }
    }

    // ---------------------------------------------------------------- reverb

    private fun reverbReport(): String = buildString {
        appendLine("amount   RT60     mix level   reflections   tail colour")
        for (amount in AMOUNTS) {
            val tail = impulseResponse(amount)
            val rt60 = rt60Seconds(tail)
            val level = steadyLevelChangeDb(amount)
            val wet = wetLevelDb(amount)
            val tilt = tailTiltDb(tail)
            appendLine(
                "%-8.2f %-8s %-11s %-13s %s".format(
                    amount,
                    if (rt60 > 0) "%.2f s".format(rt60) else "-",
                    "%+.2f dB".format(level),
                    if (wet <= -119f) "-" else "%+.1f dB".format(wet),
                    "%+.1f dB".format(tilt),
                ),
            )
        }
        appendLine()
        appendLine("RT60 is how long the reflections take to fall 60 dB.")
        appendLine("mix level is the whole output against the same signal dry:")
        appendLine("  near 0 means the control adds a room without changing loudness.")
        appendLine("reflections is the wet signal alone, against the dry:")
        appendLine("  this is what you are actually being given when you ask for a room.")
        appendLine("tail colour is the decay's high/low balance against the dry signal's,")
        appendLine("  so 0 is the same colour as the source and negative is darker.")
    }

    /** The reverb's own output for a single click, with the dry part removed. */
    private fun impulseResponse(amount: Float, seconds: Float = 12f): FloatArray {
        val p = ReverbProcessor().apply { configure(format) }
        p.setAmount(amount)
        p.flush() // lands on the target rather than gliding to it
        val frames = (rate * seconds).toInt()
        val input = ShortArray(frames * 2)
        input[0] = Short.MAX_VALUE
        input[1] = Short.MAX_VALUE
        val out = p.pushBlocks(input)
        // Drop the dry click so only the reflections are measured.
        val tail = FloatArray(frames)
        for (f in 1 until frames) tail[f] = (out[f * 2] + out[f * 2 + 1]) / 2f
        return tail
    }

    /**
     * Seconds for the energy to fall 60 dB, from the Schroeder backwards
     * integral, which is steadier than reading the envelope directly.
     */
    private fun rt60Seconds(tail: FloatArray): Float {
        val energy = DoubleArray(tail.size)
        var sum = 0.0
        for (i in tail.indices.reversed()) {
            sum += tail[i].toDouble() * tail[i]
            energy[i] = sum
        }
        if (energy[0] <= 0.0) return -1f
        val peak = energy[0]
        // -5 dB to -35 dB, extrapolated: the usual way, because the last
        // 25 dB of a tail this quiet is below the noise of 16-bit rounding.
        val from = indexOfDrop(energy, peak, 5.0)
        val to = indexOfDrop(energy, peak, 35.0)
        if (from < 0 || to < 0 || to <= from) return -1f
        return 2f * (to - from).toFloat() / rate
    }

    private fun indexOfDrop(energy: DoubleArray, peak: Double, db: Double): Int {
        val target = peak * Math.pow(10.0, -db / 10.0)
        for (i in energy.indices) if (energy[i] <= target) return i
        return -1
    }

    /** Level of steady noise through the reverb, against the same noise dry. */
    private fun steadyLevelChangeDb(amount: Float): Float {
        val input = noise(rate * 4)
        val p = ReverbProcessor().apply { configure(format) }
        p.setAmount(amount)
        p.flush()
        val out = p.pushBlocks(input)
        // Skip the first second: the tail is still filling.
        val skip = rate * 2
        return db(rms(out, skip) / rms(input, skip))
    }

    /**
     * The decay's high/low balance, against the same measure taken on the
     * source.
     *
     * Not an absolute figure. A single click is spread flat across the
     * spectrum, and there is far more room above 1 kHz than below it, so even
     * an untouched impulse measures strongly high. Only the difference from
     * that says whether the reverb is darkening anything.
     */
    private fun tailTiltDb(tail: FloatArray): Float {
        val from = rate / 20
        val lo = bandEnergy(tail, from, lowPass = true)
        val hi = bandEnergy(tail, from, lowPass = false)
        if (lo <= 0f || hi <= 0f) return 0f
        return db(sqrt(hi / lo)) - dryImpulseTiltDb
    }

    /** The same measure on a bare click, which is the colour of the source. */
    private val dryImpulseTiltDb: Float by lazy {
        val x = FloatArray(rate)
        x[0] = Short.MAX_VALUE.toFloat()
        val lo = bandEnergy(x, 0, lowPass = true)
        val hi = bandEnergy(x, 0, lowPass = false)
        db(sqrt(hi / lo))
    }

    /**
     * The reflections on their own, against the dry signal.
     *
     * The dry path through this processor is a plain scalar, so subtracting
     * the input scaled by that leaves only what the network added. This is
     * the number the control is really selling: how much room you are given.
     */
    private fun wetLevelDb(amount: Float): Float {
        if (amount <= 0f) return -120f
        val input = noise(rate * 4)
        val p = ReverbProcessor().apply { configure(format) }
        p.setAmount(amount)
        p.flush()
        val out = p.pushBlocks(input)
        val dry = 1f - DRY_LOSS * amount
        val wet = ShortArray(out.size)
        for (i in out.indices) {
            wet[i] = (out[i] - input[i] * dry).toInt().coerceIn(-32768, 32767).toShort()
        }
        val skip = rate * 2
        return db(rms(wet, skip) / rms(input, skip))
    }

    /**
     * Energy above or below ~1 kHz, from a one-pole split. Crude, but the
     * question here is only which way the tail leans.
     */
    private fun bandEnergy(x: FloatArray, from: Int, lowPass: Boolean): Float {
        val a = onePoleCoefficient(1_000f)
        var state = 0f
        var energy = 0.0
        for (i in from until x.size) {
            state += a * (x[i] - state)
            val v = if (lowPass) state else x[i] - state
            energy += v.toDouble() * v
        }
        return energy.toFloat()
    }

    private fun onePoleCoefficient(hz: Float): Float =
        1f - Math.exp(-2.0 * Math.PI * hz / rate).toFloat()

    /** How long the room takes to arrive after the slider moves. */
    private fun reverbGlideReport(): String = buildString {
        val p = ReverbProcessor().apply { configure(format) }
        p.setAmount(0f)
        p.flush()
        // Steady noise, then ask for the largest room and watch it come up.
        p.setAmount(1f)
        val seconds = 20
        val input = noise(rate * seconds)
        val out = p.pushBlocks(input)

        val settled = steadyLevelChangeDb(1f)
        appendLine("asking for the largest room from nothing, with sound playing:")
        appendLine()
        appendLine("after    level vs settled")
        var reached = -1f
        for (mark in intArrayOf(1, 2, 4, 8, 12, 16, 20)) {
            val from = rate * (mark - 1)
            val to = rate * mark
            val window = db(rms(out, from, to) / rms(input, from, to)) - settled
            appendLine("%-8s %+.2f dB".format("${mark}s", window))
            if (reached < 0 && abs(window) < 0.25f) reached = mark.toFloat()
        }
        appendLine()
        appendLine(
            if (reached > 0) {
                "within a quarter of a dB of settled after about ${reached.toInt()} s."
            } else {
                "still not settled after $seconds s."
            },
        )
    }

    // ------------------------------------------------------------- the rest

    private fun muffleReport(): String = buildString {
        appendLine("amount   corner (-3 dB)")
        for (amount in AMOUNTS) {
            val hz = cornerHz { p -> p.setAmount(amount) }
            appendLine("%-8.2f %s".format(amount, if (hz > 0) "%,.0f Hz".format(hz) else "-"))
        }
        appendLine()
        appendLine("For reference: a closed car is roughly 1-2 kHz, a wall about 500 Hz.")
    }

    /** Sweep sine levels through a muffle to find where it is 3 dB down. */
    private fun cornerHz(setAmount: (MuffleProcessor) -> Unit): Float {
        var last = -1f
        for (hz in FREQS) {
            val p = MuffleProcessor()
            p.configure(format)
            setAmount(p)
            p.flush()
            val input = sine(hz, rate)
            val out = p.pushBlocks(input)
            val skip = rate / 4
            val drop = db(rms(out, skip) / rms(input, skip))
            if (drop <= -3f) return if (last < 0) hz.toFloat() else last
            last = hz.toFloat()
        }
        return -1f
    }

    private fun widthReport(): String = buildString {
        appendLine("narrowing   L/R correlation   side level")
        for (amount in AMOUNTS) {
            val p = StereoWidthProcessor().apply { configure(format) }
            p.setNarrowing(amount)
            p.flush()
            val input = wideStereoNoise(rate * 2)
            val out = p.pushBlocks(input)
            appendLine(
                "%-11.2f %-17.3f %s".format(
                    amount,
                    correlation(out),
                    "%+.2f dB".format(sideLevelDb(out) - sideLevelDb(input)),
                ),
            )
        }
        appendLine()
        appendLine("correlation 0 is fully wide, 1 is mono.")
        appendLine("side level is the difference between the ears; -inf is mono.")
    }

    private fun distanceReport(): String = buildString {
        appendLine("Distance moves three things at once. What the slider asks for:")
        appendLine()
        appendLine("distance   level        enclosure fed to the muffle")
        for (amount in AMOUNTS) {
            val e = Effects(distance = amount)
            appendLine(
                "%-10.2f %-12s %.2f".format(
                    amount,
                    "%+.2f dB".format(db(e.distanceGain)),
                    e.distanceEnclosure,
                ),
            )
        }
        appendLine()
        appendLine("plus the stereo narrowing the same slider drives, above.")
    }

    // ------------------------------------------------------------- plumbing

    /** Drive a processor the way the sink does: in blocks, not one big push. */
    private fun AudioProcessor.pushBlocks(frames: ShortArray, block: Int = 2048): ShortArray {
        val out = ShortArray(frames.size)
        var written = 0
        var i = 0
        while (i < frames.size) {
            val n = minOf(block * 2, frames.size - i)
            val input = ByteBuffer.allocateDirect(n * 2).order(ByteOrder.nativeOrder())
            input.asShortBuffer().put(frames, i, n)
            input.limit(n * 2)
            queueInput(input)
            val produced = getOutput()
            val shorts = produced.remaining() / 2
            if (shorts > 0) {
                val tmp = ShortArray(shorts)
                produced.order(ByteOrder.nativeOrder()).asShortBuffer().get(tmp)
                val room = minOf(shorts, out.size - written)
                System.arraycopy(tmp, 0, out, written, room)
                written += room
            }
            i += n
        }
        return out
    }

    private fun noise(frames: Int, seed: Int = 7): ShortArray {
        val rng = Random(seed)
        return ShortArray(frames * 2) { rng.nextInt(-9_000, 9_000).toShort() }
    }

    /** Independent noise in each ear, so narrowing has something to narrow. */
    private fun wideStereoNoise(frames: Int): ShortArray {
        val l = Random(11)
        val r = Random(29)
        return ShortArray(frames * 2) { i ->
            if (i % 2 == 0) l.nextInt(-9_000, 9_000).toShort()
            else r.nextInt(-9_000, 9_000).toShort()
        }
    }

    private fun sine(hz: Int, frames: Int): ShortArray {
        val out = ShortArray(frames * 2)
        for (f in 0 until frames) {
            val v = (cos(2.0 * Math.PI * hz * f / rate) * 9_000).toInt().toShort()
            out[f * 2] = v
            out[f * 2 + 1] = v
        }
        return out
    }

    private fun rms(x: ShortArray, from: Int = 0, to: Int = x.size / 2): Float {
        var sum = 0.0
        var n = 0
        for (f in from until minOf(to, x.size / 2)) {
            sum += x[f * 2].toDouble() * x[f * 2]
            sum += x[f * 2 + 1].toDouble() * x[f * 2 + 1]
            n += 2
        }
        return if (n == 0) 0f else sqrt(sum / n).toFloat()
    }

    private fun correlation(x: ShortArray): Float {
        var ll = 0.0
        var rr = 0.0
        var lr = 0.0
        for (f in 0 until x.size / 2) {
            val l = x[f * 2].toDouble()
            val r = x[f * 2 + 1].toDouble()
            ll += l * l
            rr += r * r
            lr += l * r
        }
        val d = sqrt(ll * rr)
        return if (d == 0.0) 1f else (lr / d).toFloat()
    }

    private fun sideLevelDb(x: ShortArray): Float {
        var sum = 0.0
        for (f in 0 until x.size / 2) {
            val side = (x[f * 2] - x[f * 2 + 1]) / 2.0
            sum += side * side
        }
        val v = sqrt(sum / (x.size / 2))
        return if (v <= 0.0) -120f else db(v.toFloat())
    }

    private fun db(ratio: Float): Float =
        if (ratio <= 0f) -120f else (20.0 * log10(ratio.toDouble())).toFloat()

    private fun report(title: String, body: () -> String) {
        println()
        println("=".repeat(68))
        println(title)
        println("=".repeat(68))
        println(body())
    }

    private companion object {
        /** Mirrors ReverbProcessor.DRY_LOSS, which is private to it. */
        const val DRY_LOSS = 0.03f

        val AMOUNTS = floatArrayOf(0f, 0.25f, 0.5f, 0.75f, 1f)
        val FREQS = intArrayOf(
            125, 180, 250, 350, 500, 700, 1_000, 1_400, 2_000,
            2_800, 4_000, 5_600, 8_000, 11_000, 15_000,
        )
    }
}

/**
 * Candidate rooms, rendered from the real recordings for listening to.
 *
 * The half of the beta criterion that does need ears. [EffectsMeasurementTest]
 * says the reflections currently sit 22 dB under the dry signal; whether that
 * is too quiet, and what is right instead, is not something a number settles.
 *
 * The reverb's wet path is linear in its input gain, and its dry path is a
 * plain scalar, so the wet signal can be lifted out of one render and mixed
 * back at any level. Each candidate here is therefore exactly what the
 * processor would produce with a different gain constant, not an imitation of
 * it, and every candidate is level-matched so the choice is about the room
 * rather than about which clip is louder.
 *
 *     SOMNUS_RENDER=/path/to/dir ./gradlew testDebugUnitTest \
 *         --tests '*RoomCandidateRender*'
 *
 * The directory must already hold src-<name>.wav: 16-bit stereo 48 kHz.
 */
class RoomCandidateRenderTest {

    private val rate = 48_000
    private val format = AudioProcessor.AudioFormat(rate, 2, C.ENCODING_PCM_16BIT)

    @Test
    fun `render candidate rooms`() {
        val dir = System.getenv("SOMNUS_RENDER") ?: return
        val folder = java.io.File(dir)
        assumeTrue(folder.isDirectory)

        val sources = folder.listFiles { f -> f.name.startsWith("src-") && f.extension == "wav" }
            ?.sortedBy { it.name }
            .orEmpty()
        assumeTrue(sources.isNotEmpty())

        for (source in sources) {
            val name = source.nameWithoutExtension.removePrefix("src-")
            val input = readWav(source)
            val wet = wetComponent(input)

            println()
            println("$name: rendering ${CANDIDATES.size + 1} clips")
            println("  dry reference and ${CANDIDATES.size} rooms")

            // One scale for every clip of this sound, so a candidate cannot
            // win by being louder. Chosen to leave the loudest one unclipped.
            val scale = CANDIDATES.minOf { candidate ->
                val mixed = mix(input, wet, candidate)
                val peak = mixed.maxOf { abs(it.toInt()) }
                if (peak <= 0) 1f else minOf(1f, 32_000f / peak)
            }

            write(folder, "$name-0-dry", scaleBy(input, scale))
            CANDIDATES.forEachIndexed { i, candidate ->
                val label = "%s-%d-room-%ddB".format(name, i + 1, -candidate.wetDb.toInt())
                write(folder, label, scaleBy(mix(input, wet, candidate), scale))
                println("  %-28s reflections %+.0f dB".format(label, candidate.wetDb))
            }
        }
    }

    /**
     * The reflections alone, at the level the shipped constants give them.
     *
     * out = in * dry + reflections * wet, and dry is known, so what is left
     * after subtracting the dry path is the wet signal as the network made it.
     */
    private fun wetComponent(input: ShortArray): FloatArray {
        val p = ReverbProcessor().apply { configure(format) }
        p.setAmount(1f)
        p.flush()
        val out = p.pushBlocks(input)
        val dry = 1f - DRY_LOSS
        return FloatArray(input.size) { i -> out[i] - input[i] * dry }
    }

    /** Dry and wet together, with the dry trimmed to hold the level steady. */
    private fun mix(input: ShortArray, wet: FloatArray, candidate: Candidate): ShortArray {
        val wetGain = candidate.gain / CURRENT_WET
        // Uncorrelated signals add in power, so this keeps the sum at unity.
        val dry = sqrt((1f - candidate.gain * candidate.gain).coerceAtLeast(0f))
        return ShortArray(input.size) { i ->
            (input[i] * dry + wet[i] * wetGain)
                .coerceIn(-32768f, 32767f).toInt().toShort()
        }
    }

    private fun scaleBy(x: ShortArray, scale: Float): ShortArray =
        if (scale >= 1f) x else ShortArray(x.size) { (x[it] * scale).toInt().toShort() }

    private fun AudioProcessor.pushBlocks(frames: ShortArray, block: Int = 2048): ShortArray {
        val out = ShortArray(frames.size)
        var written = 0
        var i = 0
        while (i < frames.size) {
            val n = minOf(block * 2, frames.size - i)
            val buf = ByteBuffer.allocateDirect(n * 2).order(ByteOrder.nativeOrder())
            buf.asShortBuffer().put(frames, i, n)
            buf.limit(n * 2)
            queueInput(buf)
            val produced = getOutput()
            val shorts = produced.remaining() / 2
            if (shorts > 0) {
                val tmp = ShortArray(shorts)
                produced.order(ByteOrder.nativeOrder()).asShortBuffer().get(tmp)
                val room = minOf(shorts, out.size - written)
                System.arraycopy(tmp, 0, out, written, room)
                written += room
            }
            i += n
        }
        return out
    }

    private fun readWav(file: java.io.File): ShortArray {
        val bytes = file.readBytes()
        // Walk the chunks rather than assuming a 44-byte header, which is
        // only true of the simplest writers.
        var pos = 12
        while (pos + 8 <= bytes.size) {
            val id = String(bytes, pos, 4, Charsets.US_ASCII)
            val size = ByteBuffer.wrap(bytes, pos + 4, 4).order(ByteOrder.LITTLE_ENDIAN).int
            if (id == "data") {
                val out = ShortArray(size / 2)
                ByteBuffer.wrap(bytes, pos + 8, size).order(ByteOrder.LITTLE_ENDIAN)
                    .asShortBuffer().get(out)
                return out
            }
            pos += 8 + size + (size and 1)
        }
        error("no data chunk in ${file.name}")
    }

    private fun write(dir: java.io.File, name: String, samples: ShortArray) {
        val data = samples.size * 2
        val b = ByteBuffer.allocate(44 + data).order(ByteOrder.LITTLE_ENDIAN)
        b.put("RIFF".toByteArray()); b.putInt(36 + data); b.put("WAVE".toByteArray())
        b.put("fmt ".toByteArray()); b.putInt(16); b.putShort(1); b.putShort(2)
        b.putInt(rate); b.putInt(rate * 4); b.putShort(4); b.putShort(16)
        b.put("data".toByteArray()); b.putInt(data)
        for (s in samples) b.putShort(s)
        java.io.File(dir, "$name.wav").writeBytes(b.array())
    }

    /** One room to listen to, named by how loud its reflections are. */
    private data class Candidate(val wetDb: Float) {
        val gain: Float get() = Math.pow(10.0, wetDb / 20.0).toFloat()
    }

    private companion object {
        const val DRY_LOSS = 0.25f

        /** What the shipped constants actually deliver, measured. */
        const val CURRENT_WET = 0.082f

        val CANDIDATES = listOf(
            Candidate(-21.7f), // what is in the app today
            Candidate(-16f),
            Candidate(-12f),
            Candidate(-9f),
        )
    }
}
