package com.cascadiacollections.android.audiolevels

import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isLessThanOrEqualTo
import kotlin.math.abs
import org.junit.Test

class PeakHoldTest {
    private val ms = 1_000_000L

    private fun one(level: Float) = AudioLevels(floatArrayOf(level))

    @Test
    fun `cap jumps, holds for 600 ms, then falls at 0_9 per second`() {
        var hold = PeakHold(1).update(one(0.8f), nowNanos = 0)
        assertThat(hold[0]).isEqualTo(0.8f)

        hold = hold.update(one(0.2f), nowNanos = 500 * ms)
        assertThat(hold[0]).isEqualTo(0.8f)

        hold = hold.update(one(0.2f), nowNanos = 700 * ms)
        // Only the 100 ms after the hold expired count toward the fall.
        assertThat(abs(hold[0] - (0.8f - 0.9f * 0.1f))).isLessThanOrEqualTo(1e-5f)

        hold = hold.update(one(0.2f), nowNanos = 1_700 * ms)
        // A level catches a falling cap.
        assertThat(hold[0]).isEqualTo(0.2f)
    }

    @Test
    fun `cap decay after hold expiry is independent of frame cadence`() {
        val hold = PeakHold(1).update(one(0.8f), nowNanos = 0)
        val quiet = one(0.2f)
        val sparse = hold.update(quiet, nowNanos = 700 * ms)
        val frequent = hold.update(quiet, nowNanos = 550 * ms)
            .update(quiet, nowNanos = 650 * ms)
            .update(quiet, nowNanos = 700 * ms)

        assertThat(abs(sparse[0] - 0.71f)).isLessThanOrEqualTo(1e-5f)
        assertThat(abs(frequent[0] - sparse[0])).isLessThanOrEqualTo(1e-5f)
    }

    @Test
    fun `a louder level re-arms the hold`() {
        var hold = PeakHold(1).update(one(0.5f), nowNanos = 0)
        hold = hold.update(one(0.6f), nowNanos = 590 * ms)
        hold = hold.update(one(0.1f), nowNanos = 1_000 * ms)
        assertThat(hold[0]).isEqualTo(0.6f)
    }

    @Test
    fun `a silent frame rests the caps and a band count change starts over`() {
        val hold = PeakHold(2).update(AudioLevels(floatArrayOf(0.9f, 0.4f)), nowNanos = 0)
        assertThat(hold.update(AudioLevels.silent(2), nowNanos = ms).peaks).isEqualTo(listOf(0f, 0f))
        assertThat(hold.update(AudioLevels(floatArrayOf(0.1f, 0.1f, 0.1f)), nowNanos = ms).peaks)
            .isEqualTo(listOf(0.1f, 0.1f, 0.1f))
    }

    @Test
    fun `a backward timestamp while falling does not raise the cap`() {
        val falling = PeakHold(1)
            .update(one(0.8f), nowNanos = 0)
            .update(one(0.2f), nowNanos = 700 * ms)
        val regressed = falling.update(one(0.2f), nowNanos = 0)
        assertThat(regressed[0]).isEqualTo(falling[0])

        // The next normal frame at 800 ms must fall for 100 ms (700 -> 800), not 800 ms (0 -> 800).
        val resumed = regressed.update(one(0.2f), nowNanos = 800 * ms)
        assertThat(abs(resumed[0] - (falling[0] - PeakHold.FALL_RATE * 0.1f))).isLessThanOrEqualTo(1e-5f)
    }

    @Test
    fun `a peak armed on a backward timestamp still holds for the full hold window`() {
        val atFiveSeconds = PeakHold(1).update(one(0.5f), nowNanos = 5_000 * ms)
        val regressedPeak = atFiveSeconds.update(one(0.8f), nowNanos = 0)
        assertThat(regressedPeak[0]).isEqualTo(0.8f)

        val next = regressedPeak.update(one(0.2f), nowNanos = 5_100 * ms)
        assertThat(next[0]).isEqualTo(0.8f)
    }
}
