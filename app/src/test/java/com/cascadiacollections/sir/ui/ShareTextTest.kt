package com.cascadiacollections.sir.ui

import assertk.assertThat
import assertk.assertions.isEqualTo
import com.cascadiacollections.sir.RadioUiState
import com.cascadiacollections.sir.core.model.Station
import org.junit.Test

/** What the listen tab's Share button sends. */
class ShareTextTest {

    private val kexp = Station(id = "kexp", name = "KEXP", url = "https://k")

    @Test
    fun `a playing track is shared as title and artist`() {
        val state = RadioUiState(
            isConnected = true,
            isPlaying = true,
            station = kexp,
            trackTitle = "Song",
            artist = "Band"
        )

        assertThat(state.shareContent()).isEqualTo(ShareContent.Track("Song — Band"))
    }

    @Test
    fun `with no track playing the station is shared, and not as now playing`() {
        val paused = RadioUiState(isConnected = true, station = kexp, trackTitle = "Last song")
        val noTrack = RadioUiState(isConnected = true, isPlaying = true, station = kexp)

        assertThat(paused.shareContent()).isEqualTo(ShareContent.StationOnly("KEXP"))
        assertThat(noTrack.shareContent()).isEqualTo(ShareContent.StationOnly("KEXP"))
    }

    @Test
    fun `with no station chosen the app is shared`() {
        assertThat(RadioUiState().shareContent()).isEqualTo(ShareContent.App)
    }
}
