package com.cascadiacollections.sir.core.playback

import android.os.SystemClock

/**
 * The single budget for every automatic reconnect, shared by every way a stream can drop:
 * a player error, a live stream that ends, and a stall.
 *
 * Mirrors ShoutKit's `PlaybackController+Recovery`: up to [MAX_RECONNECTS] reconnects at
 * 2 s, 4 s and 8 s, then the failed state with Retry. Media3's own load-error retries are
 * set to [LOAD_RETRIES_PER_CONNECTION] (none) so they cannot stack underneath — previously
 * each of our reconnects wrapped the player's own retries and the totals multiplied (B4 in
 * `docs/audioplayer-dependency-synergies.md`). One layer owns recovery, the UI can say
 * "Reconnecting…" for every attempt, and the worst case is stated here rather than emergent.
 */
object ReconnectBudget {
    /** Automatic reconnects after the first connection attempt fails or drops. */
    const val MAX_RECONNECTS: Int = 3

    /** Retries Media3 makes inside one connection attempt before surfacing the error. */
    const val LOAD_RETRIES_PER_CONNECTION: Int = 0

    /** Connection attempts one drop can cost, end to end: the first one plus every reconnect. */
    const val MAX_CONNECTION_ATTEMPTS: Int = (LOAD_RETRIES_PER_CONNECTION + 1) * (MAX_RECONNECTS + 1)

    /**
     * How long a live stream must have been ready before its server closing it counts as a new
     * drop with a fresh budget. A station that hangs up a few seconds after every rejoin (a
     * listener limit, a short "unavailable" clip, a broken mount) would otherwise be rejoined
     * forever, since each rejoin reaches ready before it ends. Thirty seconds, like the stall
     * ceiling: a server rotating connections does so after minutes or hours.
     */
    const val STABLE_PLAYBACK_MS: Long = 30_000L
}

/** What the playback service should do about a stream that just failed. */
sealed interface RecoveryDecision {
    /**
     * Nobody asked for audio — a cold-start prepare while paused, or a pause that raced the
     * failure. Nothing is reported and nothing is retried; the failure surfaces only if the
     * listener presses play, which starts a fresh attempt.
     */
    data object Ignore : RecoveryDecision

    /** Reconnect after [delayMs], showing "Reconnecting…" (and the last track) meanwhile. */
    data class Reconnect(val delayMs: Long) : RecoveryDecision

    /** Give up and show [failure] with Retry. */
    data class Fail(val failure: StreamFailure) : RecoveryDecision
}

/**
 * Turns a [StreamFailure] into a [RecoveryDecision], spending [backoff]'s budget.
 *
 * Pure policy: the caller schedules the reconnect, publishes the failure, calls [onReady]
 * once the stream is ready again, [onLiveEnd] when a live stream ends, and [onRecovered] when
 * the listener starts afresh.
 *
 * [clock] is monotonic milliseconds (`elapsedRealtime` in the service).
 */
class StreamRecovery(
    private val backoff: RetryBackoff = RetryBackoff(),
    private val clock: () -> Long = SystemClock::elapsedRealtime
) {

    // When the stream last became ready, and the reconnects it had spent until then; see onLiveEnd.
    private var readyAtMs: Long? = null
    private var attemptsBeforeReady = 0

    /** "attempt 2/3" for logs. */
    val attemptLabel: String get() = backoff.attemptLabel

    /**
     * Evaluates a [failure] against [playbackWanted] and the remaining [backoff] budget to
     * produce the next [RecoveryDecision].
     */
    fun onFailure(failure: StreamFailure, playbackWanted: Boolean): RecoveryDecision {
        readyAtMs = null
        if (!playbackWanted) {
            // A later play is a new request with the whole budget ahead of it.
            backoff.reset()
            return RecoveryDecision.Ignore
        }
        if (!failure.isRetryable) {
            backoff.reset()
            return RecoveryDecision.Fail(failure)
        }
        val delayMs = backoff.nextDelayMs()
        if (delayMs == null) {
            // Spent. The listener's Retry starts over with the full budget.
            backoff.reset()
            return RecoveryDecision.Fail(failure)
        }
        return RecoveryDecision.Reconnect(delayMs)
    }

    /**
     * The stream is ready again: the next drop starts from 2 s with the whole budget, unless it
     * is a live end that comes too soon ([onLiveEnd]).
     *
     * Only the first ready after a drop is recorded. The player reports ready again after every
     * rebuffer and time-shift seek, and by then the budget has already been reset, so recording
     * those would forget the reconnects this connection cost and restart the stable-playback
     * clock: a station that rebuffers once before hanging up would be rejoined forever.
     */
    fun onReady() {
        if (readyAtMs == null) {
            readyAtMs = clock()
            attemptsBeforeReady = backoff.attempt
        }
        backoff.reset()
    }

    /**
     * A live stream ended (its server closed the connection). Call before [onFailure]. If it
     * had been ready for less than [ReconnectBudget.STABLE_PLAYBACK_MS], the budget [onReady]
     * gave back is taken back: a station that hangs up right after every rejoin spends one
     * budget and then gives up, rather than being rejoined forever.
     */
    fun onLiveEnd() {
        val readyAt = readyAtMs ?: return
        readyAtMs = null
        if (clock() - readyAt < ReconnectBudget.STABLE_PLAYBACK_MS) {
            backoff.reset()
            repeat(attemptsBeforeReady) { backoff.nextDelayMs() }
        }
    }

    /** The listener starts afresh (a new station, or Stop): the next drop starts from 2 s. */
    fun onRecovered() {
        readyAtMs = null
        backoff.reset()
    }
}
