package com.cascadiacollections.sir.wear

import android.content.Context
import android.os.Looper
import androidx.media3.common.Player
import androidx.wear.watchface.complications.data.ComplicationType
import androidx.wear.watchface.complications.data.ShortTextComplicationData
import androidx.wear.watchface.complications.datasource.ComplicationRequest
import assertk.assertThat
import assertk.assertions.isEqualTo
import com.cascadiacollections.sir.core.model.Station
import com.cascadiacollections.sir.core.model.WatchStationPayload
import com.cascadiacollections.sir.core.model.WatchStationSync
import com.cascadiacollections.sir.core.playback.StreamConfig
import com.cascadiacollections.sir.wear.complication.PlayLastComplicationService
import com.cascadiacollections.sir.wear.sync.WatchStationStore
import io.mockk.mockk
import java.time.Duration
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Verifies "Play last" on Wear falls back to the built-in stream when the synced `last`
 * station in [WatchStationStore] is unplayable (blank stream URL).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class WearPlayLastTest {

    private lateinit var store: WatchStationStore

    @Before
    fun setUp() {
        val context = RuntimeEnvironment.getApplication()
        context.getSharedPreferences("watch_stations", Context.MODE_PRIVATE).edit().clear().commit()
        store = WatchStationStore.from(context)
    }

    @Test
    fun `ACTION_PLAY_LAST falls back to default stream when saved last station is unplayable`() {
        store.save(
            WatchStationSync.encode(
                WatchStationPayload(last = Station(id = "dead", name = "Dead Station", url = ""))
            )
        )
        val controller = Robolectric.buildService(WearPlaybackService::class.java).create()
        val service = controller.get()
        try {
            val player: Player = checkNotNull(service.onGetSession(mockk(relaxed = true))).player
            service.onStartCommand(WearPlaybackService.playLastIntent(service), 0, 1)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(IDLE_MS))

            assertThat(player.currentMediaItem?.mediaId).isEqualTo(WearStations.DEFAULT_STATION_ID)
            assertThat(player.currentMediaItem?.localConfiguration?.uri?.toString())
                .isEqualTo(StreamConfig.DEFAULT_STREAM_URL)
        } finally {
            controller.destroy()
        }
    }

    @Test
    fun `PlayLastComplicationService falls back to default station name when last station is unplayable`() =
        runBlocking {
            store.save(
                WatchStationSync.encode(
                    WatchStationPayload(last = Station(id = "dead", name = "Dead", url = ""))
                )
            )
            val service = Robolectric.buildService(PlayLastComplicationService::class.java).create().get()
            val request = ComplicationRequest(
                complicationInstanceId = 1,
                complicationType = ComplicationType.SHORT_TEXT,
                immediateResponseRequired = false
            )

            val data = service.onComplicationRequest(request) as ShortTextComplicationData
            val expected = WearStations.abbreviate(service.getString(R.string.station_name))
            assertThat(data.text.getTextAt(service.resources, java.time.Instant.EPOCH).toString())
                .isEqualTo(expected)
        }

    private companion object {
        const val IDLE_MS = 100L
    }
}
