package com.cascadiacollections.sir.report

import assertk.assertThat
import assertk.assertions.isFalse
import assertk.assertions.isTrue
import org.junit.Test

class ShakeDetectorTest {

    private val detector = ShakeDetector()

    @Test
    fun `resting gravity never triggers`() {
        var triggered = false
        repeat(SAMPLE_COUNT) { index ->
            triggered = detector.onSample(0f, 0f, ShakeDetector.GRAVITY_EARTH, index * SAMPLE_STEP_MS) || triggered
        }
        assertThat(triggered).isFalse()
    }

    @Test
    fun `a gentle tilt never triggers`() {
        var triggered = false
        detector.onSample(0f, 0f, ShakeDetector.GRAVITY_EARTH, 0L)
        for (step in 1..TILT_STEPS) {
            val fraction = step / TILT_STEPS.toFloat()
            val x = ShakeDetector.GRAVITY_EARTH * fraction
            val z = ShakeDetector.GRAVITY_EARTH * (1f - fraction)
            triggered = detector.onSample(x, 0f, z, step * TILT_STEP_MS) || triggered
        }
        assertThat(triggered).isFalse()
    }

    @Test
    fun `a multi-reversal shake triggers`() {
        assertThat(shake(detector, startMs = 0L)).isTrue()
    }

    @Test
    fun `a second shake inside the cooldown is ignored`() {
        assertThat(shake(detector, startMs = 0L)).isTrue()
        assertThat(shake(detector, startMs = ShakeDetector.DEFAULT_COOLDOWN_MS / 2)).isFalse()
    }

    @Test
    fun `a shake after the cooldown triggers again`() {
        assertThat(shake(detector, startMs = 0L)).isTrue()
        assertThat(shake(detector, startMs = ShakeDetector.DEFAULT_COOLDOWN_MS + SHAKE_SPAN_MS)).isTrue()
    }

    @Test
    fun `an old single bump does not count as a reversal for a later two-reversal jostle`() {
        detector.onSample(0f, 0f, ShakeDetector.GRAVITY_EARTH, 0L)
        assertThat(detector.onSample(SHAKE_ACCEL, 0f, ShakeDetector.GRAVITY_EARTH, SHAKE_STEP_MS)).isFalse()

        // Let the high-pass filter settle well past the shake window.
        val later = ShakeDetector.DEFAULT_WINDOW_MS * 10
        repeat(SAMPLE_COUNT) { index ->
            detector.onSample(0f, 0f, ShakeDetector.GRAVITY_EARTH, later + index * SAMPLE_STEP_MS)
        }

        // Only two reversals (-, +, -) inside the window: below requiredReversals (3).
        val jostleStart = later + SAMPLE_COUNT * SAMPLE_STEP_MS
        var triggered = false
        val twoReversals = floatArrayOf(-SHAKE_ACCEL, SHAKE_ACCEL, -SHAKE_ACCEL)
        twoReversals.forEachIndexed { index, x ->
            val time = jostleStart + (index + 1) * SHAKE_STEP_MS
            triggered = detector.onSample(x, 0f, ShakeDetector.GRAVITY_EARTH, time) || triggered
        }
        assertThat(triggered).isFalse()
    }

    @Test
    fun `non-finite samples do not poison gravity filter`() {
        assertThat(detector.onSample(Float.NaN, 0f, ShakeDetector.GRAVITY_EARTH, 0L)).isFalse()
        assertThat(detector.onSample(0f, 0f, ShakeDetector.GRAVITY_EARTH, 20L)).isFalse()
        assertThat(detector.onSample(Float.POSITIVE_INFINITY, 0f, ShakeDetector.GRAVITY_EARTH, 40L)).isFalse()
        assertThat(shake(detector, startMs = 100L)).isTrue()
    }

    @Test
    fun `backward peak timestamps do not rewind window or falsely trigger`() {
        detector.onSample(0f, 0f, ShakeDetector.GRAVITY_EARTH, 1_000L)
        assertThat(detector.onSample(SHAKE_ACCEL, 0f, ShakeDetector.GRAVITY_EARTH, 1_040L)).isFalse()
        assertThat(detector.onSample(-SHAKE_ACCEL, 0f, ShakeDetector.GRAVITY_EARTH, 1_080L)).isFalse()
        assertThat(detector.onSample(SHAKE_ACCEL, 0f, ShakeDetector.GRAVITY_EARTH, 1_120L)).isFalse()

        // Two reversals recorded at 1080 and 1120. An out-of-order backward peak at 700
        // must not rewind lastPeakAtMs or keep stale reversals alive to trigger at 900.
        assertThat(detector.onSample(-SHAKE_ACCEL, 0f, ShakeDetector.GRAVITY_EARTH, 700L)).isFalse()
        assertThat(detector.onSample(SHAKE_ACCEL, 0f, ShakeDetector.GRAVITY_EARTH, 900L)).isFalse()
    }

    private fun shake(detector: ShakeDetector, startMs: Long): Boolean {
        detector.onSample(0f, 0f, ShakeDetector.GRAVITY_EARTH, startMs)
        var triggered = false
        val peaks = floatArrayOf(SHAKE_ACCEL, -SHAKE_ACCEL, SHAKE_ACCEL, -SHAKE_ACCEL)
        peaks.forEachIndexed { index, x ->
            val time = startMs + (index + 1) * SHAKE_STEP_MS
            triggered = detector.onSample(x, 0f, ShakeDetector.GRAVITY_EARTH, time) || triggered
        }
        return triggered
    }

    private companion object {
        const val SAMPLE_COUNT = 40
        const val SAMPLE_STEP_MS = 20L
        const val TILT_STEPS = 30
        const val TILT_STEP_MS = 40L
        const val SHAKE_ACCEL = 32f
        const val SHAKE_STEP_MS = 40L
        const val SHAKE_SPAN_MS = 200L
    }
}
