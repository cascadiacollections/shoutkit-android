package com.cascadiacollections.sir.wear

import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isNull
import com.cascadiacollections.sir.core.model.Station
import com.cascadiacollections.sir.core.playback.StreamMetadata
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// Robolectric for android.net.Uri and Bundle, which MediaItem and its extras use.
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class WearNowPlayingTest {

    private val station = Station(id = "jazz", name = "Jazz FM", url = "https://example.invalid/jazz.mp3")
    private val item = WearStations.mediaItem(station, DESCRIPTION)

    @Test
    fun `a station item shows the station and no track`() {
        val nowPlaying = WearNowPlaying.from(item.mediaMetadata)

        assertThat(nowPlaying).isEqualTo(WearNowPlaying(station = "Jazz FM", track = null, artist = null))
        assertThat(nowPlaying.trackLine).isNull()
    }

    @Test
    fun `a published track keeps the station and the stream`() {
        val published = publish("So What", "Miles Davis")

        assertThat(published.mediaMetadata.title.toString()).isEqualTo("So What")
        assertThat(published.mediaMetadata.artist.toString()).isEqualTo("Miles Davis")
        assertThat(published.mediaId).isEqualTo(item.mediaId)
        assertThat(published.localConfiguration).isEqualTo(item.localConfiguration)
        assertThat(WearNowPlaying.from(published.mediaMetadata).trackLine).isEqualTo("So What — Miles Davis")
        assertThat(WearNowPlaying.from(published.mediaMetadata).station).isEqualTo("Jazz FM")
    }

    @Test
    fun `a track with no artist keeps the description as the session artist only`() {
        val published = publish("So What", artist = null)

        assertThat(published.mediaMetadata.artist.toString()).isEqualTo(DESCRIPTION)
        assertThat(WearNowPlaying.from(published.mediaMetadata).trackLine).isEqualTo("So What")
    }

    @Test
    fun `a track named like the station is still a track`() {
        val published = publish("Jazz FM", "Band")

        assertThat(WearNowPlaying.from(published.mediaMetadata).track).isEqualTo("Jazz FM")
    }

    @Test
    fun `a track replaced by none shows the station again`() {
        val published = publish("So What", "Miles Davis")

        val cleared = WearStations.withTrack(published, StreamMetadata(), DESCRIPTION)

        assertThat(cleared.mediaMetadata.title.toString()).isEqualTo("Jazz FM")
        assertThat(cleared.mediaMetadata.artist.toString()).isEqualTo(DESCRIPTION)
        assertThat(WearNowPlaying.from(cleared.mediaMetadata))
            .isEqualTo(WearNowPlaying(station = "Jazz FM", track = null, artist = null))
    }

    private fun publish(title: String, artist: String?) =
        WearStations.withTrack(item, StreamMetadata(trackTitle = title, artist = artist), DESCRIPTION)

    private companion object {
        const val DESCRIPTION = "Live stream"
    }
}
