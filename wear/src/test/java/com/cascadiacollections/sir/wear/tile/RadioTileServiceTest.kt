package com.cascadiacollections.sir.wear.tile

import android.content.Context
import androidx.media3.session.MediaController
import androidx.wear.protolayout.LayoutElementBuilders
import androidx.wear.tiles.RequestBuilders
import androidx.wear.tiles.TileBuilders
import assertk.assertThat
import assertk.assertions.contains
import assertk.assertions.doesNotContain
import assertk.assertions.isNull
import com.cascadiacollections.sir.core.model.Station
import com.cascadiacollections.sir.core.model.WatchStationPayload
import com.cascadiacollections.sir.core.model.WatchStationSync
import com.cascadiacollections.sir.wear.R
import com.cascadiacollections.sir.wear.sync.WatchStationStore
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.SettableFuture
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkConstructor
import io.mockk.unmockkConstructor
import java.util.concurrent.TimeUnit
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Verifies [RadioTileService] omits the "Play <station>" shortcut when the synced `last`
 * station in [WatchStationStore] is unplayable (blank stream URL).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RadioTileServiceTest {

    private lateinit var store: WatchStationStore

    @Before
    fun setUp() {
        val context = RuntimeEnvironment.getApplication()
        context.getSharedPreferences("watch_stations", Context.MODE_PRIVATE).edit().clear().commit()
        store = WatchStationStore.from(context)
    }

    @Test
    fun `onTileRequest omits play last action when saved last station is unplayable`() {
        store.save(
            WatchStationSync.encode(
                WatchStationPayload(last = Station(id = "dead", name = "Dead Station", url = ""))
            )
        )

        val root = requestTileRoot()
        val texts = collectTexts(root)
        val playLast = findPlayLastElement(root)

        assertThat(texts).doesNotContain("Play Dead Station")
        assertThat(playLast).isNull()
    }

    @Test
    fun `onTileRequest shows play last action when saved last station is playable`() {
        store.save(
            WatchStationSync.encode(
                WatchStationPayload(
                    last = Station(id = "kexp", name = "KEXP", url = "https://stream.example/kexp.mp3")
                )
            )
        )

        val service = Robolectric.buildService(RadioTileService::class.java).create().get()
        val texts = collectTexts(requestTileRoot())

        assertThat(texts).contains(service.getString(R.string.play_station, "KEXP"))
    }

    private fun requestTileRoot(): LayoutElementBuilders.Column {
        mockkConstructor(MediaController.Builder::class)
        try {
            val future = SettableFuture.create<MediaController>()
            val ctrl = mockk<MediaController>(relaxed = true)
            every { anyConstructed<MediaController.Builder>().buildAsync() } returns future
            future.set(ctrl)

            val service = Robolectric.buildService(RadioTileService::class.java).create().get()
            val method = RadioTileService::class.java.getDeclaredMethod(
                "onTileRequest",
                RequestBuilders.TileRequest::class.java
            ).apply { isAccessible = true }

            @Suppress("UNCHECKED_CAST")
            val tileFuture = method.invoke(
                service,
                RequestBuilders.TileRequest.Builder().build()
            ) as ListenableFuture<TileBuilders.Tile>
            val tile = tileFuture.get(TIMEOUT_SECONDS, TimeUnit.SECONDS)
            return tile.tileTimeline?.timelineEntries?.single()?.layout?.root as LayoutElementBuilders.Column
        } finally {
            unmockkConstructor(MediaController.Builder::class)
        }
    }

    private fun collectTexts(element: LayoutElementBuilders.LayoutElement): List<String> = when (element) {
        is LayoutElementBuilders.Text -> listOfNotNull(element.text?.value)
        is LayoutElementBuilders.Column -> element.contents.flatMap(::collectTexts)
        else -> emptyList()
    }

    private fun findPlayLastElement(element: LayoutElementBuilders.LayoutElement): LayoutElementBuilders.Text? =
        when (element) {
            is LayoutElementBuilders.Text -> element.takeIf { it.modifiers?.clickable?.id == "play_last" }
            is LayoutElementBuilders.Column -> element.contents.firstNotNullOfOrNull(::findPlayLastElement)
            else -> null
        }

    private companion object {
        const val TIMEOUT_SECONDS = 5L
    }
}
