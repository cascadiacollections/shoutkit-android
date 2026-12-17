package com.cascadiacollections.sir.wear

import androidx.media3.common.MediaMetadata

/**
 * What the watch shows as playing, read from the session's metadata: the station, and the
 * stream's current track once [WearPlaybackService] has published one
 * ([WearStations.withTrack]).
 *
 * The session's title is the station until a track arrives, so the track is only the title
 * when [WearStations.EXTRA_HAS_TRACK] says so. Comparing the title with the station instead
 * would show nothing for a track that happens to share the station's name.
 */
data class WearNowPlaying(val station: String?, val track: String?, val artist: String?) {

    /** One line for the track: "Song — Artist", or the song alone. Null with no track. */
    val trackLine: String?
        get() = track?.let { title -> artist?.let { "$title — $it" } ?: title }

    companion object {
        /** Reads [metadata], the player's (or a controller's) merged `mediaMetadata`. */
        fun from(metadata: MediaMetadata): WearNowPlaying {
            val extras = metadata.extras
            val hasTrack = extras?.getBoolean(WearStations.EXTRA_HAS_TRACK) == true
            val hasArtist = hasTrack && extras.getBoolean(WearStations.EXTRA_HAS_ARTIST)
            return WearNowPlaying(
                station = (metadata.station ?: metadata.title.takeUnless { hasTrack })?.toString(),
                track = metadata.title?.toString()?.takeIf { hasTrack },
                artist = metadata.artist?.toString()?.takeIf { hasArtist }
            )
        }
    }
}
