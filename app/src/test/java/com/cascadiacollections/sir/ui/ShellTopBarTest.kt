package com.cascadiacollections.sir.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isFalse
import assertk.assertions.isTrue
import com.cascadiacollections.sir.RadioUiState
import com.cascadiacollections.sir.core.persistence.HeardTrack
import com.cascadiacollections.sir.ui.theme.SirTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The title bar's actions on each tab that has one, and when the mini player stands in for the card. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h914dp")
class ShellTopBarTest {

    @get:Rule
    val composeRule = createComposeRule()

    private var tab by mutableStateOf(SirTab.LISTEN)
    private var state by mutableStateOf(RadioUiState(isConnected = true))
    private var historyOpened = 0

    private fun setContent() {
        composeRule.setContent {
            SirTheme {
                ShellTopBar(
                    selectedTab = tab,
                    uiState = state,
                    showCast = false,
                    onShowTrackHistory = { historyOpened++ }
                )
            }
        }
    }

    @Test
    fun `Listen offers Share, the track history and the overflow, with nothing playing`() {
        setContent()

        composeRule.onNodeWithText("Listen").assertIsDisplayed()
        // Always there, so its neighbours do not move when a track starts or ends.
        composeRule.onNodeWithContentDescription("Share").assertIsDisplayed().assertIsEnabled()
        composeRule.onNodeWithContentDescription("Track history").assertIsDisplayed().assertIsNotEnabled()
        composeRule.onNodeWithContentDescription("More options").assertIsDisplayed().assertIsEnabled()
    }

    @Test
    fun `the track history opens once there is one`() {
        state = RadioUiState(isConnected = true, trackHistory = listOf(HeardTrack(title = "Song", artist = "Band")))
        setContent()

        composeRule.onNodeWithContentDescription("Track history").assertIsEnabled().performClick()

        assertThat(historyOpened).isEqualTo(1)
    }

    @Test
    fun `Library and Settings carry their title and no player actions`() {
        setContent()

        for (other in listOf(SirTab.LIBRARY, SirTab.SETTINGS)) {
            tab = other
            composeRule.waitForIdle()
            composeRule.onNodeWithContentDescription("Share").assertDoesNotExist()
            composeRule.onNodeWithContentDescription("Track history").assertDoesNotExist()
            composeRule.onNodeWithContentDescription("More options").assertDoesNotExist()
            composeRule.onNodeWithText(if (other == SirTab.LIBRARY) "Library" else "Settings").assertIsDisplayed()
        }
    }

    @Test
    fun `the mini player shows on every tab but Listen, and on Listen once its card is out of reach`() {
        for (other in listOf(SirTab.BROWSE, SirTab.LIBRARY, SirTab.SETTINGS)) {
            assertThat(showsMiniPlayer(other, listenPlayerOffScreen = false)).isTrue()
        }
        assertThat(showsMiniPlayer(SirTab.LISTEN, listenPlayerOffScreen = false)).isFalse()
        assertThat(showsMiniPlayer(SirTab.LISTEN, listenPlayerOffScreen = true)).isTrue()
    }
}
