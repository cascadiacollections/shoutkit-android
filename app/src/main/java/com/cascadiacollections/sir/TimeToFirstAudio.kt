package com.cascadiacollections.sir

import com.cascadiacollections.sir.okhttp.streaming.ConnectionWarmth
import com.cascadiacollections.sir.okhttp.streaming.NetworkCost
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Where a play request came from, for time-to-first-audio. */
enum class PlayTrigger(val label: String) {
    /** The app's own UI: play button, a station tapped in a list. */
    APP("app"),

    /** The media notification or lock-screen controls. */
    NOTIFICATION("notification"),

    /** Android Auto or Automotive. */
    AUTO("auto"),

    /** Any other media controller: Bluetooth or wired buttons, Wear, another app. */
    MEDIA_SESSION("media_session"),

    WIDGET("widget"),
    TILE("tile"),
    SHORTCUT("shortcut"),

    /** A `sir://play` automation link. */
    DEEP_LINK("deep_link"),

    /** Assistant ("play … on Shoutkit"). */
    VOICE("voice"),

    OTHER("other");

    companion object {
        fun fromLabel(label: String?): PlayTrigger? = entries.firstOrNull { it.label == label }
    }
}

/**
 * Measures time to first audio: from a play request to the moment audio output starts advancing
 * (Media3's `AnalyticsListener.onAudioPositionAdvancing`, the audio counterpart of a first
 * rendered frame). Each sample says where the request came from, what the network cost, and
 * whether the stream's host connection was already warm, so a warm-up's effect shows.
 *
 * Main-thread only, like the player callbacks that drive it. [nowMs] is a monotonic clock.
 *
 * - A request while one is pending keeps the first: the listener has been waiting since then,
 *   even if they picked another station meanwhile.
 * - A pause or stop before audio abandons the measurement, and so does a wait longer than
 *   [maxWaitMs] (a failed stream retrying for minutes is not a start-up time).
 * - An entry point that knows its origin ([noteTrigger]) labels the next request within
 *   [triggerTtlMs]; otherwise the request's own fallback applies.
 */
class TimeToFirstAudio(
    private val nowMs: () -> Long,
    private val maxWaitMs: Long = MAX_WAIT_MS,
    private val triggerTtlMs: Long = TRIGGER_TTL_MS
) {
    /** One measurement. Carries no URL, host or station: only bucketable values. */
    data class Sample(
        val millis: Long,
        val trigger: PlayTrigger,
        val network: NetworkCost,
        val warmth: ConnectionWarmth
    ) {
        val bucket: String get() = bucketOf(millis)

        /** The debug log line, `key=value` pairs. */
        fun logLine(): String = "ttfa ms=$millis bucket=$bucket trigger=${trigger.label} " +
            "network=${network.name.lowercase()} connection=${warmth.name.lowercase()}"
    }

    private data class Pending(val startMs: Long, val trigger: PlayTrigger, val network: NetworkCost)

    private var pending: Pending? = null
    private var noted: Pair<PlayTrigger, Long>? = null

    /** Whether a request is waiting for audio. */
    val isPending: Boolean get() = pending != null

    /** An entry point announces where the play request it is about to make comes from. */
    fun noteTrigger(trigger: PlayTrigger) {
        noted = trigger to nowMs()
    }

    /**
     * A play request: starts measuring, unless a request is already waiting.
     *
     * @param fallback The origin to record when no entry point announced one.
     * @param network What the active network costs right now.
     */
    fun onPlayRequested(fallback: PlayTrigger, network: NetworkCost) {
        val now = nowMs()
        val announced = noted?.takeIf { now - it.second <= triggerTtlMs }?.first
        noted = null
        if (pending != null) return
        pending = Pending(now, announced ?: fallback, network)
    }

    /** Paused or stopped before any audio. */
    fun onAbandoned() {
        pending = null
    }

    /**
     * Audio started. Returns the sample, or null if nothing was waiting (a resume that was not
     * measured) or the wait ran past [maxWaitMs].
     *
     * @param warmthSince Whether the stream's connection, made at or after the given start time,
     * reused a warm one.
     */
    fun onAudioStarted(warmthSince: (startMs: Long) -> ConnectionWarmth): Sample? {
        val request = pending ?: return null
        pending = null
        val millis = nowMs() - request.startMs
        return Sample(millis, request.trigger, request.network, warmthSince(request.startMs))
            .takeIf { millis <= maxWaitMs }
    }

    companion object {
        const val MAX_WAIT_MS = 60_000L
        const val TRIGGER_TTL_MS = 10_000L

        /** Upper bounds of the buckets, in milliseconds; anything slower is the last bucket. */
        private val BUCKET_BOUNDS_MS = longArrayOf(250, 500, 1_000, 2_000, 4_000, 8_000)

        /** "<250ms", "250-500ms", …, "4000-8000ms", ">=8000ms". */
        fun bucketOf(millis: Long): String {
            val upper = BUCKET_BOUNDS_MS.indexOfFirst { millis < it }
            return when (upper) {
                -1 -> ">=${BUCKET_BOUNDS_MS.last()}ms"
                0 -> "<${BUCKET_BOUNDS_MS[0]}ms"
                else -> "${BUCKET_BOUNDS_MS[upper - 1]}-${BUCKET_BOUNDS_MS[upper]}ms"
            }
        }

        private val latest = MutableStateFlow<Sample?>(null)

        /** The latest sample in this process, for the debug section of Settings. */
        val last: StateFlow<Sample?> = latest.asStateFlow()

        internal fun publish(sample: Sample) {
            latest.value = sample
        }
    }
}
