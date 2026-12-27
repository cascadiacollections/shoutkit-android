package com.cascadiacollections.sir.core.playback

import java.net.URI
import java.util.Locale

/** How a stream URL has to be handled before the player can be pointed at it. */
enum class StreamUrlKind {
    /** A progressive stream (Icecast/Shoutcast, plain file) the player opens as-is. */
    DIRECT,

    /** An HLS playlist; the player needs the HLS MIME type to pick the right source. */
    HLS,

    /**
     * A `.pls`, `.m3u`, `.xspf` or `.asx` (`.wax`, `.wvx`) playlist whose entries point at the
     * real stream. Imported and custom stations, and directory entries without
     * `url_resolved`, often carry one.
     */
    PLAYLIST
}

/** The URL the player should actually open, and whether it is HLS. */
data class StreamEndpoint(val url: String, val isHls: Boolean = false)

/**
 * Decides what the player is given for a station URL.
 *
 * Classification is by URL path, ignoring query and fragment, because that is all that
 * is known before a request is made; radio-browser's `hls` flag is honoured when the
 * directory supplied it. A playlist is resolved by the caller ([PlaylistResolver]) and the
 * outcome handed to [fromResolution], which keeps this decision free of any player dependency.
 */
object StreamEndpoints {

    /**
     * Classifies [url] as [StreamUrlKind.DIRECT], [StreamUrlKind.HLS], or
     * [StreamUrlKind.PLAYLIST] from its path extension, or [StreamUrlKind.HLS] immediately when
     * [hlsHint] is `true`.
     */
    fun classify(url: String, hlsHint: Boolean = false): StreamUrlKind {
        if (hlsHint) return StreamUrlKind.HLS
        val path = pathOf(url).lowercase(Locale.ROOT)
        return when {
            path.endsWith(".m3u8") -> StreamUrlKind.HLS
            StreamPlaylists.formatFromPath(path) != null -> StreamUrlKind.PLAYLIST
            else -> StreamUrlKind.DIRECT
        }
    }

    /**
     * The endpoint for [url] when it can be decided without a network round trip, or
     * null when [url] is a playlist that has to be fetched first.
     */
    fun withoutFetch(url: String, hlsHint: Boolean = false): StreamEndpoint? = when (classify(url, hlsHint)) {
        StreamUrlKind.DIRECT -> StreamEndpoint(url)
        StreamUrlKind.HLS -> StreamEndpoint(url, isHls = true)
        StreamUrlKind.PLAYLIST -> null
    }

    /**
     * The streams to try for playlist [url] once it is resolved, best first. Anything that
     * yields no stream falls back to [url] itself: playing the original is no worse than
     * before resolution existed, and the player then reports why it cannot play it.
     */
    fun fromResolution(url: String, resolution: PlaylistResolution): List<StreamEndpoint> = when (resolution) {
        is PlaylistResolution.Streams -> resolution.endpoints
        PlaylistResolution.Hls -> listOf(StreamEndpoint(url, isHls = true))
        PlaylistResolution.NotPlaylist, is PlaylistResolution.Failed -> listOf(StreamEndpoint(url))
    }

    private fun pathOf(url: String): String {
        val trimmed = url.trim()
        val parsed = try {
            URI(trimmed).rawPath
        } catch (_: java.net.URISyntaxException) {
            null
        }
        return parsed ?: fallbackPathOf(trimmed)
    }

    internal fun fallbackPathOf(trimmed: String): String {
        val withoutQuery = trimmed.substringBefore('#').substringBefore('?')
        return if ("://" in withoutQuery) {
            val afterScheme = withoutQuery.substringAfter("://")
            if ('/' in afterScheme) "/" + afterScheme.substringAfter('/') else ""
        } else {
            withoutQuery
        }
    }
}
