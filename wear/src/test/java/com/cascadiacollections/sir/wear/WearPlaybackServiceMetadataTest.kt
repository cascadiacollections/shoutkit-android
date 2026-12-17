package com.cascadiacollections.sir.wear

import android.os.Looper
import androidx.media3.common.Metadata
import androidx.media3.common.Player
import androidx.media3.exoplayer.metadata.MetadataOutput
import androidx.media3.extractor.metadata.icy.IcyInfo
import androidx.media3.extractor.metadata.id3.PrivFrame
import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isNull
import com.cascadiacollections.sir.core.model.Station
import io.mockk.mockk
import java.time.Duration
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ServiceController
import org.robolectric.annotation.Config

/**
 * The track a stream announces reaches the watch's session, so the watch app, the media
 * notification and the tile can show it. Media3 gives a MediaItem's own title (the station)
 * precedence over the stream's, so until the service published the track itself, no
 * StreamTitle ever showed on the watch.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class WearPlaybackServiceMetadataTest {

    private lateinit var controller: ServiceController<WearPlaybackService>
    private lateinit var service: WearPlaybackService
    private lateinit var player: Player

    private val jazz = Station(id = "jazz", name = "Jazz FM", url = "https://example.invalid/jazz.mp3")
    private val talk = Station(id = "talk", name = "Talk FM", url = "https://example.invalid/talk.mp3")

    @Before
    fun setUp() {
        controller = Robolectric.buildService(WearPlaybackService::class.java).create()
        service = controller.get()
        player = checkNotNull(service.onGetSession(mockk(relaxed = true))).player
        play(jazz)
    }

    @After
    fun tearDown() {
        controller.destroy()
    }

    @Test
    fun `a track the stream announces reaches the session`() {
        streamAnnounces("Some Artist - Some Song")

        assertThat(player.mediaMetadata.title?.toString()).isEqualTo("Some Song")
        assertThat(player.mediaMetadata.artist?.toString()).isEqualTo("Some Artist")
        assertThat(WearNowPlaying.from(player.mediaMetadata))
            .isEqualTo(WearNowPlaying(station = "Jazz FM", track = "Some Song", artist = "Some Artist"))
        // Same stream, same station: only the metadata changed.
        assertThat(player.currentMediaItem?.mediaId).isEqualTo("jazz")
    }

    @Test
    fun `a title with a dash of its own is not split again`() {
        streamAnnounces("Some Artist - Some Song - Live")
        settle()

        assertThat(player.mediaMetadata.title?.toString()).isEqualTo("Some Song - Live")
        assertThat(player.mediaMetadata.artist?.toString()).isEqualTo("Some Artist")
        assertThat(WearNowPlaying.from(player.mediaMetadata).trackLine).isEqualTo("Some Song - Live — Some Artist")
    }

    @Test
    fun `an entry with no title keeps the track, and a placeholder is not a track`() {
        streamAnnounces("Some Artist - Some Song")

        announce(Metadata(PrivFrame("com.apple.streaming.transportStreamTimestamp", ByteArray(8))))
        streamAnnounces("Will Radio Stream")

        assertThat(WearNowPlaying.from(player.mediaMetadata).track).isEqualTo("Some Song")
    }

    @Test
    fun `another station starts with no track`() {
        streamAnnounces("Some Artist - Some Song")

        play(talk)

        assertThat(WearNowPlaying.from(player.mediaMetadata))
            .isEqualTo(WearNowPlaying(station = "Talk FM", track = null, artist = null))
        // The same track again on the new station is shown again, not taken as unchanged.
        streamAnnounces("Some Artist - Some Song")
        assertThat(WearNowPlaying.from(player.mediaMetadata).track).isEqualTo("Some Song")
    }

    @Test
    fun `the station keeps its name when no track was announced`() {
        assertThat(WearNowPlaying.from(player.mediaMetadata))
            .isEqualTo(WearNowPlaying(station = "Jazz FM", track = null, artist = null))
        assertThat(WearNowPlaying.from(player.mediaMetadata).trackLine).isNull()
    }

    private fun play(station: Station) {
        service.onStartCommand(WearPlaybackService.playStationIntent(service, station), 0, 1)
        idle()
    }

    private fun streamAnnounces(streamTitle: String) =
        announce(Metadata(IcyInfo("StreamTitle='$streamTitle';".toByteArray(), streamTitle, null)))

    /**
     * What Media3's MetadataRenderer does with a timed ICY block or ID3 frame: hand it to the
     * player's own MetadataOutput, which tells the listeners. Robolectric decodes no audio,
     * so the renderer never gets that far by itself.
     */
    private fun announce(metadata: Metadata) {
        val output = player.javaClass.getDeclaredField("componentListener")
            .apply { isAccessible = true }
            .get(player) as MetadataOutput
        output.onMetadata(metadata)
        idle()
    }

    /** Lets any reaction to the published track (a second read of it) run. */
    private fun settle() = repeat(SETTLE_PASSES) { idle() }

    private fun idle() {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(IDLE_MS))
    }

    private companion object {
        const val SETTLE_PASSES = 20
        const val IDLE_MS = 100L
    }
}
