package com.cascadiacollections.sir.report

import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Detects a deliberate shake from accelerometer samples.
 *
 * Gravity is removed with a high-pass filter. A sample counts as a shake peak when the
 * remaining linear acceleration exceeds [gForceThreshold] g. The detector fires only after
 * [requiredReversals] direction changes on the dominant axis inside [windowMs], then ignores
 * further peaks for [cooldownMs]. Resting gravity and a slow tilt stay below the threshold,
 * so they never count as reversals.
 */
class ShakeDetector(
    private val gForceThreshold: Float = DEFAULT_G_FORCE_THRESHOLD,
    private val windowMs: Long = DEFAULT_WINDOW_MS,
    private val requiredReversals: Int = DEFAULT_REQUIRED_REVERSALS,
    private val cooldownMs: Long = DEFAULT_COOLDOWN_MS,
    private val highPassAlpha: Float = DEFAULT_HIGH_PASS_ALPHA
) {
    private val gravity = FloatArray(AXIS_COUNT)
    private var gravityReady = false
    private var lastPeakSign = 0
    private var lastPeakAtMs = NEVER_TRIGGERED
    private val reversalAtMs = ArrayDeque<Long>()
    private var lastTriggerMs = NEVER_TRIGGERED

    /**
     * Feeds one accelerometer sample in m/s². Returns true when this sample completes a
     * shake that is outside the cooldown.
     */
    fun onSample(x: Float, y: Float, z: Float, timestampMs: Long): Boolean {
        val triggered = when {
            !x.isFinite() || !y.isFinite() || !z.isFinite() -> false

            !gravityReady -> {
                gravity[0] = x
                gravity[1] = y
                gravity[2] = z
                gravityReady = true
                false
            }

            else -> detectShake(x, y, z, timestampMs)
        }
        return triggered
    }

    /** Clears filter, reversal and cooldown state, e.g. when the sensor is unregistered. */
    fun reset() {
        gravity.fill(0f)
        gravityReady = false
        lastPeakSign = 0
        lastPeakAtMs = NEVER_TRIGGERED
        reversalAtMs.clear()
        lastTriggerMs = NEVER_TRIGGERED
    }

    private fun detectShake(x: Float, y: Float, z: Float, timestampMs: Long): Boolean {
        // Subtract the current gravity estimate first so a sudden shake is not absorbed
        // into the filter before the G-force check.
        val linearX = x - gravity[0]
        val linearY = y - gravity[1]
        val linearZ = z - gravity[2]
        gravity[0] = highPassAlpha * gravity[0] + (1f - highPassAlpha) * x
        gravity[1] = highPassAlpha * gravity[1] + (1f - highPassAlpha) * y
        gravity[2] = highPassAlpha * gravity[2] + (1f - highPassAlpha) * z

        val gForce = sqrt(linearX * linearX + linearY * linearY + linearZ * linearZ) / GRAVITY_EARTH
        val triggered = if (gForce < gForceThreshold) {
            false
        } else {
            recordPeak(linearX, linearY, linearZ, timestampMs)
        }
        return triggered
    }

    private fun recordPeak(linearX: Float, linearY: Float, linearZ: Float, timestampMs: Long): Boolean {
        if (lastPeakAtMs != NEVER_TRIGGERED && timestampMs < lastPeakAtMs) return false
        val peakSign = dominantSign(linearX, linearY, linearZ)
        val withinWindow = lastPeakAtMs != NEVER_TRIGGERED && timestampMs - lastPeakAtMs in 0L..windowMs
        if (lastPeakSign != 0 && peakSign != lastPeakSign && withinWindow) {
            reversalAtMs.addLast(timestampMs)
        }
        lastPeakSign = peakSign
        lastPeakAtMs = timestampMs
        dropExpiredReversals(timestampMs)

        val cooledDown = lastTriggerMs == NEVER_TRIGGERED || timestampMs - lastTriggerMs >= cooldownMs
        val triggered = reversalAtMs.size >= requiredReversals && cooledDown
        if (triggered) {
            lastTriggerMs = timestampMs
            reversalAtMs.clear()
            lastPeakSign = 0
            lastPeakAtMs = NEVER_TRIGGERED
        }
        return triggered
    }

    private fun dropExpiredReversals(timestampMs: Long) {
        while (reversalAtMs.isNotEmpty() && timestampMs - reversalAtMs.first() !in 0L..windowMs) {
            reversalAtMs.removeFirst()
        }
    }

    private fun dominantSign(linearX: Float, linearY: Float, linearZ: Float): Int {
        val absX = abs(linearX)
        val absY = abs(linearY)
        val absZ = abs(linearZ)
        val dominant = when {
            absX >= absY && absX >= absZ -> linearX
            absY >= absZ -> linearY
            else -> linearZ
        }
        return if (dominant >= 0f) 1 else -1
    }

    companion object {
        const val DEFAULT_G_FORCE_THRESHOLD = 2.7f
        const val DEFAULT_WINDOW_MS = 500L
        const val DEFAULT_REQUIRED_REVERSALS = 3
        const val DEFAULT_COOLDOWN_MS = 3_000L
        const val DEFAULT_HIGH_PASS_ALPHA = 0.8f
        const val GRAVITY_EARTH = 9.80665f
        private const val AXIS_COUNT = 3
        private const val NEVER_TRIGGERED = Long.MIN_VALUE / 2
    }
}
