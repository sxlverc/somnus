package dev.somnus.app.audio

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import java.nio.ByteBuffer
import java.nio.ByteOrder

const val NOISE_SCHEME = "somnus-noise"

internal const val SAMPLE_RATE_HZ = 48_000
internal const val CHANNEL_COUNT = 2
internal const val BYTES_PER_SAMPLE = 2
internal const val BYTES_PER_FRAME = CHANNEL_COUNT * BYTES_PER_SAMPLE

fun noiseUri(kind: NoiseKind): Uri =
    Uri.parse("$NOISE_SCHEME://${kind.name.lowercase()}")

// The inverse of noiseUri. Unknown names fall back to brown, as they always
// have, so a stale URI still plays something sensible.
private fun kindFromUri(uri: Uri): NoiseKind =
    NoiseKind.entries.firstOrNull { it.name.lowercase() == uri.authority?.lowercase() }
        ?: NoiseKind.BROWN

/**
 * An endless [DataSource] that synthesises noise on demand, presented to
 * ExoPlayer as a WAV stream.
 *
 * Wrapping the samples in a WAV header means the ordinary extractor and
 * renderer pipeline handles this exactly like a file, so noise layers and
 * recorded layers behave identically everywhere else in the app.
 *
 * 48 kHz is deliberate: it is the native rate of essentially every modern
 * Android device, so nothing has to resample on the way to the speaker.
 */
class NoiseDataSource : BaseDataSource(/* isNetwork = */ false) {

    private var uri: Uri? = null
    private var opened = false

    private var header = ByteArray(0)
    private var headerPos = 0

    private var left: NoiseSource? = null
    private var right: NoiseSource? = null

    /** One stereo frame, drained byte-wise so a short read never splits a sample. */
    private val frame = ByteArray(BYTES_PER_FRAME)
    private var framePos = BYTES_PER_FRAME

    override fun open(dataSpec: DataSpec): Long {
        transferInitializing(dataSpec)

        val kind = kindFromUri(dataSpec.uri)
        // Independent generators per channel: correlated noise collapses to a
        // point between the ears, decorrelated noise sounds wide and calm.
        val seed = System.nanoTime()
        left = noiseSource(kind, seed)
        right = noiseSource(kind, seed.inv() * 31)

        uri = dataSpec.uri
        header = wavHeader()
        // Noise is stationary, so a re-open at any position is as valid as the
        // start. We only need to know whether the header has already been read.
        headerPos = if (dataSpec.position >= header.size) header.size else dataSpec.position.toInt()
        framePos = BYTES_PER_FRAME

        opened = true
        transferStarted(dataSpec)
        // Unbounded: read() never reports end of input.
        return C.LENGTH_UNSET.toLong()
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        var written = 0

        while (written < length && headerPos < header.size) {
            val n = minOf(length - written, header.size - headerPos)
            System.arraycopy(header, headerPos, buffer, offset + written, n)
            headerPos += n
            written += n
        }

        val l = left ?: return written
        val r = right ?: return written
        while (written < length) {
            if (framePos == BYTES_PER_FRAME) {
                putSample(frame, 0, l.next())
                putSample(frame, BYTES_PER_SAMPLE, r.next())
                framePos = 0
            }
            val n = minOf(length - written, BYTES_PER_FRAME - framePos)
            System.arraycopy(frame, framePos, buffer, offset + written, n)
            framePos += n
            written += n
        }

        bytesTransferred(written)
        return written
    }

    override fun getUri(): Uri? = uri

    override fun close() {
        if (opened) {
            opened = false
            transferEnded()
        }
        left = null
        right = null
        uri = null
    }

    private fun putSample(out: ByteArray, at: Int, value: Float) {
        val v = (value * Short.MAX_VALUE).toInt().coerceIn(-32768, 32767)
        out[at] = (v and 0xFF).toByte()
        out[at + 1] = ((v shr 8) and 0xFF).toByte()
    }

    /**
     * A 44-byte canonical WAV header declaring the largest size the format can
     * express (0xFFFFFFFF, about 6.2 hours at this rate). The stream itself
     * never ends; the size only has to be larger than any night.
     */
    private fun wavHeader(): ByteArray {
        val maxSize = -1 // 0xFFFFFFFF read as unsigned
        val bb = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        bb.put("RIFF".toByteArray(Charsets.US_ASCII))
        bb.putInt(maxSize)
        bb.put("WAVE".toByteArray(Charsets.US_ASCII))
        bb.put("fmt ".toByteArray(Charsets.US_ASCII))
        bb.putInt(16)                                       // PCM fmt chunk size
        bb.putShort(1)                                      // format = PCM
        bb.putShort(CHANNEL_COUNT.toShort())
        bb.putInt(SAMPLE_RATE_HZ)
        bb.putInt(SAMPLE_RATE_HZ * BYTES_PER_FRAME)         // byte rate
        bb.putShort(BYTES_PER_FRAME.toShort())              // block align
        bb.putShort((BYTES_PER_SAMPLE * 8).toShort())       // bits per sample
        bb.put("data".toByteArray(Charsets.US_ASCII))
        bb.putInt(maxSize)
        return bb.array()
    }

    class Factory : DataSource.Factory {
        override fun createDataSource(): DataSource = NoiseDataSource()
    }
}
