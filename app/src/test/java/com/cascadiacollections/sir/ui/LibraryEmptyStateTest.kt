package com.cascadiacollections.sir.ui

import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.remember
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import assertk.assertThat
import assertk.assertions.isEqualTo
import com.cascadiacollections.sir.PlaybackStatus
import com.cascadiacollections.sir.core.persistence.TopTracksTimeframe
import com.cascadiacollections.sir.ui.theme.SirTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import sh.calvin.reorderable.rememberReorderableLazyListState

/** The library of a listener who has saved, played and heard nothing yet. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LibraryEmptyStateTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `an empty library leads to finding stations, and still offers adding by URL and importing`() {
        var found = 0
        var added = 0
        var imported = 0
        composeRule.setContent {
            val lazyListState = rememberLazyListState()
            SirTheme {
                LibraryContent(
                    savedStations = emptyList(),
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
                    onToggleReorder = {},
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

        composeRule.onNodeWithText("Stations you save or play will show up here.").assertIsDisplayed()
        composeRule.onNodeWithText("Find stations").performClick()
        composeRule.onNodeWithText("Add station by URL").performClick()
        composeRule.onNodeWithText("Import stations").performClick()
        composeRule.onNodeWithText("Recently Heard").assertIsDisplayed()

        assertThat(listOf(found, added, imported)).isEqualTo(listOf(1, 1, 1))
    }
}
