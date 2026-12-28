package com.cascadiacollections.sir

import android.net.Uri
import android.util.Log
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.hls.playlist.DefaultHlsPlaylistParserFactory
import androidx.media3.exoplayer.hls.playlist.HlsMediaPlaylist
import androidx.media3.exoplayer.hls.playlist.HlsMultivariantPlaylist
import androidx.media3.exoplayer.hls.playlist.HlsPlaylist
import androidx.media3.exoplayer.hls.playlist.HlsPlaylistParserFactory
import androidx.media3.exoplayer.upstream.ParsingLoadable
import com.cascadiacollections.sir.core.playback.HlsAdSegmentFilter
import java.io.ByteArrayInputStream
import java.io.InputStream

/**
 * Wraps Media3's [DefaultHlsPlaylistParserFactory] to strip ad-marked segments from HLS media
 * playlists via [HlsAdSegmentFilter] when [isEnabled] returns true.
 *
 * Reports whether the parsed media playlist consisted solely of ad segments via
 * [onAllAdsPlaylist], allowing the service to mute live-edge ad windows instead of stalling.
 */
@UnstableApi
internal class AdSkippingHlsPlaylistParserFactory(
    private val isEnabled: () -> Boolean,
    private val onAllAdsPlaylist: (Boolean) -> Unit,
    private val delegate: HlsPlaylistParserFactory = DefaultHlsPlaylistParserFactory()
) : HlsPlaylistParserFactory {

    override fun createPlaylistParser(): ParsingLoadable.Parser<HlsPlaylist> = wrap(delegate.createPlaylistParser())

    override fun createPlaylistParser(
        multivariantPlaylist: HlsMultivariantPlaylist,
        previousMediaPlaylist: HlsMediaPlaylist?
    ): ParsingLoadable.Parser<HlsPlaylist> =
        wrap(delegate.createPlaylistParser(multivariantPlaylist, previousMediaPlaylist))

    private fun wrap(inner: ParsingLoadable.Parser<HlsPlaylist>): ParsingLoadable.Parser<HlsPlaylist> =
        ParsingLoadable.Parser { uri: Uri, inputStream: InputStream ->
            if (!isEnabled()) {
                return@Parser inner.parse(uri, inputStream)
            }
            val raw = inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val result = HlsAdSegmentFilter.filter(raw)
            if (result.skippedSegments > 0) {
                Log.i(TAG, "Skipped ${result.skippedSegments} HLS ad segment(s) in ${uri.lastPathSegment ?: uri}")
            } else if (result.allSegmentsAreAds) {
                Log.i(TAG, "All HLS segments marked as ads in ${uri.lastPathSegment ?: uri}; keeping playlist")
            }
            if (raw.contains(MEDIA_PLAYLIST_MARKER)) {
                onAllAdsPlaylist(result.allSegmentsAreAds)
            }
            inner.parse(uri, ByteArrayInputStream(result.playlist.toByteArray(Charsets.UTF_8)))
        }

    private companion object {
        const val TAG = "AdSkipHlsParser"
        const val MEDIA_PLAYLIST_MARKER = "#EXTINF:"
    }
}
