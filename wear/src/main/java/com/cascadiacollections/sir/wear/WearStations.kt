package com.cascadiacollections.sir.wear

import android.os.Bundle
import androidx.core.net.toUri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import com.cascadiacollections.sir.core.model.Station
import com.cascadiacollections.sir.core.model.WatchStationPayload
import com.cascadiacollections.sir.core.playback.StreamConfig
import com.cascadiacollections.sir.core.playback.StreamEndpoint
import com.cascadiacollections.sir.core.playback.StreamMetadata

/** Station rules for the watch: the list it offers and how a station becomes a [MediaItem]. */
object WearStations {

    /** Media id of the built-in SIR stream, which has no radio-browser id. */
    const val DEFAULT_STATION_ID: String = "sir"

    /** Characters a SHORT_TEXT complication can show without truncation. */
    const val SHORT_TEXT_MAX: Int = 7

    /** Creates the built-in default SIR [Station] entry using [name] and [url]. */
    fun default(name: String, url: String = StreamConfig.DEFAULT_STREAM_URL): Station =
        Station(id = DEFAULT_STATION_ID, name = name, url = url)

    /**
     * What the Recent Stations list shows: the SIR stream first, as on the phone's Auto
     * root, then the last-played station and the recents from the phone, de-duplicated.
     */
    fun list(default: Station, payload: WatchStationPayload): List<Station> =
        (listOf(default) + listOfNotNull(payload.last) + payload.recents)
            .filter { it.isPlayable }
            .distinctBy { it.id.ifBlank { it.streamUrl } }

    /**
     * The [MediaItem] for [station]: its resolved stream URL, an explicit HLS MIME type when
     * the directory flagged one (an `.m3u8` behind a redirect is otherwise probed as
     * progressive and fails), and the station name as the title and the station. The title
     * becomes the track once the stream announces one ([withTrack]); the station stays.
     *
     * [endpoint] is what to open, when the station's URL is a playlist: one of its entries.
     * The media id stays the station's, so the entry can change without the station changing.
     */
    fun mediaItem(
        station: Station,
        description: String,
        endpoint: StreamEndpoint = StreamEndpoint(station.streamUrl, station.isHls)
    ): MediaItem = MediaItem.Builder()
        .setUri(endpoint.url)
        .setMediaId(mediaId(station))
        .apply { if (endpoint.isHls) setMimeType(MimeTypes.APPLICATION_M3U8) }
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setTitle(station.name.ifBlank { station.streamUrl })
                .setStation(station.name.ifBlank { station.streamUrl })
                .setArtist(description)
                .setArtworkUri(station.favicon?.takeIf { it.isNotBlank() }?.toUri())
                .setIsPlayable(true)
                .setIsBrowsable(false)
                .build()
        )
        .build()

    /**
     * [item] showing [track], the stream's current track as [StreamMetadataResolver] resolved
     * it: the track as the title and its artist as the artist, so the watch app, the media
     * notification and the tile read it from the session. With no track known yet, the
     * station name and [description], as [mediaItem] made them. The station, the stream and
     * the media id stay, so the player swaps the metadata without reconnecting.
     *
     * [EXTRA_HAS_TRACK] and [EXTRA_HAS_ARTIST] say which of title and artist are the
     * stream's ([WearNowPlaying] reads them), rather than comparing the text with the station.
     */
    fun withTrack(item: MediaItem, track: StreamMetadata, description: String): MediaItem {
        val metadata = item.mediaMetadata
        val station = metadata.station ?: metadata.title
        val title = track.trackTitle
        val artist = track.artist.takeIf { title != null }
        return item.buildUpon()
            .setMediaMetadata(
                metadata.buildUpon()
                    .setTitle(title ?: station)
                    .setArtist(artist ?: description)
                    .setStation(station)
                    .setExtras(
                        (metadata.extras?.let(::Bundle) ?: Bundle()).apply {
                            putBoolean(EXTRA_HAS_TRACK, title != null)
                            putBoolean(EXTRA_HAS_ARTIST, artist != null)
                        }
                    )
                    .build()
            )
            .build()
    }

    /** Metadata extra: the title is the stream's track, not the station ([withTrack]). */
    const val EXTRA_HAS_TRACK: String = "com.cascadiacollections.sir.wear.metadata.HAS_TRACK"

    /** Metadata extra: the artist is the track's, not the stream description ([withTrack]). */
    const val EXTRA_HAS_ARTIST: String = "com.cascadiacollections.sir.wear.metadata.HAS_ARTIST"

    /** The media id [mediaItem] gives [station]. */
    fun mediaId(station: Station): String = station.id.ifBlank { station.streamUrl }

    /**
     * [name] shortened for a SHORT_TEXT complication: as is when it fits, else its first
     * word when that fits, else truncated with an ellipsis.
     */
    fun abbreviate(name: String, max: Int = SHORT_TEXT_MAX): String {
        val trimmed = name.trim()
        val firstWord = trimmed.substringBefore(' ')
        return when {
            trimmed.length <= max -> trimmed
            firstWord.length in 1..max -> firstWord
            else -> trimmed.take(max - 1).trimEnd() + "…"
        }
    }
}
