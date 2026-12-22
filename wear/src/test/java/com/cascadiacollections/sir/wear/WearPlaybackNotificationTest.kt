package com.cascadiacollections.sir.wear

import android.app.NotificationManager
import android.content.Intent
import android.os.Looper
import androidx.media3.common.Player
import androidx.media3.session.MediaSession
import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.hasSize
import assertk.assertions.isEqualTo
import assertk.assertions.isNotEmpty
import assertk.assertions.isNotNull
import com.cascadiacollections.sir.core.model.Station
import io.mockk.every
import io.mockk.mockk
import io.mockk.verifyOrder
import java.time.Duration
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ServiceController
import org.robolectric.annotation.Config

/**
 * The watch shows one playback notification: Media3's, which also keeps the service in the
 * foreground. Previously the service posted its own notification for `startForeground` under
 * another ID, and Media3 posted its media notification beside it once the watch app's
 * controller bound.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class WearPlaybackNotificationTest {

    private lateinit var controller: ServiceController<WearPlaybackService>
    private lateinit var service: WearPlaybackService
    private val notifications = shadowOf(
        RuntimeEnvironment.getApplication().getSystemService(NotificationManager::class.java)
    )

    @Before
    fun setUp() {
        controller = Robolectric.buildService(WearPlaybackService::class.java).create()
        service = controller.get()
    }

    @After
    fun tearDown() {
        controller.destroy()
    }

    @Test
    fun `one notification while playing with the watch app open`() {
        watchAppBinds()

        service.onStartCommand(WearPlaybackService.playLastIntent(service), 0, 1)
        idle()

        assertThat(notifications.allNotifications).hasSize(1)
        assertThat(shadowOf(service).lastForegroundNotification).isNotNull()
        assertThat(notifications.activeNotifications.single().id)
            .isEqualTo(shadowOf(service).lastForegroundNotificationId)
    }

    @Test
    fun `Media3 starting the service in the foreground keeps its own notification`() {
        watchAppBinds()
        service.onStartCommand(WearPlaybackService.playLastIntent(service), 0, 1)
        idle()

        // Media3 promotes the service with a start intent that carries no action.
        service.onStartCommand(Intent(service, WearPlaybackService::class.java), 0, 2)
        idle()

        assertThat(notifications.allNotifications).hasSize(1)
        // Media3's notification, with its transport controls, not a bare placeholder.
        assertThat(notifications.allNotifications.single().actions.orEmpty().toList()).isNotEmpty()
    }

    @Test
    fun `a start with no controller bound is managed by Media3`() {
        val session = service.onGetSession(mockk(relaxed = true))

        assertThat(service.sessions).containsExactly(session)
    }

    @Test
    fun `re-playing an ended station stops and rebuilds its media source before preparing`() {
        val station = Station(id = "kexp", name = "KEXP", url = "https://example.invalid/kexp.mp3")
        val item = WearStations.mediaItem(station, "Live radio")
        val endedPlayer = mockk<Player>(relaxed = true) {
            every { playbackState } returns Player.STATE_ENDED
            every { currentMediaItem } returns item
        }
        val mockSession = mockk<MediaSession>(relaxed = true) {
            every { player } returns endedPlayer
        }
        val sessionField = WearPlaybackService::class.java.getDeclaredField("mediaSession")
        sessionField.isAccessible = true
        val realSession = sessionField.get(service) as MediaSession
        sessionField.set(service, mockSession)

        try {
            service.onStartCommand(WearPlaybackService.playStationIntent(service, station), 0, 1)
            idle()

            verifyOrder {
                endedPlayer.stop()
                endedPlayer.setMediaItem(item, true)
                endedPlayer.prepare()
                endedPlayer.play()
            }
        } finally {
            sessionField.set(service, realSession)
        }
    }

    @Test
    fun `ACTION_STOP pauses before stopping the player`() {
        val activePlayer = mockk<Player>(relaxed = true)
        val mockSession = mockk<MediaSession>(relaxed = true) {
            every { player } returns activePlayer
        }
        val sessionField = WearPlaybackService::class.java.getDeclaredField("mediaSession")
        sessionField.isAccessible = true
        val realSession = sessionField.get(service) as MediaSession
        sessionField.set(service, mockSession)

        try {
            service.onStartCommand(WearPlaybackService.stopIntent(service), 0, 1)
            idle()

            verifyOrder {
                activePlayer.pause()
                activePlayer.stop()
            }
        } finally {
            sessionField.set(service, realSession)
        }
    }

    /** What `MediaSessionService` does when the watch app's `MediaController` binds. */
    private fun watchAppBinds() {
        service.addSession(requireNotNull(service.onGetSession(mockk(relaxed = true))))
        idle()
    }

    private fun idle() {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(500))
    }
}
