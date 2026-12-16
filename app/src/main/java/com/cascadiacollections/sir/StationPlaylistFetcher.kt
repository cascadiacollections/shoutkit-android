package com.cascadiacollections.sir

import android.util.Log
import com.cascadiacollections.sir.core.playback.LogRedaction
import com.cascadiacollections.sir.core.playback.OkHttpPlaylistSource
import com.cascadiacollections.sir.core.playback.PlaylistResolution
import com.cascadiacollections.sir.core.playback.PlaylistResolver
import com.cascadiacollections.sir.core.playback.StreamEndpoint
import com.cascadiacollections.sir.core.playback.StreamEndpoints
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import okhttp3.OkHttpClient

/**
 * Follows a station URL that is a playlist (`.pls`, `.m3u`, `.xspf`, `.asx`) to the streams
 * it names, through nested playlists; see [PlaylistResolver] for the limits.
 *
 * Built on the streaming client so it shares its connection pool and DNS cache. The streaming
 * client has no call timeout; each playlist request gets the resolver's remaining deadline.
 */
class StationPlaylistFetcher(streamingClient: OkHttpClient, userAgent: String) {

    private val resolver = PlaylistResolver(OkHttpPlaylistSource(streamingClient, userAgent))

    /** How playlist [url] resolved, off the main thread. */
    suspend fun resolution(url: String): PlaylistResolution =
        runInterruptible(Dispatchers.IO) { resolver.resolve(url) }.also {
            Log.d(TAG, "Resolved playlist ${LogRedaction.url(url)} -> ${it.describe()}")
        }

    /** The streams to try for playlist [url], best first; the original [url] whenever that fails. */
    suspend fun resolve(url: String): List<StreamEndpoint> = StreamEndpoints.fromResolution(url, resolution(url))

    private fun PlaylistResolution.describe(): String = when (this) {
        is PlaylistResolution.Streams -> endpoints.joinToString { endpoint ->
            LogRedaction.url(endpoint.url) + if (endpoint.isHls) " (HLS)" else ""
        }

        else -> toString()
    }

    private companion object {
        const val TAG = "StationPlaylistFetcher"
    }
}
