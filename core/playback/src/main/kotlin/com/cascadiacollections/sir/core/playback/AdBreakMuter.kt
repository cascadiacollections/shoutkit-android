package com.cascadiacollections.sir.core.playback

/**
 * Pure, clock-injected policy controlling whether playback audio is muted for an announced
 * ad break.
 *
 * A safety ceiling ([maxMuteDurationMs]) guarantees a missed end cue can never leave a stream
 * permanently muted.
 */
class AdBreakMuter(private val clock: () -> Long, private val maxMuteDurationMs: Long = DEFAULT_MAX_MUTE_MS) {
    init {
        require(maxMuteDurationMs > 0L) { "maxMuteDurationMs must be positive" }
    }

    /** Whether ad-break muting is currently enabled by the listener. */
    var enabled: Boolean = false
        private set

    private var mutedAtMs: Long? = null

    /** Whether playback should currently be silenced because of an active ad break. */
    val isMuted: Boolean get() = mutedAtMs != null

    /**
     * Enables or disables ad-break muting. Disabling while muted immediately unmutes.
     *
     * @return true when [isMuted] changed.
     */
    fun setEnabled(enabled: Boolean): Boolean {
        this.enabled = enabled
        if (!enabled && mutedAtMs != null) {
            mutedAtMs = null
            return true
        }
        return false
    }

    /**
     * Applies an incoming metadata [signal] and whether a new real track was resolved.
     *
     * @return true when [isMuted] changed.
     */
    fun onMetadata(signal: AdBreakSignal, hasNewResolvedTrack: Boolean): Boolean {
        if (!enabled) return false
        return when (signal) {
            AdBreakSignal.START -> {
                val newlyMuted = mutedAtMs == null
                mutedAtMs = clock()
                newlyMuted
            }

            AdBreakSignal.END -> unmute()

            AdBreakSignal.NONE -> if (hasNewResolvedTrack) unmute() else false
        }
    }

    /**
     * Checks whether the safety mute ceiling has elapsed and unmutes if so.
     *
     * @return true when [isMuted] changed from true to false.
     */
    fun onSafetyTimeoutCheck(): Boolean {
        val started = mutedAtMs ?: return false
        return if (clock() - started >= maxMuteDurationMs) {
            mutedAtMs = null
            true
        } else {
            false
        }
    }

    /**
     * Remaining milliseconds until the safety ceiling unmutes playback, or `null` if not muted.
     */
    fun remainingSafetyMs(): Long? {
        val started = mutedAtMs ?: return null
        return (maxMuteDurationMs - (clock() - started)).coerceAtLeast(0L)
    }

    /**
     * Clears any active mute state (for example on station switch or stop).
     *
     * @return true when [isMuted] changed from true to false.
     */
    fun reset(): Boolean = unmute()

    private fun unmute(): Boolean {
        if (mutedAtMs == null) return false
        mutedAtMs = null
        return true
    }

    companion object {
        /** Three-minute safety ceiling so a missed end cue cannot silence playback indefinitely. */
        const val DEFAULT_MAX_MUTE_MS: Long = 3 * 60 * 1_000L
    }
}
