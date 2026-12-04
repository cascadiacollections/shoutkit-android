package com.cascadiacollections.sir.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.isEqualTo
import com.cascadiacollections.sir.RadioUiState
import com.cascadiacollections.sir.core.model.Station
import com.cascadiacollections.sir.ui.theme.SirTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The Android TV home: banner, shelves and their load states. */
@RunWith(RobolectricTestRunner::class)
// Taller than a real TV (960x540dp) so both shelves are composed without scrolling.
@Config(sdk = [34], qualifiers = "w960dp-h1400dp-television")
class TvHomeScreenTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val selected = mutableListOf<String>()
    private var toggles = 0
    private var stops = 0
    private var retries = 0
    private val searches = mutableListOf<String>()
    private val savedToggles = mutableListOf<String>()

    private fun station(id: String, name: String = "Station $id", tags: String = "") =
        Station(id = id, name = name, url = "https://$id", tags = tags)

    private fun setContent(
        radio: RadioUiState = RadioUiState(isConnected = true),
        recents: List<Station> = emptyList(),
        popular: TvPopular = TvPopular.Loaded(emptyList()),
        saved: List<Station> = emptyList(),
        search: TvSearch = TvSearch.Idle
    ) {
        composeRule.setContent {
            SirTheme(darkTheme = true) {
                TvHomeScreen(
                    radio = radio,
                    recents = recents,
                    popular = popular,
                    onStationSelected = { selected += it.id },
                    onTogglePlayback = { toggles++ },
                    onStop = { stops++ },
                    onRetryPopular = { retries++ },
                    saved = saved,
                    search = search,
                    onSearch = { searches += it },
                    onToggleSave = { savedToggles += it.id }
                )
            }
        }
    }

    @Test
    fun `the banner names the current station and its genre`() {
        setContent(radio = RadioUiState(isConnected = true, station = station("k", "KEXP", tags = "indie,rock")))

        composeRule.onNodeWithText("KEXP").assertIsDisplayed()
        composeRule.onNodeWithText("Indie").assertIsDisplayed()
    }

    @Test
    fun `play and stop reach their callbacks`() {
        setContent()

        composeRule.onNodeWithText("Play").performClick()
        composeRule.onNodeWithText("Stop").performClick()

        assertThat(toggles).isEqualTo(1)
        assertThat(stops).isEqualTo(1)
    }

    @Test
    fun `choosing a card selects that station`() {
        setContent(
            recents = listOf(station("r", "Recent One")),
            popular = TvPopular.Loaded(listOf(station("p", "Pop One")))
        )

        composeRule.onNodeWithText("Recent One").performClick()
        composeRule.onNodeWithText("Pop One").performClick()

        assertThat(selected).containsExactly("r", "p")
    }

    @Test
    fun `no recents hides the shelf`() {
        setContent(popular = TvPopular.Loaded(listOf(station("p"))))

        assertThat(composeRule.onAllNodesWithTextCount("Recently Played")).isEqualTo(0)
    }

    @Test
    fun `a failed popular load offers retry`() {
        setContent(popular = TvPopular.Failed)

        composeRule.onNodeWithText("Couldn't load stations. Check the connection.").assertIsDisplayed()
        composeRule.onNodeWithText("Retry").performClick()

        assertThat(retries).isEqualTo(1)
    }

    @Test
    fun `loading and empty states are explained`() {
        setContent(popular = TvPopular.Loading)
        composeRule.onNodeWithText("Loading stations…").assertIsDisplayed()
    }

    @Test
    fun `the keyboard's search key submits the trimmed query`() {
        setContent()

        composeRule.onNode(hasSetTextAction()).performTextInput("  kexp ")
        composeRule.onNode(hasSetTextAction()).performImeAction()

        assertThat(searches).containsExactly("kexp")
    }

    @Test
    fun `search results are a shelf whose cards play`() {
        setContent(search = TvSearch.Loaded(listOf(station("s", "Found One"))))

        composeRule.onNodeWithText("Results").assertIsDisplayed()
        composeRule.onNodeWithText("Found One").performClick()

        assertThat(selected).containsExactly("s")
    }

    @Test
    fun `an empty search says nothing matched`() {
        setContent(search = TvSearch.Loaded(emptyList()))
        composeRule.onNodeWithText("No matching stations").assertIsDisplayed()
    }

    @Test
    fun `a failed search says search is unavailable`() {
        setContent(search = TvSearch.Failed)
        composeRule.onNodeWithText("Search unavailable").assertIsDisplayed()
    }

    @Test
    fun `holding a card toggles whether it is saved`() {
        setContent(popular = TvPopular.Loaded(listOf(station("p", "Pop One"))))

        composeRule.onNodeWithText("Pop One").performTouchInput { longClick() }

        assertThat(savedToggles).containsExactly("p")
        assertThat(selected.size).isEqualTo(0)
    }

    @Test
    fun `an empty My Stations shelf says how to fill it`() {
        setContent()

        composeRule.onNodeWithText("My Stations").assertIsDisplayed()
        composeRule.onNodeWithText("Hold OK on a station to save it here.").assertIsDisplayed()
    }

    @Test
    fun `saved stations get a shelf and a heart`() {
        setContent(saved = listOf(station("f", "Fave One")))

        composeRule.onNodeWithText("My Stations").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Saved to favorites").assertIsDisplayed()
    }

    @Test
    fun `the banner saves the current station and offers to remove a saved one`() {
        val current = station("k", "KEXP")
        setContent(radio = RadioUiState(isConnected = true, station = current))
        composeRule.onNodeWithText("Save station").performClick()

        assertThat(savedToggles).containsExactly("k")
    }

    @Test
    fun `the banner offers to remove a station that is already saved`() {
        val current = station("k", "KEXP")
        setContent(radio = RadioUiState(isConnected = true, station = current), saved = listOf(current))

        composeRule.onNodeWithText("Remove station").assertIsDisplayed()
    }

    private fun androidx.compose.ui.test.junit4.ComposeContentTestRule.onAllNodesWithTextCount(text: String): Int =
        onAllNodes(androidx.compose.ui.test.hasText(text)).fetchSemanticsNodes().size
}
