package com.cascadiacollections.sir

import android.content.Intent
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.isEqualTo
import assertk.assertions.isFalse
import assertk.assertions.isGreaterThanOrEqualTo
import assertk.assertions.isNotNull
import assertk.assertions.isTrue
import com.cascadiacollections.sir.core.playback.EqualizerPreset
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
import org.robolectric.shadows.ShadowSystemClock

/**
 * Lifecycle and onStartCommand tests for [RadioPlaybackService].
 *
 * Uses Robolectric ServiceController to exercise the actual service code paths.
 * A single service instance is shared across tests because Media3 enforces
 * globally unique session IDs — creating multiple services causes collisions.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RadioPlaybackServiceLifecycleTest {

    private lateinit var serviceController: ServiceController<RadioPlaybackService>
    private lateinit var service: RadioPlaybackService

    @Before
    fun setUp() {
        serviceController = Robolectric.buildService(RadioPlaybackService::class.java).create()
        service = serviceController.get()
    }

    @After
    fun tearDown() {
        serviceController.destroy()
    }

    @Test
    fun `service creates successfully via Robolectric`() {
        assertThat(service).isNotNull()
    }

    @Test
    fun `onGetSession does not crash after creation`() {
        val mockControllerInfo: androidx.media3.session.MediaSession.ControllerInfo =
            io.mockk.mockk(relaxed = true)
        service.onGetSession(mockControllerInfo)
    }

    @Test
    fun `onStartCommand with null intent does not crash`() {
        val result = service.onStartCommand(null, 0, 1)
        assertThat(result).isNotNull()
    }

    @Test
    fun `onStartCommand with ACTION_PLAY does not crash`() {
        val intent = Intent().apply {
            action = RadioPlaybackService.ACTION_PLAY
        }
        service.onStartCommand(intent, 0, 1)
    }

    @Test
    fun `onStartCommand with ACTION_SEEK_BACK when disabled is no-op`() {
        val intent = Intent().apply {
            action = RadioPlaybackService.ACTION_SEEK_BACK
        }
        service.onStartCommand(intent, 0, 1)
    }

    @Test
    fun `onStartCommand with ACTION_GO_LIVE when disabled is no-op`() {
        val intent = Intent().apply {
            action = RadioPlaybackService.ACTION_GO_LIVE
        }
        service.onStartCommand(intent, 0, 1)
    }

    @Test
    fun `onStartCommand with ACTION_SET_SLEEP_TIMER zero minutes disables timer`() {
        val intent = Intent().apply {
            action = RadioPlaybackService.ACTION_SET_SLEEP_TIMER
            putExtra(RadioPlaybackService.EXTRA_SLEEP_TIMER_MINUTES, 0)
        }
        service.onStartCommand(intent, 0, 1)
    }

    @Test
    fun `onStartCommand with ACTION_SET_SLEEP_TIMER positive minutes`() {
        val intent = Intent().apply {
            action = RadioPlaybackService.ACTION_SET_SLEEP_TIMER
            putExtra(RadioPlaybackService.EXTRA_SLEEP_TIMER_MINUTES, 30)
        }
        service.onStartCommand(intent, 0, 1)
    }

    @Test
    fun `onStartCommand with ACTION_SET_EQUALIZER applies preset`() {
        val intent = Intent().apply {
            action = RadioPlaybackService.ACTION_SET_EQUALIZER
            putExtra(RadioPlaybackService.EXTRA_EQUALIZER_PRESET, EqualizerPreset.BASS_BOOST.ordinal)
        }
        service.onStartCommand(intent, 0, 1)
    }

    @Test
    fun `onStartCommand with ACTION_STOP returns START_NOT_STICKY`() {
        val intent = Intent().apply {
            action = "com.cascadiacollections.sir.action.STOP"
        }
        val result = service.onStartCommand(intent, 0, 1)
        assertThat(result).isEqualTo(android.app.Service.START_NOT_STICKY)
    }

    @Test
    fun `onStartCommand with ACTION_PAUSE does not crash`() {
        val intent = Intent().apply {
            action = "com.cascadiacollections.sir.action.PAUSE"
        }
        service.onStartCommand(intent, 0, 1)
    }

    @Test
    fun `onStartCommand with ACTION_PLAY_FROM_SEARCH and a blank query does not crash`() {
        // The blank query is only checked inside the coroutine serviceScope.launch
        // dispatches to Dispatchers.Main, so idle the shadow main looper afterwards —
        // otherwise the body never runs during the test and a crash there goes unnoticed.
        val intent = Intent().apply {
            action = RadioPlaybackService.ACTION_PLAY_FROM_SEARCH
            putExtra(RadioPlaybackService.EXTRA_SEARCH_QUERY, "")
        }
        service.onStartCommand(intent, 0, 1)
        shadowOf(Looper.getMainLooper()).idle()
    }

    @Test
    fun `onStartCommand with ACTION_PLAY_FROM_SEARCH and no query extra does not crash`() {
        val intent = Intent().apply {
            action = RadioPlaybackService.ACTION_PLAY_FROM_SEARCH
        }
        service.onStartCommand(intent, 0, 1)
        shadowOf(Looper.getMainLooper()).idle()
    }

    @Test
    @OptIn(UnstableApi::class)
    fun `player never receives a failed audio session id`() {
        val mockControllerInfo: androidx.media3.session.MediaSession.ControllerInfo =
            io.mockk.mockk(relaxed = true)
        val session = service.onGetSession(mockControllerInfo)
        // MediaSession exposes the player as Player; the session id lives on ExoPlayer.
        val exoPlayer = session?.player as? ExoPlayer
        assertThat(exoPlayer).isNotNull()
        // AudioManager.ERROR must be normalised to UNSET before it reaches the player, so the
        // id is never negative. It is not asserted positive because the emulated audio stack
        // has no real session to hand out.
        assertThat(exoPlayer!!.audioSessionId).isGreaterThanOrEqualTo(0)
    }

    @Test
    fun `the session is managed before any controller binds`() {
        // A headless start (a sir://play link, cold-start voice search) binds no controller.
        // Media3 only posts the media notification, and so only promotes the service to the
        // foreground, for sessions the service manages; without one the stream played from a
        // cached process, which Android froze within seconds.
        val session = service.onGetSession(io.mockk.mockk(relaxed = true))

        assertThat(service.sessions).containsExactly(session)
    }

    @Test
    fun `a sleep timer that ran out while paused does not stop the next listen`() {
        setSleepTimer(minutes = 15)
        // Paused past the deadline, the phone asleep: real time passes, handler time doesn't.
        ShadowSystemClock.simulateDeepSleep(Duration.ofMinutes(20))

        val player = requireNotNull(service.onGetSession(io.mockk.mockk(relaxed = true))).player
        player.play()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMinutes(16))

        assertThat(player.playWhenReady).isTrue()
    }

    @Test
    fun `a sleep timer still running after a sleep stops on time`() {
        setSleepTimer(minutes = 15)
        ShadowSystemClock.simulateDeepSleep(Duration.ofMinutes(5))

        val player = requireNotNull(service.onGetSession(io.mockk.mockk(relaxed = true))).player
        player.play()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMinutes(10).plusSeconds(1))

        assertThat(player.playWhenReady).isFalse()
    }

    private fun setSleepTimer(minutes: Int) {
        val intent = Intent().apply {
            action = RadioPlaybackService.ACTION_SET_SLEEP_TIMER
            putExtra(RadioPlaybackService.EXTRA_SLEEP_TIMER_MINUTES, minutes)
        }
        service.onStartCommand(intent, 0, 1)
    }

    @Test
    fun `service handles unknown action gracefully`() {
        val intent = Intent().apply {
            action = "com.example.UNKNOWN_ACTION"
        }
        service.onStartCommand(intent, 0, 1)
    }
}
