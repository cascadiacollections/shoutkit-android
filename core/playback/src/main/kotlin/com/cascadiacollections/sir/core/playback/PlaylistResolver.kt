package com.cascadiacollections.sir.core.playback

/** What one playlist request answered with. */
sealed interface PlaylistResponse {
    /** A text body of at most [StreamPlaylists.MAX_BYTES], and the URL it came from after redirects. */
    data class Body(val text: String, val finalUrl: String) : PlaylistResponse

    /** The server sent audio (a media Content-Type, or binary first bytes): the URL is the stream. */
    data object Media : PlaylistResponse

    /** Larger than [StreamPlaylists.MAX_BYTES], by Content-Length or by what was read. */
    data object TooLarge : PlaylistResponse

    /** No answer, an HTTP error, an HTML page, or the deadline passed. */
    data object Unreachable : PlaylistResponse
}

/** Fetches a playlist. Blocking: [PlaylistResolver] runs on a background thread. */
fun interface PlaylistSource {
    /** Requests [url], giving up after [timeoutMs]. */
    fun fetch(url: String, timeoutMs: Long): PlaylistResponse
}

/** Why a playlist gave the player nothing to try. */
enum class PlaylistFailure {
    /** Every entry was refused (scheme, credentials, not a URL) or led nowhere. */
    NO_STREAM,

    /** The playlist was over [StreamPlaylists.MAX_BYTES]. */
    TOO_LARGE,

    /** The playlist, or every nested one, could not be loaded in time. */
    UNREACHABLE
}

/** What a station URL turned out to be once its playlist was read. */
sealed interface PlaylistResolution {
    /** Stream URLs to try in order, at most [PlaylistResolver.MAX_ENTRIES]. Never empty. */
    data class Streams(val endpoints: List<StreamEndpoint>) : PlaylistResolution {
        init {
            require(endpoints.isNotEmpty()) { "A playlist resolution has at least one stream" }
        }
    }

    /** The server answered with audio: the URL is the stream itself. */
    data object NotPlaylist : PlaylistResolution

    /** The body is HLS (`#EXT-X-` tags): the URL is an HLS playlist for the HLS source. */
    data object Hls : PlaylistResolution

    /** The playlist yielded nothing to try. */
    data class Failed(val reason: PlaylistFailure) : PlaylistResolution
}

/**
 * Turns a station's playlist URL into the stream URLs to try, following nested playlists.
 *
 * The same limits as the browser extension (shoutkit-browser-extension#287):
 * - nesting at most [MAX_NESTING] levels below the station's own playlist;
 * - [MAX_ENTRIES] entries tried in all, nested ones included, so at most
 *   `1 + MAX_ENTRIES` requests;
 * - one deadline, [TIMEOUT_MS], for every request together;
 * - a playlist that points to itself, or a loop between playlists, is skipped.
 *
 * Unlike the extension, HLS is playable here: an `.m3u8` entry becomes an HLS endpoint
 * without a request, and a nested playlist whose body is HLS is played as HLS. A plain list
 * is never handed to the HLS source, and HLS is never read as a plain list.
 *
 * [clock] is monotonic milliseconds.
 */
class PlaylistResolver(
    private val source: PlaylistSource,
    private val clock: () -> Long = { System.nanoTime() / NANOS_PER_MILLI },
    private val timeoutMs: Long = TIMEOUT_MS,
    private val maxEntries: Int = MAX_ENTRIES
) {

    /** Resolves playlist [url]. Checks the thread's interrupt between requests. */
    fun resolve(url: String): PlaylistResolution {
        if (!StreamPlaylists.isPlayableStreamUrl(url)) return PlaylistResolution.NotPlaylist
        val deadline = clock() + timeoutMs
        return when (val response = source.fetch(url, timeoutMs)) {
            is PlaylistResponse.Body -> walk(url, response, deadline)
            PlaylistResponse.Media -> PlaylistResolution.NotPlaylist
            PlaylistResponse.TooLarge -> PlaylistResolution.Failed(PlaylistFailure.TOO_LARGE)
            PlaylistResponse.Unreachable -> PlaylistResolution.Failed(PlaylistFailure.UNREACHABLE)
        }
    }

    /** Walks the entries of [body], the station's own playlist at [url]. */
    private fun walk(url: String, body: PlaylistResponse.Body, deadline: Long): PlaylistResolution {
        val entries = StreamPlaylists.entries(body.text, body.finalUrl)
        if (entries.isHls) return PlaylistResolution.Hls
        val walk = Walk(deadline, maxEntries.coerceAtLeast(1))
        walk.seen += StreamPlaylists.keyOf(url)
        walk.seen += StreamPlaylists.keyOf(body.finalUrl)
        walk.visit(entries.urls, depth = 1)
        return when {
            walk.streams.isNotEmpty() -> PlaylistResolution.Streams(walk.streams)
            walk.unreachable || walk.expired() -> PlaylistResolution.Failed(PlaylistFailure.UNREACHABLE)
            walk.tooLarge -> PlaylistResolution.Failed(PlaylistFailure.TOO_LARGE)
            else -> PlaylistResolution.Failed(PlaylistFailure.NO_STREAM)
        }
    }

    private inner class Walk(private val deadline: Long, var budget: Int) {
        val seen = HashSet<String>()
        val streams = mutableListOf<StreamEndpoint>()
        var unreachable = false
        var tooLarge = false

        fun expired(): Boolean = clock() >= deadline

        fun visit(urls: List<String>, depth: Int) {
            for (url in urls) {
                if (budget <= 0 || expired()) return
                if (Thread.currentThread().isInterrupted) throw InterruptedException("Playlist resolution cancelled")
                // The playlist itself, or one that led here.
                if (!seen.add(StreamPlaylists.keyOf(url))) continue
                budget -= 1
                when (StreamEndpoints.classify(url)) {
                    StreamUrlKind.DIRECT -> streams += StreamEndpoint(url)
                    StreamUrlKind.HLS -> streams += StreamEndpoint(url, isHls = true)
                    StreamUrlKind.PLAYLIST -> if (depth <= MAX_NESTING) follow(url, depth)
                }
            }
        }

        private fun follow(url: String, depth: Int) {
            when (val response = source.fetch(url, (deadline - clock()).coerceAtLeast(1))) {
                is PlaylistResponse.Body -> {
                    seen += StreamPlaylists.keyOf(response.finalUrl)
                    val entries = StreamPlaylists.entries(response.text, response.finalUrl)
                    if (entries.isHls) streams += StreamEndpoint(url, isHls = true) else visit(entries.urls, depth + 1)
                }

                PlaylistResponse.Media -> streams += StreamEndpoint(url)

                PlaylistResponse.TooLarge -> tooLarge = true

                PlaylistResponse.Unreachable -> unreachable = true
            }
        }
    }

    /** Limits shared with the browser extension, except the deadline (mobile networks). */
    companion object {
        /** Entries tried per play, nested playlists included. */
        const val MAX_ENTRIES: Int = 5

        /** A playlist may point to a playlist that points to a playlist; no deeper. */
        const val MAX_NESTING: Int = 2

        /**
         * Deadline for the whole resolution, every request included. The extension allows 8 s;
         * the app kept its earlier 10 s, since a phone or watch often starts on a slow network.
         */
        const val TIMEOUT_MS: Long = 10_000L

        private const val NANOS_PER_MILLI = 1_000_000L
    }
}
