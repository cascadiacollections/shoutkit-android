package com.cascadiacollections.sir

import android.os.Bundle
import android.os.Looper
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.session.MediaSession
import androidx.test.core.app.ApplicationProvider
import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.isTrue
import com.cascadiacollections.sir.core.model.Station
import com.cascadiacollections.sir.core.persistence.SettingsRepository
import com.cascadiacollections.sir.core.playback.StreamEndpoint
import java.time.Duration
import kotlinx.coroutines.runBlocking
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
 * A station whose playlist lists several streams: [RadioPlaybackService] tries them in order
 * before spending the reconnect budget, as the browser extension does. The streams point at a
 * closed local port, so every connection is refused at once and no traffic leaves the machine.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RadioPlaybackServicePlaylistTest {

    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()
    private val settings = SettingsRepository(context)
    private var serviceController: ServiceController<RadioPlaybackService>? = null

    private val station = Station(id = "pls", name = "Playlist FM", url = "https://example.invalid/listen.pls")

    @Before
    fun reset() = runBlocking { settings.clearSelectedStation() }

    @After
    fun tearDown() {
        serviceController?.destroy()
        idleMain()
    }

    @Test
    fun `a dead first entry falls back to the next, then the list starts over for the reconnect`() {
        val (service, player) = startService()
        service.resolvePlaylist = { listOf(StreamEndpoint(FIRST), StreamEndpoint(SECOND)) }
        val opened = mutableListOf<String>()
        player.addListener(object : Player.Listener {
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                mediaItem?.localConfiguration?.uri?.toString()?.let(opened::add)
            }
        })

        runBlocking { settings.selectStation(station) }
        awaitTrue("station adopted") { player.currentMediaItem?.mediaId == station.url }
        player.play()

        // FIRST is refused, so SECOND is tried at once; it is refused too, so FIRST is put back
        // for the reconnect, which is scheduled seconds later and is not run here.
        awaitTrue("both entries tried", advanceClock = true) { opened.size >= 3 }
        assertThat(opened.take(3)).containsExactly(FIRST, SECOND, FIRST)
        assertThat(player.currentMediaItem?.mediaId == station.url, "still the same station").isTrue()
    }

    private fun startService(): Pair<RadioPlaybackService, Player> {
        val controller = Robolectric.buildService(RadioPlaybackService::class.java).create()
        serviceController = controller
        idleMain()
        val service = controller.get()
        val session = checkNotNull(service.onGetSession(ownController(service.packageName)))
        return service to session.player
    }

    private fun ownController(packageName: String): MediaSession.ControllerInfo =
        MediaSession.ControllerInfo.createTestOnlyControllerInfo(packageName, 0, 0, 0, 0, false, Bundle.EMPTY, true)

    private fun idleMain() = shadowOf(Looper.getMainLooper()).idle()

    /**
     * Waits for [condition], idling the main looper. With [advanceClock], the fake clock moves
     * too: the player's own thread schedules its work on it, and stands still otherwise.
     */
    private fun awaitTrue(what: String, advanceClock: Boolean = false, condition: () -> Boolean) {
        repeat(AWAIT_ATTEMPTS) {
            if (advanceClock) shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(CLOCK_STEP_MS)) else idleMain()
            if (condition()) return
            Thread.sleep(AWAIT_STEP_MS)
        }
        idleMain()
        assertThat(condition(), what).isTrue()
    }

    private companion object {
        const val FIRST = "http://127.0.0.1:1/first.mp3"
        const val SECOND = "http://127.0.0.1:1/second.mp3"
        const val AWAIT_ATTEMPTS = 300
        const val AWAIT_STEP_MS = 10L
        const val CLOCK_STEP_MS = 20L
    }
}
