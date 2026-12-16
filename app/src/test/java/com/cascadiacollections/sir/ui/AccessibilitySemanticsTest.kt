package com.cascadiacollections.sir.ui

import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasStateDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.dp
import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.doesNotContain
import assertk.assertions.isEqualTo
import assertk.assertions.isNotNull
import assertk.assertions.isTrue
import com.cascadiacollections.sir.CastFeatureManager
import com.cascadiacollections.sir.CastModuleState
import com.cascadiacollections.sir.PlaybackStatus
import com.cascadiacollections.sir.R
import com.cascadiacollections.sir.RadioBrowserUiState
import com.cascadiacollections.sir.RadioBrowserViewModel
import com.cascadiacollections.sir.RadioUiState
import com.cascadiacollections.sir.SearchPhase
import com.cascadiacollections.sir.SearchUiState
import com.cascadiacollections.sir.core.model.Station
import com.cascadiacollections.sir.core.persistence.SettingsRepository
import com.cascadiacollections.sir.core.playback.StreamFailure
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

    @Test
    fun `each equalizer slider has a 48 dp touch target`() {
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

        val bands = listOf("Bass", "Low-Mid", "Mid", "High-Mid", "Treble")
        bands.forEach { band ->
            composeRule.onNodeWithContentDescription(band).assertHeightIsAtLeast(48.dp)
        }
        // The rows stay 48 dp apart, as before: the target grew inside the space Slider
        // already reserved, not by pushing the section taller.
        val tops = bands.map { composeRule.onNodeWithContentDescription(it).getBoundsInRoot().top }
        assertThat(tops.zipWithNext { upper, lower -> lower - upper }.distinct()).containsExactly(48.dp)
    }

    @Test
    fun `after a failure the mini player's Retry says what went wrong, not Paused`() {
        var state by mutableStateOf(
            RadioUiState(isConnected = true, station = station, failure = StreamFailure.Transient)
        )
        composeRule.setContent {
            SirTheme { MiniPlayer(state = state, onToggle = {}, onClick = {}) }
        }

        composeRule.onNodeWithContentDescription("Retry").assert(hasStateDescription("Stream error"))

        state = state.copy(failure = StreamFailure.NoNetwork)
        composeRule.onNodeWithContentDescription("Retry").assert(hasStateDescription("No connection"))
    }

    @Test
    fun `after an unclassified player error the Listen Retry reads Stream error`() {
        composeRule.setContent {
            SirTheme {
                ListenScreen(
                    state = RadioUiState(isConnected = true, isError = true, station = station),
                    onToggle = {}
                )
            }
        }

        composeRule.onNodeWithContentDescription("Retry").assert(hasStateDescription("Stream error"))
    }

    @Test
    fun `Library's way back to the default stream does not name the old brand`() {
        val viewModel = mockk<RadioBrowserViewModel>(relaxed = true) {
            every { uiState } returns MutableStateFlow(
                RadioBrowserUiState(recentStations = listOf(station), selectedStationId = "kexp")
            )
        }
        composeRule.setContent {
            SirTheme {
                LibraryScreen(
                    settingsRepository = SettingsRepository(RuntimeEnvironment.getApplication()),
                    viewModel = viewModel
                )
            }
        }

        composeRule.onNodeWithText("Back to default stream").performScrollTo().assertHasClickAction()
        composeRule.onAllNodes(hasText("SIR", substring = true)).assertCountEquals(0)
    }

    @Test
    @Config(qualifiers = "zh-rCN")
    fun `the Chinese default-stream button does not name the old brand either`() {
        val label = RuntimeEnvironment.getApplication().getString(R.string.play_default_stream)
        assertThat(label).isEqualTo("返回默认直播流")
    }

    @Test
    fun `a failed station's row says what went wrong, not Paused`() {
        var failure: StreamFailure? by mutableStateOf(StreamFailure.NoNetwork)
        composeRule.setContent {
            SirTheme {
                StationRow(
                    station = station,
                    isPlaying = true,
                    onPlay = {},
                    playback = PlaybackStatus.FAILED,
                    failure = failure
                )
            }
        }

        composeRule.onNode(hasClickAction()).assert(hasText("No connection"))
        composeRule.onAllNodesWithText("Paused").assertCountEquals(0)

        // A bare player error with no classification reads as the generic error.
        failure = null
        composeRule.onNode(hasClickAction()).assert(hasText("Stream error"))
    }

    @Test
    fun `a selected Browse result says what went wrong after a failure`() {
        composeRule.setContent {
            SirTheme {
                BrowseContent(
                    state = SearchUiState(query = "station", phase = SearchPhase.Results(listOf(station))),
                    savedStationIds = emptySet(),
                    selectedStationId = "kexp",
                    onQueryChange = {},
                    onSubmit = {},
                    onSelectGenre = {},
                    onFiltersChange = {},
                    onRetry = {},
                    onPlay = {},
                    onToggleSaved = { _, _ -> },
                    playbackStatus = PlaybackStatus.FAILED,
                    playbackFailure = StreamFailure.StationUnavailable(responseCode = 404)
                )
            }
        }

        composeRule.onNodeWithText("Unavailable").assertExists()
        composeRule.onAllNodesWithText("Paused").assertCountEquals(0)
    }

    @Test
    fun `Library's selected row says what went wrong after a failure`() {
        val viewModel = mockk<RadioBrowserViewModel>(relaxed = true) {
            every { uiState } returns MutableStateFlow(
                RadioBrowserUiState(recentStations = listOf(station), selectedStationId = "kexp")
            )
        }
        composeRule.setContent {
            SirTheme {
                LibraryScreen(
                    settingsRepository = SettingsRepository(RuntimeEnvironment.getApplication()),
                    playbackStatus = PlaybackStatus.FAILED,
                    playbackFailure = StreamFailure.Stalled,
                    viewModel = viewModel
                )
            }
        }

        composeRule.onNodeWithText("Stream stalled").performScrollTo()
        composeRule.onAllNodesWithText("Paused").assertCountEquals(0)
    }

    @Test
    fun `the debug stream override's default preset does not name the old brand`() {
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

        // Debug builds only; unit tests run against the debug variant.
        composeRule.onNodeWithText("Default stream").performScrollTo()
        composeRule.onAllNodes(hasText("SIR", substring = true)).assertCountEquals(0)
    }

    @Test
    @Config(qualifiers = "zh-rCN")
    fun `the Chinese default preset does not name the old brand either`() {
        val label = RuntimeEnvironment.getApplication().getString(R.string.stream_override_default)
        assertThat(label).isEqualTo("默认直播流")
    }

    @Test
    fun `each equalizer slider reads where it sits as a percentage, not the raw gain`() {
        composeRule.setContent {
            SirTheme {
                EqualizerBandSliders(
                    gains = listOf(0f, 0.5f, -1f, 1f, 0.137f),
                    onGainsChange = {},
                    onGainsSettled = {}
                )
            }
        }

        mapOf("Bass" to "50%", "Low-Mid" to "75%", "Mid" to "0%", "High-Mid" to "100%", "Treble" to "57%")
            .forEach { (band, state) ->
                composeRule.onNodeWithContentDescription(band).assert(hasStateDescription(state))
            }
    }

    @Test
    fun `TalkBack's swipes on an equalizer slider step by 5 percent and save the new value`() {
        var gains by mutableStateOf(listOf(0f, 0f, 0f, 0f, 0.137f))
        val settled = mutableListOf<List<Float>>()
        lateinit var view: View
        composeRule.setContent {
            view = LocalView.current
            SirTheme {
                EqualizerBandSliders(
                    gains = gains,
                    onGainsChange = { gains = it },
                    onGainsSettled = { settled += it }
                )
            }
        }

        // Through the platform node, as TalkBack sees it: the state, and its swipe up.
        val provider = view.accessibilityNodeProvider
        val bass = composeRule.onNodeWithContentDescription("Bass").fetchSemanticsNode().id
        assertThat(provider.createAccessibilityNodeInfo(bass)?.stateDescription?.toString()).isEqualTo("50%")
        assertThat(provider.performAction(bass, AccessibilityNodeInfo.ACTION_SCROLL_FORWARD, null)).isTrue()
        composeRule.waitForIdle()

        assertThat(gains[0]).isEqualTo(0.1f)
        // The saved gains are the new ones, not the ones from before the swipe.
        assertThat(settled.last()).isEqualTo(listOf(0.1f, 0f, 0f, 0f, 0.137f))
        composeRule.onNodeWithContentDescription("Bass").assert(hasStateDescription("55%"))
        assertThat(provider.createAccessibilityNodeInfo(bass)?.stateDescription?.toString()).isEqualTo("55%")

        // From a dragged-to value, a step lands back on the 5 % grid, so flat is reachable.
        composeRule.onNodeWithContentDescription("Treble")
            .performSemanticsAction(SemanticsActions.SetProgress) { assertThat(it(0.137f - 0.1f)).isTrue() }
        assertThat(gains[4]).isEqualTo(0f)
        composeRule.onNodeWithContentDescription("Treble").assert(hasStateDescription("50%"))
    }
}
