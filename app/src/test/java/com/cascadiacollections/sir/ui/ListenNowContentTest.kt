package com.cascadiacollections.sir.ui

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.isEqualTo
import assertk.assertions.isLessThan
import assertk.assertions.isTrue
import com.cascadiacollections.sir.SearchUiState
import com.cascadiacollections.sir.core.directory.Tag
import com.cascadiacollections.sir.core.model.Station
import com.cascadiacollections.sir.ui.theme.SirTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The browse tab's idle page: genres, then the Popular grid. */
// A phone-sized screen, so the grid lays out three columns as on a device.
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp")
class ListenNowContentTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val played = mutableListOf<String>()
    private val toggled = mutableListOf<Pair<String, Boolean>>()
    private var retriedPopular = false

    private fun station(id: String, name: String = "Station $id") = Station(id = id, name = name, url = "https://$id")

    private fun setContent(state: SearchUiState, saved: Set<String> = emptySet()) {
        composeRule.setContent {
            SirTheme {
                BrowseContent(
                    // One genre keeps the grid on the test's small screen.
                    state = state.copy(genres = listOf(Tag("jazz"))),
                    savedStationIds = saved,
                    selectedStationId = null,
                    onQueryChange = {},
                    onSubmit = {},
                    onSelectGenre = {},
                    onFiltersChange = {},
                    onRetry = {},
                    onPlay = { played += it.id },
                    onToggleSaved = { s, isSaved -> toggled += s.id to isSaved },
                    onRetryPopular = { retriedPopular = true }
                )
            }
        }
    }

    @Test
    fun `genres come before the titled grid, with nothing of the listener's own above them`() {
        setContent(SearchUiState(popularStations = listOf(station("p", "Pop One"))))

        val genresTop = composeRule.onNodeWithText("Browse by Genre").fetchSemanticsNode().boundsInRoot.top
        val popularTop = composeRule.onNodeWithText("Popular Stations").fetchSemanticsNode().boundsInRoot.top
        assertThat(genresTop).isLessThan(popularTop)
        composeRule.onNodeWithText("Recently Played").assertDoesNotExist()
        composeRule.onNodeWithText("Pop One").assertIsDisplayed()
    }

    @Test
    fun `tapping a tile plays it`() {
        setContent(SearchUiState(popularStations = listOf(station("p"), station("q"))))

        composeRule.onNodeWithTag(ListenNowTestTags.popularTile("p")).performClick()
        composeRule.onNodeWithTag(ListenNowTestTags.popularTile("q")).performClick()

        assertThat(played).containsExactly("p", "q")
    }

    @Test
    fun `a phone shows three stations across`() {
        setContent(SearchUiState(popularStations = List(6) { station("s$it") }))

        fun top(id: String) =
            composeRule.onNodeWithTag(ListenNowTestTags.popularTile(id)).fetchSemanticsNode().boundsInRoot.top

        assertThat(top("s1")).isEqualTo(top("s0"))
        assertThat(top("s2")).isEqualTo(top("s0"))
        assertThat(top("s0")).isLessThan(top("s3"))
    }

    @Test
    fun `a tile is one node named after its station`() {
        setContent(SearchUiState(popularStations = listOf(station("p", "Jazz FM"))))

        composeRule.onNodeWithTag(ListenNowTestTags.popularTile("p")).assert(hasText("Jazz FM"))
        // Merged: the name is not a separately focusable node.
        composeRule.onAllNodesWithText("Jazz FM").assertCountEquals(1)
    }

    @Test
    fun `long-press actions are also accessibility actions`() {
        setContent(SearchUiState(popularStations = listOf(station("p"))))

        // The tile's own action first, then the automation link and home-screen shortcut.
        val actions = composeRule.onNodeWithTag(ListenNowTestTags.popularTile("p"))
            .fetchSemanticsNode().config[SemanticsActions.CustomActions]
        assertThat(actions.map { it.label })
            .containsExactly("Add to My Stations", "Copy automation link", "Add to home screen")

        composeRule.runOnIdle {
            val _ = actions.first().action()
        }
        assertThat(toggled).containsExactly("p" to false)
    }

    @Test
    fun `the grid tile menu saves and unsaves`() {
        setContent(SearchUiState(popularStations = listOf(station("a"), station("b"))), saved = setOf("b"))

        composeRule.onNodeWithTag(ListenNowTestTags.popularTile("a")).performTouchInput {
            longClick()
        }
        composeRule.onNodeWithText("Add to My Stations").performClick()
        composeRule.onNodeWithTag(ListenNowTestTags.popularTile("b")).performTouchInput {
            longClick()
        }
        composeRule.onNodeWithText("Remove from My Stations").performClick()

        assertThat(toggled).containsExactly("a" to false, "b" to true)
    }

    @Test
    fun `loading says tuning in`() {
        setContent(SearchUiState(isLoadingPopular = true))

        composeRule.onNodeWithText("Tuning in…").assertIsDisplayed()
    }

    @Test
    fun `a failed load with nothing to show offers try again`() {
        setContent(SearchUiState(popularLoadFailed = true))

        composeRule.onNodeWithText("Directory unavailable").assertIsDisplayed()
        composeRule.onNodeWithText("Try again").performClick()
        assertThat(retriedPopular).isTrue()
    }

    @Test
    fun `a failed refresh over shown stations keeps them with a notice`() {
        setContent(SearchUiState(popularLoadFailed = true, popularStations = listOf(station("p", "Kept"))))

        composeRule.onNodeWithText("Showing stations from your last visit").assertIsDisplayed()
        composeRule.onNodeWithText("Kept").assertIsDisplayed()
        composeRule.onNodeWithText("Directory unavailable").assertDoesNotExist()
    }
}
