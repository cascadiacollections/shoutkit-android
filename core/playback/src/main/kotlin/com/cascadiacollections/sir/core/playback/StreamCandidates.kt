package com.cascadiacollections.sir.core.playback

/**
 * The streams one station resolved to, tried in order until one plays.
 *
 * A playlist usually lists a primary and its mirrors (SomaFM lists five). The browser
 * extension tries each entry on its audio element until one starts; this is the same rule for
 * a player that reports failure asynchronously. While nothing has played yet, a failure moves
 * to the next entry without spending the reconnect budget. After the last entry the list
 * rewinds to the first and [next] returns null: the caller then spends one reconnect on the
 * failure, and that reconnect tries the list again from the top. Once an entry has played,
 * the list stays on it, and later drops go to the reconnect budget alone.
 *
 * Pure bookkeeping; the playback service points the player at [current].
 */
class StreamCandidates(val endpoints: List<StreamEndpoint>) {

    init {
        require(endpoints.isNotEmpty()) { "A station has at least one stream to try" }
    }

    private var index = 0
    private var played = false

    /** The entry the player should be pointed at. */
    val current: StreamEndpoint get() = endpoints[index]

    /** Whether an entry has reached ready, which ends the fallback for this station. */
    val hasPlayed: Boolean get() = played

    /** The current entry is ready: it is the station's stream from now on. */
    fun onReady() {
        played = true
    }

    /**
     * The current entry failed. Returns the next entry to try, or null when there is none:
     * an entry already played, there is only one, or every entry failed, in which case
     * [current] is the first again.
     */
    fun next(): StreamEndpoint? {
        if (played || endpoints.size < 2) return null
        index = (index + 1) % endpoints.size
        return current.takeIf { index != 0 }
    }

    /** Single entry for a URL that needed no playlist. */
    companion object {
        /** Candidates holding only [endpoint]. */
        fun of(endpoint: StreamEndpoint): StreamCandidates = StreamCandidates(listOf(endpoint))
    }
}
