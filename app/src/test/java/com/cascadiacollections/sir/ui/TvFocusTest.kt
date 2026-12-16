package com.cascadiacollections.sir.ui

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.isEqualTo
import assertk.assertions.isIn
import com.cascadiacollections.sir.RadioUiState
import com.cascadiacollections.sir.core.model.Station
import com.cascadiacollections.sir.ui.theme.SirTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The Android TV home driven only by the remote's D-pad, at a real TV's 960x540 dp, so the
 * banner scrolls away as focus moves down the shelves.
 */
@OptIn(ExperimentalComposeUiApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-television")
class TvFocusTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val selected = mutableListOf<String>()

    private fun station(id: String, name: String = "Station $id") =
        Station(id = id, name = name, url = "https://$id.example", tags = "jazz")

    private val saved = (1..6).map { station("s$it", "Saved $it") }
    private val popular = (1..8).map { station("p$it", "Pop $it") }

    private fun setContent(
        radio: RadioUiState = RadioUiState(isConnected = true),
        recents: List<Station> = emptyList(),
        savedStations: List<Station> = saved
    ) {
        var recentState by mutableStateOf(recents)
        var savedState by mutableStateOf(savedStations)
        composeRule.setContent {
            // A TV has no touch screen, so it is never in touch mode, and only out of it does
            // Compose let a clickable control take focus. Robolectric's window starts in it.
            val inputMode = LocalInputModeManager.current
            LaunchedEffect(Unit) { inputMode.requestInputMode(InputMode.Keyboard) }
            SirTheme(darkTheme = true) {
                TvHomeScreen(
                    radio = radio,
                    recents = recentState,
                    popular = TvPopular.Loaded(popular),
                    // As in the app: the station played moves to the front of Recent.
                    onStationSelected = { station ->
                        selected += station.id
                        recentState = listOf(station) + (recentState - station)
                    },
                    onTogglePlayback = {},
                    onStop = {},
                    saved = savedState,
                    onToggleSave = { station ->
                        savedState = if (station in savedState) savedState - station else savedState + station
                    }
                )
            }
        }
        composeRule.waitForIdle()
    }

    private fun focused(): SemanticsNodeInteraction = composeRule.onNode(isFocused())

    private fun press(key: Key, times: Int = 1) {
        repeat(times) {
            focused().performKeyInput { pressKey(key) }
            composeRule.waitForIdle()
        }
    }

    private fun focusedText(): String {
        val node = focused().fetchSemanticsNode()
        val texts = node.config.getOrElse(SemanticsProperties.Text) { emptyList() }.map { it.text }
        val edit = node.config.getOrNull(SemanticsProperties.EditableText)?.text
        return (texts + listOfNotNull(edit)).joinToString(" | ").ifEmpty { "<field>" }
    }

    @Test
    fun `the screen opens with focus on Play`() {
        setContent()

        composeRule.onNodeWithText("Play").assertIsFocused()
    }

    @Test
    fun `down walks banner, search, then each shelf's first card`() {
        setContent()

        press(Key.DirectionDown)
        composeRule.onNode(hasSetTextAction()).assertIsFocused()
        press(Key.DirectionDown)
        assertThat(focusedText()).isEqualTo("Saved 1 | Jazz")
        press(Key.DirectionDown)
        assertThat(focusedText()).isEqualTo("Pop 1 | Jazz")
        focused().assertIsDisplayed()
    }

    @Test
    fun `coming back up lands on the search field, not on Play`() {
        setContent()

        press(Key.DirectionDown, times = 3) // the Popular shelf: the banner has scrolled away
        press(Key.DirectionUp) // My Stations
        assertThat(focusedText()).isEqualTo("Saved 1 | Jazz")
        press(Key.DirectionUp)

        // The banner scrolls back into view here; it must not take focus as it reappears.
        composeRule.onNode(hasSetTextAction()).assertIsFocused()
        press(Key.DirectionUp)
        composeRule.onNodeWithText("Play").assertIsFocused()
    }

    @Test
    fun `right moves along a shelf and keeps the focused card on screen`() {
        setContent()

        press(Key.DirectionDown, times = 3)
        press(Key.DirectionRight, times = 6)

        assertThat(focusedText()).isEqualTo("Pop 7 | Jazz")
        focused().assertIsDisplayed()
    }

    @Test
    fun `playing a station further along Recent keeps focus on it, on screen`() {
        val recents = (1..8).map { station("r$it", "Recent $it") }
        setContent(recents = recents)

        press(Key.DirectionDown, times = 3) // Recently Played
        press(Key.DirectionRight, times = 5)
        assertThat(focusedText()).isEqualTo("Recent 6 | Jazz")
        press(Key.DirectionCenter)

        assertThat(selected).containsExactly("r6")
        // The shelf reorders with the played station first; focus follows it into view.
        assertThat(focusedText()).isEqualTo("Recent 6 | Jazz")
        focused().assertIsDisplayed()
        composeRule.onNode(hasText("Recent 6")).assertIsDisplayed()
    }

    @Test
    fun `with nothing saved, down from search skips the message to the next shelf`() {
        setContent(savedStations = emptyList())

        press(Key.DirectionDown, times = 2)

        assertThat(focusedText()).isEqualTo("Pop 1 | Jazz")
    }

    @Test
    fun `removing the focused card from My Stations leaves focus on a neighbour`() {
        setContent()

        press(Key.DirectionDown, times = 2)
        press(Key.DirectionRight, times = 2)
        assertThat(focusedText()).isEqualTo("Saved 3 | Jazz")
        holdOk()

        composeRule.onNode(hasText("Saved 3")).assertDoesNotExist()
        // Something on the shelf still has focus, so the remote is not left pointing nowhere.
        assertThat(focusedText()).isIn("Saved 2 | Jazz", "Saved 4 | Jazz")
        focused().assertIsDisplayed()
    }

    @Test
    fun `holding OK on the last saved card moves focus off the emptied shelf`() {
        setContent(savedStations = listOf(station("only", "Only One")))

        press(Key.DirectionDown, times = 2)
        assertThat(focusedText()).isEqualTo("Only One | Jazz")
        holdOk()

        composeRule.onNodeWithText("Hold OK on a station to save it here.").assertIsDisplayed()
        focused().assertIsDisplayed()
    }

    /** The remote's long press on OK: held past the long-press timeout, then released. */
    private fun holdOk() {
        focused().performKeyInput {
            keyDown(Key.DirectionCenter)
            advanceEventTime(LONG_PRESS_MS)
        }
        composeRule.mainClock.advanceTimeBy(LONG_PRESS_MS)
        composeRule.waitForIdle()
        composeRule.onRoot().performKeyInput { keyUp(Key.DirectionCenter) }
        composeRule.waitForIdle()
    }

    private companion object {
        const val LONG_PRESS_MS = 1_000L
    }
}
