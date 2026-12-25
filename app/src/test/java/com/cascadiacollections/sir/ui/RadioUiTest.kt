package com.cascadiacollections.sir.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.TextLayoutResult
import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isNotEqualTo
import assertk.assertions.isTrue
import com.cascadiacollections.sir.RadioUiState
import com.cascadiacollections.sir.core.model.Station
import com.cascadiacollections.sir.core.playback.SleepTimerDuration
import com.cascadiacollections.sir.core.playback.StreamFailure
import com.cascadiacollections.sir.ui.theme.SirTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Compose UI tests for [RadioUi].
 * Validates rendering for different playback states.
 */
// A phone-sized window, so the whole Now Playing column is on screen without scrolling.
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h914dp")
class RadioUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `displays station name when idle`() {
        composeRule.setContent {
            SirTheme {
                RadioUi(
                    modifier = Modifier.fillMaxSize(),
                    isConnected = true,
                    isPlaying = false,
                    isBuffering = false,
                    onToggle = {}
                )
            }
        }
        composeRule.onNodeWithText("Shoutkit").assertIsDisplayed()
    }

    @Test
    fun `displays play icon when not playing`() {
        composeRule.setContent {
            SirTheme {
                RadioUi(
                    modifier = Modifier.fillMaxSize(),
                    isConnected = true,
                    isPlaying = false,
                    isBuffering = false,
                    onToggle = {}
                )
            }
        }
        composeRule.onNodeWithContentDescription("Play").assertIsDisplayed()
    }

    @Test
    fun `displays pause icon when playing`() {
        composeRule.setContent {
            SirTheme {
                RadioUi(
                    modifier = Modifier.fillMaxSize(),
                    isConnected = true,
                    isPlaying = true,
                    isBuffering = false,
                    onToggle = {}
                )
            }
        }
        composeRule.onNodeWithContentDescription("Pause").assertIsDisplayed()
    }

    @Test
    fun `shows connecting badge when not connected`() {
        composeRule.setContent {
            SirTheme {
                RadioUi(
                    modifier = Modifier.fillMaxSize(),
                    isConnected = false,
                    isPlaying = false,
                    isBuffering = false,
                    onToggle = {}
                )
            }
        }
        composeRule.onNodeWithText("Connecting…").assertIsDisplayed()
    }

    @Test
    fun `shows connecting badge and cancel action when buffering`() {
        composeRule.setContent {
            SirTheme {
                RadioUi(
                    modifier = Modifier.fillMaxSize(),
                    isConnected = true,
                    isPlaying = false,
                    isBuffering = true,
                    onToggle = {}
                )
            }
        }
        composeRule.onNodeWithText("Connecting…").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Cancel connection").assertIsDisplayed()
    }

    @Test
    fun `untyped error shows the generic stream error copy and a retry action`() {
        composeRule.setContent {
            SirTheme {
                RadioUi(
                    modifier = Modifier.fillMaxSize(),
                    isConnected = true,
                    isPlaying = false,
                    isBuffering = false,
                    isError = true,
                    onToggle = {}
                )
            }
        }
        composeRule.onNodeWithText("Stream error").assertIsDisplayed()
        composeRule.onNodeWithText("The stream stopped unexpectedly. Tap to retry.").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Retry").assertIsDisplayed()
    }

    @Test
    fun `shows reconnecting when error and buffering`() {
        composeRule.setContent {
            SirTheme {
                RadioUi(
                    modifier = Modifier.fillMaxSize(),
                    isConnected = true,
                    isPlaying = false,
                    isBuffering = true,
                    isError = true,
                    onToggle = {}
                )
            }
        }
        composeRule.onNodeWithText("Reconnecting…").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Cancel connection").assertIsDisplayed()
    }

    @Test
    fun `typed failures use ShoutKit copy`() {
        val cases = listOf(
            StreamFailure.NoNetwork to ("No connection" to "No internet connection. Check your network and try again."),
            StreamFailure.StationUnavailable(404) to
                ("Unavailable" to "This station isn't available right now. Try another station."),
            StreamFailure.Unplayable to ("Stream error" to "The stream stopped unexpectedly. Tap to retry."),
            StreamFailure.Stalled to ("Stream stalled" to "The stream stopped responding. Tap to retry.")
        )
        var failure by mutableStateOf<StreamFailure?>(null)
        composeRule.setContent {
            SirTheme {
                ListenScreen(
                    state = RadioUiState(isConnected = true, failure = failure),
                    onToggle = {}
                )
            }
        }
        cases.forEach { (typed, copy) ->
            failure = typed
            composeRule.onNodeWithText(copy.first).assertIsDisplayed()
            composeRule.onNodeWithText(copy.second).assertIsDisplayed()
        }
    }

    @Test
    fun `shows station name and genre when nothing is resolved`() {
        composeRule.setContent {
            SirTheme {
                ListenScreen(
                    state = RadioUiState(
                        isConnected = true,
                        isPlaying = true,
                        station = Station(id = "kexp", name = "KEXP", url = "https://k", tags = "indie,rock")
                    ),
                    onToggle = {}
                )
            }
        }
        composeRule.onNodeWithText("KEXP").assertIsDisplayed()
        composeRule.onNodeWithText("Indie").assertIsDisplayed()
        composeRule.onNodeWithText("Live").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Pause").assertIsDisplayed()
    }

    @Test
    fun `falls back to live radio for the app's own stream and disables the heart`() {
        composeRule.setContent {
            SirTheme {
                ListenScreen(state = RadioUiState(isConnected = true), onToggle = {})
            }
        }
        composeRule.onNodeWithText("Shoutkit").assertIsDisplayed()
        composeRule.onNodeWithText("Live radio").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Favorite").assertIsNotEnabled()
    }

    @Test
    fun `heart toggles a directory station and announces its state`() {
        var toggled = false
        composeRule.setContent {
            SirTheme {
                ListenScreen(
                    state = RadioUiState(
                        isConnected = true,
                        station = Station(id = "a", name = "A", url = "https://a"),
                        isFavorite = true
                    ),
                    onToggleFavorite = { toggled = true },
                    onToggle = {}
                )
            }
        }
        composeRule.onNodeWithContentDescription("Favorite")
            .assertIsEnabled()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Saved to favorites"))
            .performClick()
        assertThat(toggled).isTrue()
    }

    @Test
    fun `the overflow always opens, and its Apple Music entry waits for a track page`() {
        var url by mutableStateOf<String?>(null)
        composeRule.setContent {
            SirTheme {
                NowPlayingOverflow(trackViewUrl = url)
            }
        }
        composeRule.onNodeWithContentDescription("More options").assertIsEnabled().performClick()
        composeRule.onNodeWithText("Open in Apple Music").assertIsNotEnabled()
        url = "https://music.apple.com/us/album/x"
        composeRule.onNodeWithText("Open in Apple Music").assertIsEnabled()
        composeRule.onNodeWithText("Open in Apple Music").assertIsDisplayed()
    }

    @Test
    fun `shows track title and artist when playing with metadata`() {
        composeRule.setContent {
            SirTheme {
                RadioUi(
                    modifier = Modifier.fillMaxSize(),
                    isConnected = true,
                    isPlaying = true,
                    isBuffering = false,
                    trackTitle = "Sweet Home Alabama",
                    artist = "Lynyrd Skynyrd",
                    onToggle = {}
                )
            }
        }
        composeRule.onNodeWithText("Sweet Home Alabama — Lynyrd Skynyrd").assertIsDisplayed()
    }

    @Test
    fun `shows sleep timer label when present`() {
        composeRule.setContent {
            SirTheme {
                RadioUi(
                    modifier = Modifier.fillMaxSize(),
                    isConnected = true,
                    isPlaying = true,
                    isBuffering = false,
                    sleepTimerLabel = "Sleep in 30m",
                    onToggle = {}
                )
            }
        }
        composeRule.onNodeWithText("Sleep in 30m").assertIsDisplayed()
    }

    private fun textColor(text: String): Color {
        val layout = mutableListOf<TextLayoutResult>()
        // Unmerged: the name and the track are one merged node, whose layout is the name's.
        val node = composeRule.onNodeWithText(text, useUnmergedTree = true).fetchSemanticsNode()
        val _ = node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(layout)
        return layout.single().layoutInput.style.color
    }

    @Test
    fun `the sleep countdown is as dark as the track line on the live card`() {
        var onLiveCard = Color.Unspecified
        var grey = Color.Unspecified
        composeRule.setContent {
            SirTheme {
                onLiveCard = MaterialTheme.colorScheme.onPrimaryContainer
                grey = MaterialTheme.colorScheme.onSurfaceVariant
                RadioUi(
                    modifier = Modifier.fillMaxSize(),
                    isConnected = true,
                    isPlaying = true,
                    isBuffering = false,
                    trackTitle = "Sweet Home Alabama",
                    artist = "Lynyrd Skynyrd",
                    sleepTimerLabel = "Sleep in 30m",
                    onToggle = {}
                )
            }
        }

        // The grey that reads on the plain card is 3.5 to 1 on the live card's tint.
        assertThat(onLiveCard).isNotEqualTo(grey)
        assertThat(textColor("Sleep in 30m")).isEqualTo(onLiveCard)
        assertThat(textColor("Sweet Home Alabama — Lynyrd Skynyrd")).isEqualTo(onLiveCard)
    }

    @Test
    fun `the sleep countdown is grey on the plain card`() {
        var grey = Color.Unspecified
        composeRule.setContent {
            SirTheme {
                grey = MaterialTheme.colorScheme.onSurfaceVariant
                RadioUi(
                    modifier = Modifier.fillMaxSize(),
                    isConnected = true,
                    isPlaying = false,
                    isBuffering = false,
                    sleepTimerLabel = "Sleep in 30m",
                    onToggle = {}
                )
            }
        }

        assertThat(textColor("Sleep in 30m")).isEqualTo(grey)
    }

    @Test
    fun `settings button visible when showSettingsButton is true`() {
        composeRule.setContent {
            SirTheme {
                RadioUi(
                    modifier = Modifier.fillMaxSize(),
                    isConnected = true,
                    isPlaying = false,
                    isBuffering = false,
                    showSettingsButton = true,
                    onSettingsClick = {},
                    onToggle = {}
                )
            }
        }
        composeRule.onNodeWithContentDescription("Settings").assertIsDisplayed()
    }

    @Test
    fun `onToggle callback fires when FAB clicked`() {
        var toggled = false
        composeRule.setContent {
            SirTheme {
                RadioUi(
                    modifier = Modifier.fillMaxSize(),
                    isConnected = true,
                    isPlaying = false,
                    isBuffering = false,
                    onToggle = { toggled = true }
                )
            }
        }
        composeRule.onNodeWithContentDescription("Play").performClick()
        assertThat(toggled).isTrue()
    }

    @Test
    fun `the sleep timer beside play offers the durations and reports the pick`() {
        var picked: SleepTimerDuration? = null
        composeRule.setContent {
            SirTheme {
                ListenScreen(
                    state = RadioUiState(isConnected = true),
                    onSleepTimer = { picked = it },
                    onToggle = {}
                )
            }
        }

        composeRule.onNodeWithContentDescription("Sleep Timer").performClick()
        composeRule.onNodeWithText("30 minutes").performClick()

        assertThat(picked).isEqualTo(SleepTimerDuration.THIRTY)
    }
}
