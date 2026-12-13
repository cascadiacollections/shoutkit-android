package com.cascadiacollections.android.audiolevels

import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isNotNull
import assertk.assertions.isNull
import assertk.assertions.isTrue
import assertk.fail
import com.code_intelligence.jazzer.api.FuzzedDataProvider
import com.code_intelligence.jazzer.junit.FuzzTest
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * Fuzzes the level meter with what reaches it from a decoder: arbitrary PCM bytes in either
 * sample format, including the float values no well-behaved encoder produces (NaN, infinity,
 * far outside `-1..1`). Whatever comes in, every level that goes out has to be a real number
 * in `0..1`, because it is drawn as the height of a bar.
 */
class AudioLevelsFuzzTest {

    @FuzzTest
    fun levelsFromPcm(data: FuzzedDataProvider) {
        val encoding = data.pickValue(PcmEncoding.entries)
        val channelCount = data.consumeInt(-1, MAX_CHANNELS)
        val sampleRate = data.pickValue(SAMPLE_RATES)
        val offset = data.consumeInt(0, 3)
        val bytes = data.consumeRemainingAsBytes()
        val pcm = ByteBuffer.wrap(ByteArray(offset) + bytes).order(ByteOrder.BIG_ENDIAN)
        pcm.position(offset)

        val levels = analyzer.levels(pcm, encoding, channelCount, sampleRate)

        assertThat(pcm.position(), "position is left untouched").isEqualTo(offset)
        assertThat(pcm.limit(), "limit is left untouched").isEqualTo(offset + bytes.size)
        val bytesPerFrame = encoding.bytesPerSample * channelCount
        val frameCount = if (channelCount > 0) bytes.size / bytesPerFrame else 0
        if (frameCount == 0 || sampleRate <= 0) {
            assertThat(levels, "no whole frame, or no valid format").isNull()
            return
        }
        assertThat(levels).isNotNull()
        checkNotNull(levels)
        assertDrawable(levels, analyzer.bandCount)

        // The planar entry point documents that it "gives the same result as the interleaved form".
        if (encoding == PcmEncoding.PCM_FLOAT) {
            val samples = ByteBuffer.wrap(bytes).order(ByteOrder.nativeOrder()).asFloatBuffer()
            val channels = List(channelCount) { channel ->
                FloatArray(frameCount) { frame -> samples[frame * channelCount + channel] }
            }
            assertThat(analyzer.levels(channels, sampleRate), "planar form").isEqualTo(levels)
        }

        // The meter built on the analyzer publishes the same kind of frame.
        var published: AudioLevels? = null
        AudioLevelMeter(nanoTime = { 0L }) { published = it }.process(pcm, encoding, channelCount, sampleRate)
        assertDrawable(checkNotNull(published), analyzer.bandCount)
    }

    @FuzzTest
    fun displayChain(data: FuzzedDataProvider) {
        val bandCount = data.consumeInt(1, MAX_BANDS)
        var smoothed = FloatArray(bandCount)
        var gain = AutoGain()
        var peaks = PeakHold(bandCount)
        var now = 0L
        repeat(data.consumeInt(0, MAX_FRAMES)) {
            // Frames as the analyzer publishes them, at whatever pace the audio thread manages.
            val raw = FloatArray(bandCount) { data.consumeProbabilityFloat() }
            now += data.consumeLong(0, MAX_FRAME_GAP_NANOS)

            smoothed = AudioLevelMeter.smooth(smoothed, raw)
            assertDrawable(AudioLevels(smoothed), bandCount)

            val applied = gain.apply(AudioLevels(smoothed), now)
            gain = applied.gain
            assertDrawable(applied.levels, bandCount)
            assertThat(gain.reference >= AutoGain.MINIMUM_REFERENCE && gain.reference <= 1f).isTrue()

            val folded = applied.levels.resampled(data.consumeInt(-1, MAX_BANDS + 1))
            assertDrawable(folded, folded.size)
            assertThat(folded.toList().maxOrNull() ?: 0f, "folding keeps the loudest band")
                .isEqualTo(if (folded.size == 0) 0f else applied.levels.toList().max())

            peaks = peaks.update(applied.levels, now)
            assertThat(peaks.size).isEqualTo(bandCount)
            for (band in 0 until bandCount) {
                assertThat(peaks[band] >= applied.levels[band] && peaks[band] <= 1f, "cap of band $band").isTrue()
            }
        }
    }

    @FuzzTest
    fun fftMatchesDirectTransform(data: FuzzedDataProvider) {
        val size = 1 shl data.consumeInt(1, MAX_FFT_ORDER)
        val real = DoubleArray(size) { data.consumeRegularDouble(-MAX_AMPLITUDE, MAX_AMPLITUDE) }
        val imaginary = DoubleArray(size) { data.consumeRegularDouble(-MAX_AMPLITUDE, MAX_AMPLITUDE) }

        // The definition, term by term: X[k] = sum of x[n] * e^(-2*pi*i*k*n/N).
        val expectedReal = DoubleArray(size)
        val expectedImaginary = DoubleArray(size)
        for (k in 0 until size) {
            for (n in 0 until size) {
                val angle = -2 * PI * k * n / size
                expectedReal[k] += real[n] * cos(angle) - imaginary[n] * sin(angle)
                expectedImaginary[k] += real[n] * sin(angle) + imaginary[n] * cos(angle)
            }
        }

        Fft(size).transform(real, imaginary)

        val tolerance = TOLERANCE * size * MAX_AMPLITUDE
        for (k in 0 until size) {
            assertThat(abs(real[k] - expectedReal[k]) <= tolerance, "real part of bin $k").isTrue()
            assertThat(abs(imaginary[k] - expectedImaginary[k]) <= tolerance, "imaginary part of bin $k").isTrue()
        }
    }

    private fun assertDrawable(levels: AudioLevels, bandCount: Int) {
        assertThat(levels.size).isEqualTo(bandCount)
        // Written so that NaN fails: it is neither >= 0 nor <= 1.
        val outside = (0 until levels.size).firstOrNull { !(levels[it] >= 0f && levels[it] <= 1f) }
        if (outside != null) fail("band $outside is not a level in 0..1: $levels")
    }

    private companion object {
        const val MAX_CHANNELS = 8
        const val MAX_BANDS = 32
        const val MAX_FRAMES = 16
        const val MAX_FRAME_GAP_NANOS = 2_000_000_000L
        const val MAX_FFT_ORDER = 6
        const val MAX_AMPLITUDE = 1e3
        const val TOLERANCE = 1e-9
        val SAMPLE_RATES = listOf(44_100, 48_000, 8_000, 192_000, 1, Int.MAX_VALUE, 0, -1)

        // Reused across inputs like the real one is across buffers, so state left behind by
        // one input (scratch buffers, cached band layout) is part of what gets fuzzed.
        val analyzer = AudioSpectrumAnalyzer()
    }
}
