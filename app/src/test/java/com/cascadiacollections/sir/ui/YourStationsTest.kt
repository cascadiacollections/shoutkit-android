package com.cascadiacollections.sir.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.isEqualTo
import assertk.assertions.isGreaterThan
import assertk.assertions.isLessThan
import assertk.assertions.isTrue
import com.cascadiacollections.sir.RadioUiState
import com.cascadiacollections.sir.core.model.Station
import com.cascadiacollections.sir.core.playback.StreamFailure
import com.cascadiacollections.sir.ui.theme.SirTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The Listen tab's "Your Stations" under the player, on a phone-sized screen. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h762dp")
class YourStationsTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val played = mutableListOf<String>()
    private val hidden = mutableListOf<String>()
    private val toggled = mutableListOf<Pair<String, Boolean>>()
    private var foundStations = false
    private val offScreen = mutableListOf<Boolean>()

    private fun station(id: String, name: String = "Station $id") = Station(id = id, name = name, url = "https://$id")

    private var stations by mutableStateOf<List<Station>?>(emptyList())
    private var suggestions by mutableStateOf<List<Station>>(emptyList())
    private var state by mutableStateOf(RadioUiState(isConnected = true))
    private var scrollToTop by mutableIntStateOf(0)

    /** [hideable]: the stations on the recently played lists; by default every one that is not saved. */
    private fun setContent(saved: Set<String> = emptySet(), fontScale: Float = 1f, hideable: Set<String>? = null) {
        composeRule.setContent {
            SirTheme {
                val density = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
                    ListenScreen(
                        state = state,
                        modifier = Modifier.fillMaxSize(),
                        stations = stations,
                        savedStationIds = saved,
                        onPlayStation = { played += it.id },
                        onSaveToggle = { s, isSaved -> toggled += s.id to isSaved },
                        onHideStation = { hidden += it.id },
                        onFindStations = { foundStations = true },
                        suggestions = suggestions,
                        hideableStationIds = hideable
                            ?: stations.orEmpty().mapNotNullTo(HashSet()) { it.id.takeIf { id -> id !in saved } },
                        scrollToTop = scrollToTop,
                        onPlayerOffScreen = { offScreen += it },
                        onToggle = {}
                    )
                }
            }
        }
    }

    private fun top(id: String) =
        composeRule.onNodeWithTag(YourStationsTestTags.tile(id)).fetchSemanticsNode().boundsInRoot.top

    private fun left(id: String) =
        composeRule.onNodeWithTag(YourStationsTestTags.tile(id)).fetchSemanticsNode().boundsInRoot.left

    @Test
    fun `the listener's stations are on the first screen, under the player, one tap from playing`() {
        stations = List(8) { station("s$it") }
        setContent()

        val playBottom = composeRule.onNodeWithContentDescription("Play").fetchSemanticsNode().boundsInRoot.bottom
        composeRule.onNodeWithText("Your Stations").assertIsDisplayed()
        assertThat(top("s0")).isGreaterThan(playBottom)
        // All eight fit without scrolling on a phone: four rows of two.
        (0 until 8).forEach { composeRule.onNodeWithTag(YourStationsTestTags.tile("s$it")).assertIsDisplayed() }
        assertThat(top("s1")).isEqualTo(top("s0"))
        assertThat(top("s0")).isLessThan(top("s2"))

        composeRule.onNodeWithTag(YourStationsTestTags.tile("s5")).performClick()
        assertThat(played).containsExactly("s5")
    }

    @Test
    fun `a tile is one node named after its station`() {
        stations = listOf(station("a", "Jazz FM"))
        setContent()

        composeRule.onNodeWithTag(YourStationsTestTags.tile("a")).assert(hasText("Jazz FM"))
        composeRule.onAllNodesWithText("Jazz FM").assertCountEquals(1)
    }

    @Test
    fun `the selected station's tile says what it is doing`() {
        val kexp = station("kexp", "KEXP")
        stations = listOf(kexp, station("b"))
        state = RadioUiState(isConnected = true, isPlaying = true, station = kexp)
        setContent()

        val selected = composeRule.onNodeWithTag(YourStationsTestTags.tile("kexp"))
        selected.assert(SemanticsMatcher.expectValue(SemanticsProperties.Selected, true))
        selected.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Now playing"))
        composeRule.onNodeWithTag(YourStationsTestTags.tile("b"))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Selected, false))

        state = RadioUiState(isConnected = true, isError = true, station = kexp, failure = StreamFailure.NoNetwork)
        composeRule.waitForIdle()
        selected.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "No connection"))
    }

    @Test
    fun `a tile stays put when playing it moves it to the front of the list`() {
        stations = listOf(station("a"), station("b"), station("c"), station("d"))
        setContent()
        fun positions() = listOf("a", "b", "c", "d").map { left(it) to top(it) }
        val before = positions()

        // Playing "d" makes it the newest recent.
        stations = listOf(station("d"), station("a"), station("b"), station("c"))
        composeRule.waitForIdle()

        assertThat(positions()).isEqualTo(before)
    }

    @Test
    fun `an unsaved station can be saved or hidden, a saved one that was not played only unsaved`() {
        stations = listOf(station("saved"), station("recent"))
        setContent(saved = setOf("saved"))

        fun actionsOf(id: String) = composeRule.onNodeWithTag(YourStationsTestTags.tile(id))
            .fetchSemanticsNode().config[SemanticsActions.CustomActions]

        assertThat(actionsOf("saved").map { it.label })
            .containsExactly("Remove from My Stations", "Copy automation link", "Add to home screen")
        val recentActions = actionsOf("recent")
        assertThat(recentActions.map { it.label }).containsExactly(
            "Add to My Stations",
            "Hide from Recently Played",
            "Copy automation link",
            "Add to home screen"
        )

        composeRule.runOnIdle {
            val _ = recentActions[0].action()
            recentActions[1].action()
        }
        assertThat(toggled).containsExactly("recent" to false)
        assertThat(hidden).containsExactly("recent")
    }

    @Test
    fun `a saved station that was played can be hidden from the recently played lists`() {
        stations = listOf(station("saved"))
        setContent(saved = setOf("saved"), hideable = setOf("saved"))

        val actions = composeRule.onNodeWithTag(YourStationsTestTags.tile("saved"))
            .fetchSemanticsNode().config[SemanticsActions.CustomActions]
        assertThat(actions.map { it.label }).containsExactly(
            "Remove from My Stations",
            "Hide from Recently Played",
            "Copy automation link",
            "Add to home screen"
        )
        composeRule.runOnIdle {
            val _ = actions[1].action()
        }
        assertThat(hidden).containsExactly("saved")
    }

    @Test
    fun `the long-press menu offers the same actions`() {
        stations = listOf(station("recent"))
        setContent()

        composeRule.onNodeWithTag(YourStationsTestTags.tile("recent")).performTouchInput { longClick() }
        composeRule.onNodeWithText("Hide from Recently Played").performClick()

        assertThat(hidden).containsExactly("recent")
        assertThat(played).containsExactly()
    }

    @Test
    fun `with no stations the screen says so and leads to Browse`() {
        setContent()

        // Under its heading, so "here" has something to point at.
        val heading = composeRule.onNodeWithText("Your Stations").assertIsDisplayed()
        val empty = composeRule.onNodeWithText("Stations you save or play will show up here.").assertIsDisplayed()
        assertThat(empty.fetchSemanticsNode().boundsInRoot.top)
            .isGreaterThan(heading.fetchSemanticsNode().boundsInRoot.top)
        composeRule.onNodeWithText("Find stations").performClick()
        assertThat(foundStations).isTrue()
    }

    @Test
    fun `while the stations are being read there is no empty state`() {
        stations = null
        setContent()

        composeRule.onNodeWithTag(YourStationsTestTags.EMPTY).assertDoesNotExist()
        composeRule.onNodeWithText("Your Stations").assertDoesNotExist()
        composeRule.onNodeWithContentDescription("Play").assertIsDisplayed()
    }

    @Test
    fun `at large text sizes the stations are one to a row`() {
        stations = listOf(station("a"), station("b"))
        setContent(fontScale = 2f)

        assertThat(left("b")).isEqualTo(left("a"))
        assertThat(top("a")).isLessThan(top("b"))
    }

    @Test
    fun `the selected tile keeps its name and tells TalkBack what the station is doing`() {
        val kexp = station("kexp", "KEXP")
        stations = listOf(kexp, station("b"))
        state = RadioUiState(isConnected = true, isPlaying = true, station = kexp)
        setContent()

        val tile = composeRule.onNodeWithTag(YourStationsTestTags.tile("kexp"))
        tile.assert(hasText("KEXP")).assertIsSelected()
        tile.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Now playing"))

        state = RadioUiState(isConnected = true, station = kexp)
        composeRule.waitForIdle()
        tile.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Paused"))
        // The word itself is on the player card only: the tile shows a glyph on its artwork.
        composeRule.onAllNodesWithText("Paused", useUnmergedTree = true).assertCountEquals(1)
    }

    @Test
    fun `a listener with no stations is offered popular ones, one tap from playing`() {
        suggestions = listOf(station("p1", "Popular One"), station("p2", "Popular Two"))
        setContent()

        composeRule.onNodeWithText("Stations you save or play will show up here.").assertIsDisplayed()
        composeRule.onNodeWithText("Popular Stations").assertIsDisplayed()
        composeRule.onNodeWithTag(YourStationsTestTags.tile("p2")).performClick()
        assertThat(played).containsExactly("p2")
        composeRule.onNodeWithText("Find stations").assertIsDisplayed()
    }

    @Test
    fun `suggestions follow the listener's own stations and never repeat one`() {
        stations = listOf(station("a"), station("p1", "Popular One"))
        suggestions = listOf(station("p1", "Popular One"), station("p2", "Popular Two"))
        setContent()

        composeRule.onAllNodesWithText("Popular One").assertCountEquals(1)
        val heading = composeRule.onNodeWithText("Popular Stations").fetchSemanticsNode().boundsInRoot.top
        assertThat(top("p1")).isLessThan(heading)
        assertThat(heading).isLessThan(top("p2"))
    }

    @Test
    fun `a suggestion can be saved but not hidden`() {
        suggestions = listOf(station("p1", "Popular One"))
        setContent()

        val actions = composeRule.onNodeWithTag(YourStationsTestTags.tile("p1"))
            .fetchSemanticsNode().config[SemanticsActions.CustomActions]
        assertThat(actions.map { it.label })
            .containsExactly("Add to My Stations", "Copy automation link", "Add to home screen")
        composeRule.runOnIdle { val _ = actions[0].action() }
        assertThat(toggled).containsExactly("p1" to false)
    }

    @Test
    fun `the card keeps its height when a stream fails`() {
        val kexp = station("kexp", "KEXP")
        stations = listOf(kexp)
        state = RadioUiState(isConnected = true, isPlaying = true, station = kexp, trackTitle = "Song")
        setContent()
        val before = top("kexp")

        state = RadioUiState(isConnected = true, isError = true, station = kexp, failure = StreamFailure.Unplayable)
        composeRule.waitForIdle()

        assertThat(top("kexp")).isEqualTo(before)
    }

    @Test
    fun `the card is as tall for a long station name as for a short one`() {
        val short = station("short", "FIP")
        val long = station("long", "Radio Paradise Main Mix 320k AAC")
        stations = listOf(short, long)
        state = RadioUiState(isConnected = true, isPlaying = true, station = short, trackTitle = "Song")
        setContent()
        val before = top("short")

        state = RadioUiState(
            isConnected = true,
            isPlaying = true,
            station = long,
            trackTitle = "A track title long enough to need a second line of its own",
            artist = "And an artist"
        )
        composeRule.waitForIdle()

        assertThat(top("short")).isEqualTo(before)
    }

    @Test
    fun `a failure on a station with a long name does not move the grid either`() {
        val long = station("long", "Radio Paradise Main Mix 320k AAC")
        stations = listOf(long)
        state = RadioUiState(isConnected = true, isPlaying = true, station = long, trackTitle = "Song")
        setContent()
        val before = top("long")

        state = RadioUiState(isConnected = true, isError = true, station = long, failure = StreamFailure.Unplayable)
        composeRule.waitForIdle()

        assertThat(top("long")).isEqualTo(before)
        composeRule.onNodeWithText("The stream stopped unexpectedly. Tap to retry.").assertIsDisplayed()
    }

    @Test
    fun `a suggestion that is played stays where it is, and the others do not move`() {
        stations = listOf(station("a"))
        suggestions = List(6) { station("p$it") }
        setContent()
        val before = (0 until 6).map { left("p$it") to top("p$it") }

        // Playing "p0" makes it a recent, and with three more the rule would offer none.
        stations = listOf(station("a"), station("p0"))
        composeRule.waitForIdle()
        assertThat((0 until 6).map { left("p$it") to top("p$it") }).isEqualTo(before)
        composeRule.onAllNodesWithTag(YourStationsTestTags.tile("p0")).assertCountEquals(1)

        stations = listOf(station("a"), station("p0"), station("p1"), station("p2"))
        suggestions = emptyList()
        composeRule.waitForIdle()
        assertThat((0 until 6).map { left("p$it") to top("p$it") }).isEqualTo(before)
    }

    @Test
    fun `hiding a station and undoing it puts the tile back where it was`() {
        stations = listOf(station("a"), station("b"), station("c"), station("d"))
        setContent()
        val before = left("b") to top("b")

        stations = listOf(station("a"), station("c"), station("d"))
        composeRule.waitForIdle()
        stations = listOf(station("a"), station("b"), station("c"), station("d"))
        composeRule.waitForIdle()

        assertThat(left("b") to top("b")).isEqualTo(before)
    }

    @Test
    fun `a station whose id is one of the grid's own keys is just a station`() {
        stations = listOf(station("player"), station("find_stations"), station("your_stations_header"))
        suggestions = listOf(station("empty"), station("empty"))
        setContent()

        composeRule.onNodeWithTag(YourStationsTestTags.tile("player")).assertIsDisplayed()
        composeRule.onNodeWithTag(YourStationsTestTags.tile("find_stations")).assertIsDisplayed()
        composeRule.onNodeWithTag(YourStationsTestTags.tile("empty")).assertIsDisplayed()
    }

    @Test
    fun `once the player has scrolled out of sight the screen says so`() {
        stations = List(24) { station("s$it") }
        setContent()
        assertThat(offScreen.lastOrNull() ?: false).isEqualTo(false)

        composeRule.onNodeWithTag(ListenScreenTestTags.GRID).performScrollToIndex(20)
        composeRule.waitForIdle()
        assertThat(offScreen.last()).isTrue()
        composeRule.onNodeWithContentDescription("Play").assertDoesNotExist()

        composeRule.onNodeWithTag(ListenScreenTestTags.GRID).performScrollToIndex(0)
        composeRule.waitForIdle()
        assertThat(offScreen.last()).isEqualTo(false)
    }

    @Test
    fun `asking for the player brings it back from wherever the grid was scrolled to`() {
        stations = List(24) { station("s$it") }
        setContent()
        composeRule.onNodeWithTag(ListenScreenTestTags.GRID).performScrollToIndex(20)
        composeRule.waitForIdle()
        composeRule.onNodeWithContentDescription("Play").assertDoesNotExist()

        // What a tap on the mini player does while Listen is showing.
        scrollToTop++
        composeRule.waitForIdle()

        composeRule.onNodeWithContentDescription("Play").assertIsDisplayed()
        assertThat(offScreen.last()).isEqualTo(false)
    }

    @Test
    fun `a player scrolled up until its play button is cut off counts as out of sight`() {
        stations = List(24) { station("s$it") }
        setContent()
        val play = composeRule.onNodeWithContentDescription("Play").fetchSemanticsNode().boundsInRoot

        // Part of the card is still on screen, but not enough of it to hold the button.
        composeRule.onNodeWithTag(ListenScreenTestTags.GRID).performTouchInput {
            swipeUp(startY = bottom - 10f, endY = bottom - 10f - play.bottom, durationMillis = 2000)
        }
        composeRule.waitForIdle()

        // The card is still the first thing in the grid: its foot shows, its button does not.
        composeRule.onNodeWithContentDescription("Play").assertExists()
        composeRule.onNodeWithText("Your Stations").assertIsDisplayed()
        assertThat(offScreen.last()).isTrue()
    }

    @Test
    fun `a long name and a long track are both allowed two lines, in a card no taller`() {
        val short = station("short", "FIP")
        val long = station("long", "Radio Paradise Main Mix 320k AAC")
        stations = listOf(short, long)
        state = RadioUiState(isConnected = true, isPlaying = true, station = short, trackTitle = "Song")
        setContent()
        val before = top("short")

        state = RadioUiState(
            isConnected = true,
            isPlaying = true,
            station = long,
            trackTitle = "Your Own Sweet Way",
            artist = "The Notting Hillbillies with a very long credit"
        )
        composeRule.waitForIdle()

        assertThat(top("short")).isEqualTo(before)
        // Robolectric's text is a pixel a character, so what is checked is the allowance.
        assertThat(maxLinesOf("Your Own Sweet Way")).isEqualTo(2)
        assertThat(maxLinesOf("Radio Paradise Main Mix 320k AAC")).isEqualTo(2)
    }

    /** The line limit of the player card's text that contains [text]; the card is above the tiles. */
    private fun maxLinesOf(text: String): Int {
        val node = composeRule.onAllNodesWithText(text, substring = true, useUnmergedTree = true)
            .fetchSemanticsNodes()
            .minBy { it.boundsInRoot.top }
        val layout = mutableListOf<TextLayoutResult>()
        val _ = node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(layout)
        return layout.single().layoutInput.maxLines
    }

    @Test
    fun `a failure leaves the station's name both its lines`() {
        val long = station("long", "Radio Paradise Main Mix 320k AAC")
        stations = listOf(long)
        state = RadioUiState(isConnected = true, isError = true, station = long, failure = StreamFailure.Unplayable)
        setContent()

        // The name says which station failed; on a narrow phone the message may take a third line.
        assertThat(maxLinesOf("Radio Paradise Main Mix 320k AAC")).isEqualTo(2)
        composeRule.onNodeWithText("The stream stopped unexpectedly. Tap to retry.").assertIsDisplayed()
    }

    @Test
    fun `a new listener who plays a suggestion is told when it will be among their stations`() {
        suggestions = List(6) { station("p$it") }
        setContent()
        composeRule.onNodeWithText("Stations you save or play will show up here.").assertIsDisplayed()

        // Played: theirs now, but held where it was tapped for the rest of the visit.
        stations = listOf(station("p2"))
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Stations you save or play will show up here.").assertDoesNotExist()
        composeRule.onNodeWithText("Stations you play will be here next time.").assertIsDisplayed()
        composeRule.onAllNodesWithTag(YourStationsTestTags.tile("p2")).assertCountEquals(1)
    }
}
