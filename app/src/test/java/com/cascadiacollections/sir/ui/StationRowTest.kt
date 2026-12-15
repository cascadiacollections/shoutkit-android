package com.cascadiacollections.sir.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import coil3.ImageLoader
import coil3.compose.setSingletonImageLoaderFactory
import coil3.request.ErrorResult
import coil3.test.FakeImageLoaderEngine
import com.cascadiacollections.sir.PlaybackStatus
import com.cascadiacollections.sir.core.model.Station
import com.cascadiacollections.sir.ui.theme.SirTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class StationRowTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val stationWithoutArtwork =
        Station(id = "a", name = "Station A", url = "https://example.com/a")
    private val stationWithArtwork = stationWithoutArtwork.copy(favicon = "https://example.com/a.png")

    @Test
    fun `a station without artwork falls back to the monogram`() {
        composeRule.setContent {
            SirTheme { StationRow(station = stationWithoutArtwork, isPlaying = false, onPlay = {}) }
        }

        composeRule.onNodeWithText("Station A").assertIsDisplayed()
        composeRule.onNodeWithTag(STATION_MONOGRAM_TAG, useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun `a station with an artwork URL still renders without crashing`() {
        composeRule.setContent {
            SirTheme { StationRow(station = stationWithArtwork, isPlaying = false, onPlay = {}) }
        }

        composeRule.onNodeWithText("Station A").assertIsDisplayed()
    }

    @Test
    fun `a failing artwork load falls back to the monogram`() {
        // A real ImageLoader (not SirTheme's), wired to an engine that always fails, so
        // the fallback is exercised deterministically rather than depending on an
        // actual network request's timing.
        val failingEngine = FakeImageLoaderEngine.Builder()
            .default { chain ->
                ErrorResult(
                    image = null,
                    request = chain.request,
                    throwable = RuntimeException("boom")
                )
            }
            .build()

        composeRule.setContent {
            setSingletonImageLoaderFactory { context ->
                ImageLoader.Builder(context).components { add(failingEngine) }.build()
            }
            MaterialTheme {
                StationRow(station = stationWithArtwork, isPlaying = false, onPlay = {})
            }
        }

        composeRule.onNodeWithTag(STATION_MONOGRAM_TAG, useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun `a blank artwork URL is treated the same as no artwork`() {
        composeRule.setContent {
            SirTheme {
                StationRow(station = stationWithoutArtwork.copy(favicon = "   "), isPlaying = false, onPlay = {
                })
            }
        }

        composeRule.onNodeWithTag(STATION_MONOGRAM_TAG, useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun `the subtitle is genre and bitrate, without the station name again`() {
        val station = stationWithoutArtwork.copy(tags = "rock,indie", codec = "MP3", bitrate = 128)
        composeRule.setContent {
            SirTheme { StationRow(station = station, isPlaying = false, onPlay = {}) }
        }

        composeRule.onNodeWithText("Station A").assertIsDisplayed()
        composeRule.onNodeWithText("Rock · 128 kbps").assertIsDisplayed()
    }

    @Test
    fun `the selected station keeps its artwork and says now playing`() {
        composeRule.setContent {
            SirTheme { StationRow(station = stationWithoutArtwork, isPlaying = true, onPlay = {}) }
        }

        composeRule.onNodeWithTag(STATION_MONOGRAM_TAG, useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithText("Now playing").assertIsDisplayed()
    }

    @Test
    fun `the selected station says paused when nothing is sounding`() {
        composeRule.setContent {
            SirTheme {
                StationRow(
                    station = stationWithoutArtwork,
                    isPlaying = true,
                    playback = PlaybackStatus.IDLE,
                    onPlay = {}
                )
            }
        }

        composeRule.onNodeWithText("Paused").assertIsDisplayed()
        composeRule.onNodeWithText("Now playing").assertDoesNotExist()
    }

    @Test
    fun `the selected station says connecting while its stream starts`() {
        composeRule.setContent {
            SirTheme {
                StationRow(
                    station = stationWithoutArtwork,
                    isPlaying = true,
                    playback = PlaybackStatus.CONNECTING,
                    onPlay = {}
                )
            }
        }

        composeRule.onNodeWithText("Connecting…").assertIsDisplayed()
        composeRule.onNodeWithText("Paused").assertDoesNotExist()
    }
}
