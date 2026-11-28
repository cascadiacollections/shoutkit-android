package com.cascadiacollections.sir.core.playback

/**
 * The stream the player should be pointed at, plus the label to show for it.
 *
 * [isHls] carries the directory's HLS flag for URLs whose path doesn't say so; see
 * [StreamEndpoints.classify].
 */
data class StreamSource(
    /** Stream or playlist URL to open. */
    val url: String,
    /** Display title shown for the stream, or `null` if unknown. */
    val title: String? = null,
    /** Backing station UUID when the stream belongs to a directory or saved station. */
    val stationId: String? = null,
    /** Whether the directory or caller flagged this stream as HLS. */
    val isHls: Boolean = false
)

/**
 * Decides which of the competing stream URLs wins.
 *
 * Precedence used to be implicit in the order of assignments inside the playback
 * service's `onCreate`, which made it impossible to test and easy to break. Stated
 * explicitly, highest priority first:
 *
 * 1. a debug override typed into settings — it exists precisely to trump everything;
 * 2. the station the user picked from the directory;
 * 3. the configured stream quality, i.e. the app's own station.
 */
object StreamSourceResolver {

    /**
     * Resolves the winning [StreamSource] in priority order: [debugOverrideUrl], then
     * [selectedStation], and finally [qualityUrl] with [defaultTitle].
     */
    fun resolve(
        debugOverrideUrl: String?,
        selectedStation: StreamSource?,
        qualityUrl: String,
        defaultTitle: String? = null
    ): StreamSource {
        debugOverrideUrl?.takeIf { it.isNotBlank() }?.let {
            return StreamSource(url = it, title = defaultTitle)
        }
        selectedStation?.takeIf { it.url.isNotBlank() }?.let { return it }
        return StreamSource(url = qualityUrl, title = defaultTitle)
    }
}
