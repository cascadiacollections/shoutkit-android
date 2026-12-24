package com.cascadiacollections.sir.ui

import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.remember
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isGreaterThanOrEqualTo
import com.cascadiacollections.sir.PlaybackStatus
import com.cascadiacollections.sir.core.model.Station
import com.cascadiacollections.sir.core.persistence.TopTracksTimeframe
import com.cascadiacollections.sir.ui.theme.SirTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import sh.calvin.reorderable.rememberReorderableLazyListState

/** The library tab's content: empty for a new listener, and the saved stations' header. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LibraryContentTest {

    @get:Rule
    val composeRule = createComposeRule()

    private var found = 0
    private var added = 0
    private var imported = 0
    private var reorderToggles = 0

    private fun setContent(savedStations: List<Station> = emptyList()) {
        composeRule.setContent {
            val lazyListState = rememberLazyListState()
            SirTheme {
                LibraryContent(
                    savedStations = savedStations,
                    recentStations = emptyList(),
                    heardTracks = emptyList(),
                    topTracks = emptyList(),
                    selectedStationId = null,
                    playbackStatus = PlaybackStatus.IDLE,
                    playbackFailure = null,
                    reordering = false,
                    topTracksTimeframe = TopTracksTimeframe.WEEK,
                    restoreCounts = emptyMap(),
                    snackbarHostState = remember { SnackbarHostState() },
                    lazyListState = lazyListState,
                    reorderState = rememberReorderableLazyListState(lazyListState) { _, _ -> },
                    savedKey = { "saved-${it.id}" },
                    onToggleReorder = { reorderToggles++ },
                    onPlay = {},
                    onEditStation = {},
                    onRemoveStation = {},
                    onRemoveRecentStation = {},
                    onMoveStation = { _, _ -> },
                    onPersistReorder = {},
                    onClearRecents = {},
                    onAddByUrl = { added++ },
                    onImport = { imported++ },
                    onExport = {},
                    onExportBackup = {},
                    onSelectTimeframe = {},
                    onOpenHeardHistory = {},
                    onPlayDefaultStream = {},
                    onFindStations = { found++ }
                )
            }
        }
    }

    @Test
    fun `an empty library leads to finding stations, and still offers adding by URL and importing`() {
        setContent()

        composeRule.onNodeWithText("Stations you save or play will show up here.").assertIsDisplayed()
        composeRule.onNodeWithText("Find stations").performClick()
        composeRule.onNodeWithText("Add station by URL").performClick()
        composeRule.onNodeWithText("Import stations").performClick()
        composeRule.onNodeWithText("Recently Heard").assertIsDisplayed()

        assertThat(listOf(found, added, imported)).isEqualTo(listOf(1, 1, 1))
    }

    @Test
    fun `the saved stations' header controls are full-size touch targets`() {
        setContent(
            savedStations = listOf(
                Station(id = "a", name = "Station A", url = "https://a"),
                Station(id = "b", name = "Station B", url = "https://b")
            )
        )

        // Its own node, not only the padding around it. On a phone a text button's node is
        // 40 dp tall, and centring that in 48 dp came to 47.6 dp of target at 420 dpi. A guard
        // only: Robolectric's glyphs are tall enough to hide the difference, so the 48 dp was
        // measured on an emulator.
        composeRule.onNodeWithText("Reorder")
            .assertHeightIsAtLeast(48.dp)
            .assertWidthIsAtLeast(48.dp)
            .performClick()
        assertThat(reorderToggles).isEqualTo(1)

        val menu = composeRule.onNodeWithContentDescription("More options").fetchSemanticsNode().touchBoundsInRoot
        assertThat(menu.height).isGreaterThanOrEqualTo(48f)
        assertThat(menu.width).isGreaterThanOrEqualTo(48f)
    }
}
