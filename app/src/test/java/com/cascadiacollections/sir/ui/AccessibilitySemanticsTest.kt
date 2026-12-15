package com.cascadiacollections.sir.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasStateDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performScrollTo
import assertk.assertThat
import assertk.assertions.doesNotContain
import assertk.assertions.isNotNull
import com.cascadiacollections.sir.CastFeatureManager
import com.cascadiacollections.sir.CastModuleState
import com.cascadiacollections.sir.RadioUiState
import com.cascadiacollections.sir.core.model.Station
import com.cascadiacollections.sir.core.persistence.SettingsRepository
import com.cascadiacollections.sir.ui.theme.SirTheme
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * What TalkBack is given, checked through the semantics tree: one stop per row, labels on
 * every control, the playback state beside the play/pause action, and headings on section
 * titles.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h914dp")
class AccessibilitySemanticsTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val station = Station(id = "kexp", name = "Station A", url = "https://k", tags = "indie")

    private fun mergedText(matcher: SemanticsMatcher): List<String> =
        composeRule.onNode(matcher).fetchSemanticsNode().config
            .getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }

    @Test
    fun `a station row is one stop that does not read the monogram's initials`() {
        composeRule.setContent {
            SirTheme { StationRow(station = station, isPlaying = false, onPlay = {}) }
        }

        composeRule.onAllNodes(hasClickAction()).assertCountEquals(1)
        val text = mergedText(hasClickAction())
        assertThat(text).doesNotContain("SA")
        composeRule.onNode(hasClickAction()).assert(hasText("Station A"))
    }

    @Test
    fun `the mini player's toggle says what playback is doing`() {
        var state by mutableStateOf(
            RadioUiState(isConnected = true, isPlaying = true, station = station)
        )
        composeRule.setContent {
            SirTheme { MiniPlayer(state = state, onToggle = {}, onClick = {}) }
        }

        composeRule.onNodeWithContentDescription("Pause").assert(hasStateDescription("Now playing"))

        state = state.copy(isPlaying = false)
        composeRule.onNodeWithContentDescription("Play").assert(hasStateDescription("Paused"))
    }

    @Test
    fun `the Listen play button says what playback is doing`() {
        composeRule.setContent {
            SirTheme {
                ListenScreen(
                    state = RadioUiState(isConnected = true, isPlaying = true, station = station),
                    onToggle = {}
                )
            }
        }

        composeRule.onNodeWithContentDescription("Pause").assert(hasStateDescription("Now playing"))
    }

    @Test
    fun `a Top Tracks row is one stop that reads the play count in words`() {
        composeRule.setContent {
            SirTheme { TopTrackRow(title = "Song", artist = "Band", playCount = 3) }
        }

        composeRule.onAllNodesWithText("3×").assertCountEquals(0)
        composeRule.onNode(hasText("Song"))
            .assert(hasText("Band"))
            .assert(hasContentDescription("played 3 times"))
    }

    @Test
    fun `settings switches are labelled rows and section titles are headings`() {
        val castManager = mockk<CastFeatureManager>(relaxed = true) {
            every { moduleState } returns MutableStateFlow(CastModuleState.NotInstalled)
        }
        composeRule.setContent {
            SirTheme {
                SettingsContent(
                    settingsRepository = SettingsRepository(RuntimeEnvironment.getApplication()),
                    castFeatureManager = castManager
                )
            }
        }

        listOf("Pre-connect to favorite stations", "Loop finished broadcasts", "Enable Chromecast")
            .forEach { title ->
                composeRule.onNode(isToggleable() and hasText(title)).performScrollTo()
            }
        // No switch is its own, unnamed stop: every toggleable node carries a title.
        composeRule.onAllNodes(isToggleable() and !hasText("", substring = true))
            .assertCountEquals(0)

        listOf("Sleep Timer", "Equalizer", "Playback", "Privacy", "About").forEach { heading ->
            composeRule.onNode(hasText(heading) and isHeading()).performScrollTo()
        }
    }

    @Test
    fun `each equalizer slider is named after its band`() {
        val castManager = mockk<CastFeatureManager>(relaxed = true) {
            every { moduleState } returns MutableStateFlow(CastModuleState.Unavailable)
        }
        composeRule.setContent {
            SirTheme {
                SettingsContent(
                    settingsRepository = SettingsRepository(RuntimeEnvironment.getApplication()),
                    castFeatureManager = castManager
                )
            }
        }

        listOf("Bass", "Low-Mid", "Mid", "High-Mid", "Treble").forEach { band ->
            val node = composeRule.onNodeWithContentDescription(band).fetchSemanticsNode()
            assertThat(node.config.getOrNull(SemanticsActions.SetProgress)).isNotNull()
        }
        // The visible band names are not read a second time.
        composeRule.onAllNodes(hasText("Bass")).assertCountEquals(0)
    }
}
