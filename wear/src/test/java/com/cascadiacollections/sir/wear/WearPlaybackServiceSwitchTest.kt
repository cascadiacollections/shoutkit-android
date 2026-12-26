package com.cascadiacollections.sir.wear

import android.os.Looper
import androidx.media3.common.MimeTypes
import androidx.media3.common.Player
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
 * Verifies [WearPlaybackService] switches the player when a station with the same id arrives
 * with a changed stream URL or HLS flag (e.g., edited on the phone or refreshed from the
 * directory and synced to the watch).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class WearPlaybackServiceSwitchTest {

    private lateinit var controller: ServiceController<WearPlaybackService>
    private lateinit var service: WearPlaybackService
    private lateinit var player: Player

    @Before
    fun setUp() {
        controller = Robolectric.buildService(WearPlaybackService::class.java).create()
        service = controller.get()
        player = checkNotNull(service.onGetSession(mockk(relaxed = true))).player
    }

    @After
    fun tearDown() {
        controller.destroy()
    }

    @Test
    fun `re-playing a station with an updated stream URL switches to the new URL`() {
        val original = Station(id = "jazz", name = "Jazz FM", url = "https://example.invalid/old.mp3")
        val updated = original.copy(url = "https://example.invalid/new.mp3")

        play(original)
        assertThat(player.currentMediaItem?.localConfiguration?.uri?.toString())
            .isEqualTo("https://example.invalid/old.mp3")

        play(updated)
        assertThat(player.currentMediaItem?.mediaId).isEqualTo("jazz")
        assertThat(player.currentMediaItem?.localConfiguration?.uri?.toString())
            .isEqualTo("https://example.invalid/new.mp3")
    }

    @Test
    fun `re-playing a station with an updated HLS flag updates the MIME type`() {
        val progressive = Station(id = "jazz", name = "Jazz FM", url = "https://example.invalid/stream", hls = 0)
        val hls = progressive.copy(hls = 1)

        play(progressive)
        assertThat(player.currentMediaItem?.localConfiguration?.mimeType).isNull()

        play(hls)
        assertThat(player.currentMediaItem?.localConfiguration?.mimeType).isEqualTo(MimeTypes.APPLICATION_M3U8)
    }

    @Test
    fun `re-playing the same station with unchanged URL and HLS keeps the current item`() {
        val station = Station(id = "jazz", name = "Jazz FM", url = "https://example.invalid/jazz.mp3")
        play(station)
        val firstItem = player.currentMediaItem

        play(station)
        assertThat(player.currentMediaItem).isEqualTo(firstItem)
    }

    private fun play(station: Station) {
        service.onStartCommand(WearPlaybackService.playStationIntent(service, station), 0, 1)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(IDLE_MS))
    }

    private companion object {
        const val IDLE_MS = 100L
    }
}
