package com.cascadiacollections.sir.core.playback

/**
 * Reads the track a stream announces in its timed metadata: an ICY block's `StreamTitle`, or
 * the ID3 title and artist frames of an HLS stream, which `Player.Listener.onMetadata` hands
 * over and Media3's `MediaMetadata.Builder.populateFromMetadata` turns into a title and an
 * artist. The services make that one call; this module has no player dependency.
 *
 * Players must read tracks there, not in `onMediaMetadataChanged`. Media3 gives a
 * `MediaItem`'s own metadata precedence over the stream's
 * (`ExoPlayerImpl.buildUpdatedMediaMetadata`), and the phone and the watch both title each
 * item with its station, so a `StreamTitle` never shows up in the player's `mediaMetadata`.
 * Once a service publishes the resolved track to the item, `onMediaMetadataChanged` reports
 * that published track: reading it back as a new `StreamTitle` would split a title with its
 * own " - " a second time ("Artist - Song - Live" became artist "Song", title "Live").
 */
object TimedStreamMetadata {

    /**
     * The [title] and [artist] one timed-metadata entry reported, raw (not yet split or
     * filtered; see [StreamMetadataResolver]), with [station] as the station. Null when it
     * reported neither, such as an ID3 PRIV frame or an empty `StreamTitle`: that is not
     * "no track", only an entry with nothing to say about the track.
     */
    fun read(title: CharSequence?, artist: CharSequence?, station: CharSequence? = null): RawStreamMetadata? {
        val reportedTitle = title?.toString()?.takeUnless { it.isBlank() }
        val reportedArtist = artist?.toString()?.takeUnless { it.isBlank() }
        if (reportedTitle == null && reportedArtist == null) return null
        return RawStreamMetadata(title = reportedTitle, artist = reportedArtist, station = station?.toString())
    }
}
