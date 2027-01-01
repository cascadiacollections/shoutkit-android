package com.cascadiacollections.sir

import android.content.Intent
import android.media.audiofx.Equalizer
import android.os.Bundle
import android.os.Looper
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import androidx.test.core.app.ApplicationProvider
import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isFalse
import assertk.assertions.isNull
import assertk.assertions.isTrue
import com.cascadiacollections.sir.core.model.Station
import com.cascadiacollections.sir.core.persistence.SettingsRepository
import com.cascadiacollections.sir.core.playback.EqualizerCurves
import com.cascadiacollections.sir.core.playback.EqualizerPreset
import com.cascadiacollections.sir.core.playback.SleepTimerDuration
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkConstructor
import io.mockk.unmockkConstructor
import io.mockk.verifyOrder
import java.time.Duration
import kotlinx.coroutines.flow.first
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
 * [RadioPlaybackService] driven through what it persists: the station selection and the
 * sleep timer. DataStore does real IO on its own threads, so each check idles the main
 * looper (the service's scope) until the condition holds or a bounded wait runs out.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RadioPlaybackServiceSelectionTest {

    private val settings = SettingsRepository(ApplicationProvider.getApplicationContext())
    private var serviceController: ServiceController<RadioPlaybackService>? = null

    private val station = Station(id = "kexp", name = "KEXP", url = "https://example.invalid/kexp.mp3")

    @Before
    fun resetSettings() = runBlocking {
        settings.clearSelectedStation()
        settings.setSleepTimerDuration(SleepTimerDuration.OFF)
        settings.setSleepTimerFiresAt(0L)
        settings.setEqualizerPreset(EqualizerPreset.NORMAL)
    }

    @After
    fun tearDown() {
        serviceController?.destroy()
        idleMain()
        unmockkConstructor(Equalizer::class)
    }

    // --- choosing a station ---

    @Test
    fun `choosing the station that is already selected plays it again after a pause`() {
        val player = startService()
        runBlocking { settings.selectStation(station) }
        awaitTrue("first selection starts playback") { player.playWhenReady }

        player.pause()
        idleMain()
        // The same station again: My Stations, a shelf, or its sir://station link. Nothing
        // about the persisted selection changes, but the listener asked to hear it.
        runBlocking { settings.selectStation(station) }

        awaitTrue("re-selecting the paused station plays it") { player.playWhenReady }
    }

    @Test
    fun `re-selecting a station with an updated HLS flag updates the player MIME type`() {
        val player = startService()
        val progressive = Station(id = "jazz", name = "Jazz FM", url = "https://example.invalid/stream", hls = 0)
        val hls = progressive.copy(hls = 1)

        runBlocking { settings.selectStation(progressive) }
        awaitTrue("progressive station adopted") { player.currentMediaItem?.mediaId == progressive.url }
        assertThat(player.currentMediaItem?.localConfiguration?.mimeType).isNull()
        assertThat(
            player.currentMediaItem?.mediaMetadata?.extras?.getString(RadioPlaybackService.EXTRA_STREAM_MIME_TYPE)
        ).isNull()

        runBlocking { settings.selectStation(hls) }
        awaitTrue("HLS MIME type adopted") {
            player.currentMediaItem?.localConfiguration?.mimeType == MimeTypes.APPLICATION_M3U8
        }
        assertThat(
            player.currentMediaItem?.mediaMetadata?.extras?.getString(RadioPlaybackService.EXTRA_STREAM_MIME_TYPE)
        ).isEqualTo(MimeTypes.APPLICATION_M3U8)

        runBlocking { settings.selectStation(progressive) }
        awaitTrue("progressive MIME type restored") {
            player.currentMediaItem?.localConfiguration?.mimeType == null
        }
        assertThat(
            player.currentMediaItem?.mediaMetadata?.extras?.getString(RadioPlaybackService.EXTRA_STREAM_MIME_TYPE)
        ).isNull()
    }

    @Test
    fun `ACTION_PLAY rejoins an ended live stream on a fresh media source`() {
        startService()
        val service = checkNotNull(serviceController).get()
        val item = MediaItem.Builder().setMediaId(station.url).setUri(station.url).build()
        val endedPlayer = mockk<ExoPlayer>(relaxed = true) {
            every { playbackState } returns Player.STATE_ENDED
            every { playWhenReady } returns true
            every { currentMediaItem } returns item
        }
        val playerField = RadioPlaybackService::class.java.getDeclaredField("player")
        playerField.isAccessible = true
        val realPlayer = playerField.get(service) as ExoPlayer
        playerField.set(service, endedPlayer)

        try {
            startCommand(Intent().apply { action = RadioPlaybackService.ACTION_PLAY })
            verifyOrder {
                endedPlayer.stop()
                endedPlayer.setMediaItem(item, true)
                endedPlayer.prepare()
                endedPlayer.play()
            }
        } finally {
            playerField.set(service, realPlayer)
        }
    }

    // --- sleep timer ---

    @Test
    fun `a sleep timer that fires is no longer shown as set`() {
        val player = startService()
        runBlocking { settings.setSleepTimerDuration(SleepTimerDuration.FIFTEEN) }
        startCommand(sleepTimer(minutes = 15))
        awaitTrue("deadline persisted") { runBlocking { settings.sleepTimerFiresAt.first() } > 0L }
        player.play()
        idleMain()

        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMinutes(15).plusSeconds(1))

        assertThat(player.playWhenReady).isFalse()
        awaitTrue("deadline cleared") { runBlocking { settings.sleepTimerFiresAt.first() } == 0L }
        // The timer button and the Settings chips read this; 15 min would still look armed.
        awaitTrue("duration back to Off") {
            runBlocking { settings.sleepTimerDuration.first() } == SleepTimerDuration.OFF
        }
    }

    @Test
    fun `destroying the service ends its sleep timer`() {
        startService()
        runBlocking { settings.setSleepTimerDuration(SleepTimerDuration.THIRTY) }
        startCommand(sleepTimer(minutes = 30))
        awaitTrue("deadline persisted") { runBlocking { settings.sleepTimerFiresAt.first() } > 0L }

        serviceController?.destroy()
        serviceController = null

        // onDestroy cancels the timer; its persisted deadline must go too, or the next start
        // of the service restores a timer for playback that had already ended.
        awaitTrue("deadline cleared on destroy") { runBlocking { settings.sleepTimerFiresAt.first() } == 0L }
        assertThat(runBlocking { settings.sleepTimerDuration.first() }).isEqualTo(SleepTimerDuration.OFF)
    }

    @Test
    fun `a sleep timer ended by shutting down the service does not come back`() {
        startService()
        startCommand(sleepTimer(minutes = 30))
        awaitTrue("deadline persisted") { runBlocking { settings.sleepTimerFiresAt.first() } > 0L }
        serviceController?.destroy()
        awaitTrue("deadline cleared on destroy") { runBlocking { settings.sleepTimerFiresAt.first() } == 0L }

        // Intended: with nothing playing there is nothing to put to sleep. The next service
        // starts with no timer, so playback started later runs past the old deadline.
        val player = startService()
        player.play()
        idleMain()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMinutes(31))

        assertThat(player.playWhenReady, "still playing after the old deadline").isTrue()
        assertThat(runBlocking { settings.sleepTimerFiresAt.first() }).isEqualTo(0L)
    }

    @Test
    fun `a restored sleep timer keeps its deadline to the second`() {
        val firesAt = System.currentTimeMillis() + Duration.ofMinutes(10).plusSeconds(30).toMillis()
        runBlocking {
            settings.setSleepTimerDuration(SleepTimerDuration.FIFTEEN)
            settings.setSleepTimerFiresAt(firesAt)
        }
        val player = startService()
        idleMain()
        player.play()
        idleMain()

        // Whole minutes would re-arm it for 10:00 and fire half a minute early.
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMinutes(10).plusSeconds(20))
        assertThat(player.playWhenReady, "still playing before the deadline").isTrue()
        assertThat(runBlocking { settings.sleepTimerFiresAt.first() }).isEqualTo(firesAt)

        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(11))
        assertThat(player.playWhenReady, "paused at the deadline").isFalse()
    }

    // --- equalizer ---

    @Test
    fun `the saved equalizer preset is applied when the service starts`() {
        runBlocking { settings.setEqualizerPreset(EqualizerPreset.BASS_BOOST) }

        val levels = recordEqualizer()
        startService()

        val expected = EqualizerCurves.levelsFor(EqualizerPreset.BASS_BOOST, BANDS.toInt(), MIN_LEVEL, MAX_LEVEL)
        awaitTrue("preset applied") { levels.values.toList() == expected.toList() }
    }

    @Test
    fun `the saved custom equalizer curve is applied when the service starts`() {
        val gains = listOf(1f, 0.5f, 0f, -0.5f, -1f)
        runBlocking { settings.setEqualizerCustomBands(gains) }

        val levels = recordEqualizer()
        startService()

        val expected = EqualizerCurves.levelsForCustomBands(gains, BANDS.toInt(), MIN_LEVEL, MAX_LEVEL)
        awaitTrue("custom curve applied") { levels.values.toList() == expected.toList() }
    }

    @Test
    fun `a preset picked while the service starts is not undone by the saved one`() {
        runBlocking { settings.setEqualizerPreset(EqualizerPreset.BASS_BOOST) }

        val levels = recordEqualizer()
        val controller = Robolectric.buildService(RadioPlaybackService::class.java)
        serviceController = controller
        // Not create(), which runs the main looper: the saved preset must still be unread.
        controller.get().onCreate()
        controller.get().onStartCommand(
            Intent().apply {
                action = RadioPlaybackService.ACTION_SET_EQUALIZER
                putExtra(RadioPlaybackService.EXTRA_EQUALIZER_PRESET, EqualizerPreset.TREBLE.ordinal)
            },
            0,
            1
        )

        awaitTrue("picked preset saved") {
            runBlocking { settings.equalizerPreset.first() } == EqualizerPreset.TREBLE
        }
        val expected = EqualizerCurves.levelsFor(EqualizerPreset.TREBLE, BANDS.toInt(), MIN_LEVEL, MAX_LEVEL)
        assertThat(levels.values.toList()).isEqualTo(expected.toList())
    }

    // --- helpers ---

    /**
     * Records the levels set, by band, on the equalizer the service creates next.
     * Robolectric's own reports no bands.
     */
    private fun recordEqualizer(): Map<Short, Short> {
        val levels = sortedMapOf<Short, Short>()
        mockkConstructor(Equalizer::class)
        every { anyConstructed<Equalizer>().numberOfBands } returns BANDS
        every { anyConstructed<Equalizer>().bandLevelRange } returns shortArrayOf(MIN_LEVEL, MAX_LEVEL)
        every { anyConstructed<Equalizer>().setBandLevel(any(), any()) } answers { levels[firstArg()] = secondArg() }
        return levels
    }

    private fun startService(): Player {
        val controller = Robolectric.buildService(RadioPlaybackService::class.java).create()
        serviceController = controller
        idleMain()
        val service = controller.get()
        val session = checkNotNull(service.onGetSession(ownController(service.packageName)))
        return session.player
    }

    private fun startCommand(intent: Intent) {
        checkNotNull(serviceController).get().onStartCommand(intent, 0, 1)
        idleMain()
    }

    private fun sleepTimer(minutes: Int) = Intent().apply {
        action = RadioPlaybackService.ACTION_SET_SLEEP_TIMER
        putExtra(RadioPlaybackService.EXTRA_SLEEP_TIMER_MINUTES, minutes)
    }

    private fun ownController(packageName: String): MediaSession.ControllerInfo =
        MediaSession.ControllerInfo.createTestOnlyControllerInfo(packageName, 0, 0, 0, 0, false, Bundle.EMPTY, true)

    private fun idleMain() = shadowOf(Looper.getMainLooper()).idle()

    private fun awaitTrue(what: String, condition: () -> Boolean) {
        repeat(AWAIT_ATTEMPTS) {
            idleMain()
            if (condition()) return
            Thread.sleep(AWAIT_STEP_MS)
        }
        idleMain()
        assertThat(condition(), what).isTrue()
    }

    private companion object {
        const val AWAIT_ATTEMPTS = 200
        const val AWAIT_STEP_MS = 10L

        const val BANDS: Short = 5
        const val MIN_LEVEL: Short = -1500
        const val MAX_LEVEL: Short = 1500
    }
}
