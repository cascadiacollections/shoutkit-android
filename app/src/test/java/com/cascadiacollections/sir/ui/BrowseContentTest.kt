package com.cascadiacollections.sir.ui

import android.content.Context
import android.provider.Settings
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import assertk.assertions.isGreaterThan
import assertk.assertions.isLessThan
import assertk.assertions.isTrue
import com.cascadiacollections.sir.SearchPhase
import com.cascadiacollections.sir.SearchUiState
import com.cascadiacollections.sir.core.directory.StationSearchFilters
import com.cascadiacollections.sir.core.directory.Tag
import com.cascadiacollections.sir.core.model.Station
import com.cascadiacollections.sir.ui.theme.SirTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BrowseContentTest {

    @get:Rule
    val composeRule = createComposeRule()

    private var selectedGenre: Tag? = null
    private var appliedFilters: StationSearchFilters? = null
    private var retried = false
    private val played = mutableListOf<String>()

    private val isProgressIndicator = SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo)

    private fun setContent(
        state: SearchUiState,
        localMatches: List<Station> = emptyList(),
        saved: Set<String> = emptySet(),
        isOffline: Boolean = false
    ) {
        composeRule.setContent {
            SirTheme {
                BrowseContent(
                    state = state,
                    localMatches = localMatches,
                    savedStationIds = saved,
                    selectedStationId = null,
                    onQueryChange = {},
                    onSubmit = {},
                    onSelectGenre = { selectedGenre = it },
                    onFiltersChange = { appliedFilters = it },
                    onRetry = { retried = true },
                    onPlay = {},
                    onToggleSaved = { _, _ -> },
                    isOffline = isOffline
                )
            }
        }
    }

    @Test
    fun `online, a popular grid that loaded carries no notice`() {
        val popular = listOf(Station(id = "a", name = "Station A", url = "https://a"))
        setContent(SearchUiState(popularStations = popular))

        composeRule.onNodeWithTag(ListenNowTestTags.SAVED_STATIONS_NOTICE).assertDoesNotExist()
    }

    @Test
    fun `offline, the popular grid from an earlier visit says so`() {
        val popular = listOf(Station(id = "a", name = "Station A", url = "https://a"))
        setContent(SearchUiState(popularStations = popular), isOffline = true)

        composeRule.onNodeWithTag(ListenNowTestTags.SAVED_STATIONS_NOTICE).assertIsDisplayed()
        composeRule.onNodeWithText("Showing stations from your last visit").assertIsDisplayed()
    }

    @Test
    fun `a search that failed offline says why and still offers the listener's own matches`() {
        val mine = Station(id = "k", name = "KEXP", url = "https://k")
        setContent(
            SearchUiState(query = "kexp", phase = SearchPhase.Failed),
            localMatches = listOf(mine),
            isOffline = true
        )

        composeRule.onNodeWithText("KEXP").assertIsDisplayed()
        composeRule.onNodeWithText("Search unavailable").assertIsDisplayed()
        composeRule.onNodeWithText("No internet connection. Check your network and try again.").assertIsDisplayed()
        composeRule.onNodeWithText("Retry").performClick()
        assertThat(retried).isTrue()
    }

    @Test
    fun `results kept from an earlier search say so while offline`() {
        val results = listOf(Station(id = "a", name = "Station A", url = "https://a"))
        setContent(SearchUiState(query = "a", phase = SearchPhase.Results(results)), isOffline = true)

        composeRule.onNodeWithText("Station A").assertIsDisplayed()
        composeRule.onNodeWithTag(ListenNowTestTags.SAVED_STATIONS_NOTICE).assertIsDisplayed()
    }

    @Test
    fun `filters that leave the directory with nothing are still explained beside the listener's own matches`() {
        val mine = Station(id = "k", name = "KEXP", url = "https://k")
        setContent(
            SearchUiState(
                query = "kexp",
                phase = SearchPhase.Empty,
                filters = StationSearchFilters(bitrateMinKbps = 320)
            ),
            localMatches = listOf(mine)
        )

        composeRule.onNodeWithText("KEXP").assertIsDisplayed()
        composeRule.onNodeWithText("No matching stations").assertIsDisplayed()
        composeRule.onNodeWithText("Clear filters").performClick()
        assertThat(appliedFilters).isEqualTo(StationSearchFilters.NONE)
    }

    @Test
    fun `the chips are as far under their heading on a genre's results as on the idle page`() {
        fun gap(): Float {
            val heading = composeRule.onNodeWithText("Browse by Genre").fetchSemanticsNode().boundsInRoot.bottom
            return composeRule.onNodeWithText("Rock").fetchSemanticsNode().boundsInRoot.top - heading
        }
        var state by mutableStateOf(SearchUiState(genres = listOf(Tag("pop"), Tag("rock"))))
        composeRule.setContent {
            SirTheme {
                BrowseContent(
                    state = state,
                    savedStationIds = emptySet(),
                    selectedStationId = null,
                    onQueryChange = {},
                    onSubmit = {},
                    onSelectGenre = {},
                    onFiltersChange = {},
                    onRetry = {},
                    onPlay = {},
                    onToggleSaved = { _, _ -> }
                )
            }
        }
        val idle = gap()

        state = state.copy(query = "Pop", selectedGenre = Tag("pop"), phase = SearchPhase.Searching)
        composeRule.waitForIdle()

        assertThat(gap()).isEqualTo(idle)
    }

    @Test
    fun `idle shows genre chips and popular stations`() {
        setContent(
            SearchUiState(popularStations = listOf(Station(id = "a", name = "Station A", url = "https://a")))
        )

        composeRule.onNodeWithText("Browse by Genre").assertIsDisplayed()
        composeRule.onNodeWithText("Popular Stations").assertIsDisplayed()
        // The listener's own stations are on the Listen tab.
        composeRule.onNodeWithText("Recently Played").assertDoesNotExist()
        composeRule.onNodeWithText("Station A").assertIsDisplayed()
        composeRule.onNodeWithText("Rock").assertIsNotSelected().performClick()
        assertThat(selectedGenre).isEqualTo(Tag("rock"))
    }

    @Test
    fun `tags that are not genres can still be browsed, under their own label`() {
        setContent(SearchUiState(otherTags = listOf(Tag("usa"), Tag("español"))))
        composeRule.onNodeWithText("Usa").assertDoesNotExist()
        composeRule.onNodeWithText("Places and other tags").assertDoesNotExist()

        composeRule.onNodeWithText("More genres").performClick()
        composeRule.onNodeWithText("Places and other tags").assertExists()
        composeRule.onNodeWithText("Usa").performScrollTo().performClick()

        assertThat(selectedGenre).isEqualTo(Tag("usa"))
    }

    @Test
    fun `a chosen tag that is not a genre is one chip, wherever the genres stand`() {
        val genres = List(10) { Tag("genre $it") }
        val usa = Tag("usa")

        // Put away, it joins the first few genres so the choice stays in sight.
        assertThat(shownGenres(genres, usa, expanded = false, others = listOf(usa)).map { it.name })
            .isEqualTo(genres.take(8).map { it.name } + "usa")
        // On show under the genres, it is not repeated among them.
        assertThat(shownGenres(genres, usa, expanded = true, others = listOf(usa))).isEqualTo(genres)
    }

    @Test
    fun `popular stations on their way show no moving indicator when the system removes animations`() {
        val resolver = ApplicationProvider.getApplicationContext<Context>().contentResolver
        Settings.Global.putFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
        try {
            setContent(SearchUiState(isLoadingPopular = true))
            composeRule.waitForIdle()

            composeRule.onNodeWithText("Tuning in…").assertIsDisplayed()
            composeRule.onAllNodes(isProgressIndicator).assertCountEquals(0)
        } finally {
            Settings.Global.putFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
        }
    }

    @Test
    fun `popular stations on their way show the indicator with animations on`() {
        setContent(SearchUiState(isLoadingPopular = true))
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Tuning in…").assertIsDisplayed()
        composeRule.onAllNodes(isProgressIndicator).assertCountEquals(1)
    }

    @Test
    fun `More genres stays open when the screen is rebuilt`() {
        val restoration = StateRestorationTester(composeRule)
        restoration.setContent {
            SirTheme {
                BrowseContent(
                    state = SearchUiState(),
                    savedStationIds = emptySet(),
                    selectedStationId = null,
                    onQueryChange = {},
                    onSubmit = {},
                    onSelectGenre = {},
                    onFiltersChange = {},
                    onRetry = {},
                    onPlay = {},
                    onToggleSaved = { _, _ -> }
                )
            }
        }
        composeRule.onNodeWithText("More genres").performClick()
        composeRule.onNodeWithText("Hip Hop").assertExists()

        // What a rotation does to the screen.
        restoration.emulateSavedInstanceStateRestore()

        composeRule.onNodeWithText("Fewer genres").assertExists()
        composeRule.onNodeWithText("Hip Hop").assertExists()
    }

    @Test
    fun `a search in progress is said in words when the system removes animations`() {
        val resolver = ApplicationProvider.getApplicationContext<Context>().contentResolver
        Settings.Global.putFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
        try {
            setContent(SearchUiState(query = "jazz", phase = SearchPhase.Searching))
            composeRule.waitForIdle()

            composeRule.onNodeWithText("Searching…").assertIsDisplayed()
            composeRule.onAllNodes(isProgressIndicator).assertCountEquals(0)
        } finally {
            Settings.Global.putFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
        }
    }

    @Test
    fun `a search in progress shows the indicator, not the words, with animations on`() {
        setContent(SearchUiState(query = "jazz", phase = SearchPhase.Searching))
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Searching…").assertDoesNotExist()
        composeRule.onAllNodes(isProgressIndicator).assertCountEquals(1)
    }

    @Test
    fun `genres past the first eight are behind More genres`() {
        setContent(SearchUiState())

        composeRule.onNodeWithText("Dance").assertIsDisplayed()
        composeRule.onNodeWithText("Hip Hop").assertDoesNotExist()

        composeRule.onNodeWithText("More genres").performClick()
        composeRule.onNodeWithText("Hip Hop").assertIsNotSelected().performClick()
        assertThat(selectedGenre).isEqualTo(Tag("hip hop"))

        composeRule.onNodeWithText("Fewer genres").performClick()
        composeRule.onNodeWithText("Hip Hop").assertDoesNotExist()
    }

    @Test
    fun `a browsed genre past the cut keeps its chip`() {
        setContent(
            SearchUiState(query = "Reggae", selectedGenre = Tag("reggae"), phase = SearchPhase.Searching)
        )

        composeRule.onNode(hasText("Reggae") and SemanticsMatcher.keyIsDefined(SemanticsProperties.Selected))
            .assertIsSelected()
        composeRule.onNodeWithText("Metal").assertDoesNotExist()
    }

    @Test
    fun `the screen is named for a screen reader though it has no title bar`() {
        setContent(SearchUiState())

        composeRule.onNode(SemanticsMatcher.expectValue(SemanticsProperties.PaneTitle, "Browse")).assertExists()
    }

    @Test
    fun `asked to, the search field takes focus once`() {
        var handled by mutableIntStateOf(0)
        composeRule.setContent {
            SirTheme {
                BrowseContent(
                    state = SearchUiState(),
                    savedStationIds = emptySet(),
                    selectedStationId = null,
                    onQueryChange = {},
                    onSubmit = {},
                    onSelectGenre = {},
                    onFiltersChange = {},
                    onRetry = {},
                    onPlay = {},
                    onToggleSaved = { _, _ -> },
                    focusSearch = handled == 0,
                    onSearchFocus = { handled++ }
                )
            }
        }

        composeRule.onNodeWithTag(BrowseScreenTestTags.SEARCH_FIELD).assertIsFocused()
        assertThat(handled).isEqualTo(1)
    }

    @Test
    fun `the browsed genre's chip is selected`() {
        setContent(
            SearchUiState(
                query = "Jazz",
                selectedGenre = Tag("jazz"),
                phase = SearchPhase.Searching
            )
        )

        // "Jazz" is also the field text; only the chip carries a selected state.
        composeRule.onNode(hasText("Jazz") and SemanticsMatcher.keyIsDefined(SemanticsProperties.Selected))
            .assertIsSelected()
        composeRule.onNodeWithText("Rock").assertIsNotSelected()
    }

    @Test
    fun `a browsed genre the list does not have gets a chip of its own, after the others`() {
        setContent(
            SearchUiState(
                query = "Christmas",
                selectedGenre = Tag("christmas"),
                genres = listOf(Tag("pop"), Tag("rock")),
                phase = SearchPhase.Searching
            )
        )

        val chip =
            composeRule.onNode(hasText("Christmas") and SemanticsMatcher.keyIsDefined(SemanticsProperties.Selected))
        chip.assertIsSelected()
        // After them, so picking it moved none of the chips that were already there.
        val rock = composeRule.onNodeWithText("Rock").fetchSemanticsNode().boundsInRoot.left
        assertThat(chip.fetchSemanticsNode().boundsInRoot.left).isGreaterThan(rock)
    }

    @Test
    fun `a typed name lists the listener's own matches first, then the rest without repeating them`() {
        val mine = Station(id = "kexp", name = "KEXP 90.3", url = "https://kexp")
        setContent(
            state = SearchUiState(
                query = "kexp",
                phase = SearchPhase.Results(listOf(mine, Station(id = "hd2", name = "KEXP HD2", url = "https://hd2")))
            ),
            localMatches = listOf(mine),
            saved = setOf("kexp")
        )

        val yours = composeRule.onNodeWithText("Your Stations").fetchSemanticsNode().boundsInRoot.top
        val mineTop = composeRule.onNodeWithText("KEXP 90.3").fetchSemanticsNode().boundsInRoot.top
        val all = composeRule.onNodeWithText("All Stations").fetchSemanticsNode().boundsInRoot.top
        val otherTop = composeRule.onNodeWithText("KEXP HD2").fetchSemanticsNode().boundsInRoot.top
        assertThat(yours).isLessThan(mineTop)
        assertThat(mineTop).isLessThan(all)
        assertThat(all).isLessThan(otherTop)
        composeRule.onAllNodesWithText("KEXP 90.3").assertCountEquals(1)
        // The saved row says so; the other offers to save.
        composeRule.onNodeWithContentDescription("Station saved").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Save station").assertIsDisplayed()
    }

    @Test
    fun `results with none of the listener's own have no headings`() {
        setContent(
            SearchUiState(
                query = "fip",
                phase = SearchPhase.Results(listOf(Station(id = "fip", name = "FIP", url = "https://fip")))
            )
        )

        composeRule.onNodeWithText("FIP").assertIsDisplayed()
        composeRule.onNodeWithText("Your Stations").assertDoesNotExist()
        composeRule.onNodeWithText("All Stations").assertDoesNotExist()
    }

    @Test
    fun `the listener's own matches are offered while the directory is asked, and when it cannot answer`() {
        val mine = Station(id = "kexp", name = "KEXP 90.3", url = "https://kexp")
        var state by mutableStateOf(SearchUiState(query = "kexp", phase = SearchPhase.Searching))
        composeRule.setContent {
            SirTheme {
                BrowseContent(
                    state = state,
                    localMatches = listOf(mine),
                    savedStationIds = setOf("kexp"),
                    selectedStationId = null,
                    onQueryChange = {},
                    onSubmit = {},
                    onSelectGenre = {},
                    onFiltersChange = {},
                    onRetry = { retried = true },
                    onPlay = { played += it.id },
                    onToggleSaved = { _, _ -> }
                )
            }
        }
        composeRule.onNodeWithText("KEXP 90.3").assertIsDisplayed()

        state = state.copy(phase = SearchPhase.Failed)
        composeRule.waitForIdle()

        composeRule.onNodeWithText("KEXP 90.3").performClick()
        assertThat(played).containsExactly("kexp")
        composeRule.onNodeWithText("Search unavailable").assertIsDisplayed()
        composeRule.onNodeWithText("Retry").performClick()
        assertThat(retried).isTrue()
    }

    @Test
    fun `when only the listener's own stations match there is no nothing-found message`() {
        setContent(
            state = SearchUiState(query = "kexp", phase = SearchPhase.Empty),
            localMatches = listOf(Station(id = "kexp", name = "KEXP 90.3", url = "https://kexp"))
        )

        composeRule.onNodeWithText("KEXP 90.3").assertIsDisplayed()
        composeRule.onNodeWithText("No matching stations").assertDoesNotExist()
    }

    @Test
    fun `a long station name takes two lines, not the screen`() {
        val keywords = "Smooth Jazz Lounge Chill Bossa Nova Best Jazz Hits Relax Music Radio Online ".repeat(4)
        setContent(
            SearchUiState(
                query = "jazz",
                phase = SearchPhase.Results(
                    listOf(
                        Station(id = "long", name = keywords, url = "https://long"),
                        Station(id = "short", name = "Jazz24", url = "https://short")
                    )
                )
            )
        )

        val long = composeRule.onNodeWithText(keywords, substring = true).fetchSemanticsNode()
        with(composeRule.density) {
            // A row with two lines of title, not twenty.
            assertThat(long.size.height.toDp().value).isLessThan(96f)
        }
        composeRule.onNodeWithText("Jazz24").assertIsDisplayed()
    }

    @Test
    fun `the filter button announces active filters`() {
        setContent(SearchUiState(filters = StationSearchFilters(countryCode = "DE")))

        composeRule.onNodeWithContentDescription("Filters active").assertIsDisplayed()
    }

    @Test
    fun `the filter sheet applies the edited filters on done`() {
        setContent(SearchUiState())

        composeRule.onNodeWithContentDescription("Filters").performClick()
        composeRule.onNodeWithTag(BrowseScreenTestTags.FILTER_MIN_BITRATE).performClick()
        composeRule.onNodeWithText("128 kbps").performClick()
        composeRule.onNodeWithTag(BrowseScreenTestTags.FILTER_COUNTRY_FIELD).performTextInput("us1a")
        composeRule.onNodeWithTag(BrowseScreenTestTags.FILTER_TAG_FIELD).performTextInput("jazz")
        composeRule.onNodeWithTag(BrowseScreenTestTags.FILTER_DONE).performClick()

        assertThat(appliedFilters)
            .isEqualTo(StationSearchFilters(bitrateMinKbps = 128, tag = "jazz", countryCode = "US"))
    }

    @Test
    fun `an empty result with filters offers to clear them`() {
        setContent(
            SearchUiState(
                query = "x",
                phase = SearchPhase.Empty,
                filters = StationSearchFilters(bitrateMinKbps = 320)
            )
        )

        composeRule.onNodeWithText("No matching stations").assertIsDisplayed()
        composeRule.onNodeWithText("Filters: min 320 kbps").assertIsDisplayed()
        composeRule.onNodeWithText("Clear filters").performClick()
        assertThat(appliedFilters).isEqualTo(StationSearchFilters.NONE)
    }

    @Test
    fun `a failed search offers retry`() {
        setContent(SearchUiState(query = "x", phase = SearchPhase.Failed))

        composeRule.onNodeWithText("Search unavailable").assertIsDisplayed()
        composeRule.onNodeWithText("Retry").performClick()
        assertThat(retried).isTrue()
    }

    @Test
    fun `row subtitle is the first genre and bitrate`() {
        val kbps = { n: Int -> "$n kbps" }
        assertThat(Station(tags = "hip hop,rap", bitrate = 128).browseSubtitle(kbps)).isEqualTo("Hip Hop · 128 kbps")
        assertThat(Station(tags = "jazz", bitrate = 0).browseSubtitle(kbps)).isEqualTo("Jazz")
        assertThat(Station(bitrate = 64).browseSubtitle(kbps)).isEqualTo("64 kbps")
        assertThat(Station().browseSubtitle(kbps)).isEmpty()
        // A genre further along beats a year or a codec in front of it; with no genre at
        // all the first tag still says something.
        assertThat(Station(tags = "1930,classic hits", bitrate = 320).browseSubtitle(kbps))
            .isEqualTo("Classic Hits · 320 kbps")
        assertThat(Station(tags = "california,eclectic").browseSubtitle(kbps)).isEqualTo("California")
    }

    @Test
    fun `a tag's results are not pushed down by the other tags`() {
        var state by mutableStateOf(SearchUiState(otherTags = listOf(Tag("usa"), Tag("español"))))
        composeRule.setContent {
            SirTheme {
                BrowseContent(
                    state = state,
                    savedStationIds = emptySet(),
                    selectedStationId = null,
                    onQueryChange = {},
                    onSubmit = {},
                    onSelectGenre = {},
                    onFiltersChange = {},
                    onRetry = {},
                    onPlay = {},
                    onToggleSaved = { _, _ -> }
                )
            }
        }
        composeRule.onNodeWithText("More genres").performClick()
        composeRule.onNodeWithTag(BrowseScreenTestTags.OTHER_TAGS).assertExists()

        val results = listOf(Station(id = "a", name = "Station A", url = "https://a"))
        state = state.copy(query = "Usa", selectedGenre = Tag("usa"), phase = SearchPhase.Results(results))
        composeRule.waitForIdle()

        // The genres stay open, the chosen tag joins them, and the rest of the tags are gone.
        composeRule.onNodeWithText("Fewer genres").assertExists()
        composeRule.onNode(hasText("Usa") and SemanticsMatcher.expectValue(SemanticsProperties.Selected, true))
            .assertExists()
        composeRule.onNodeWithTag(BrowseScreenTestTags.OTHER_TAGS).assertDoesNotExist()
        composeRule.onNodeWithText("Places and other tags").assertDoesNotExist()
        composeRule.onNodeWithText("Español").assertDoesNotExist()
    }

    @Test
    fun `country codes keep two letters, upper-cased`() {
        assertThat(sanitizeCountryCode("u1s-a")).isEqualTo("US")
        assertThat(sanitizeCountryCode("12")).isEmpty()
    }
}
