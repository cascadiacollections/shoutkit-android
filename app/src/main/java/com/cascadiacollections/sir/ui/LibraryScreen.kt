package com.cascadiacollections.sir.ui

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.Badge
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.cascadiacollections.sir.AppDirectory
import com.cascadiacollections.sir.PlaybackStatus
import com.cascadiacollections.sir.PlaylistImportResult
import com.cascadiacollections.sir.R
import com.cascadiacollections.sir.RadioBrowserViewModel
import com.cascadiacollections.sir.core.model.Station
import com.cascadiacollections.sir.core.persistence.FavoritesBackupCodec
import com.cascadiacollections.sir.core.persistence.HeardTrack
import com.cascadiacollections.sir.core.persistence.SettingsRepository
import com.cascadiacollections.sir.core.persistence.StationCollections
import com.cascadiacollections.sir.core.persistence.TopTrack
import com.cascadiacollections.sir.core.persistence.TopTracks
import com.cascadiacollections.sir.core.persistence.TopTracksTimeframe
import com.cascadiacollections.sir.core.persistence.TrackHistoryRepository
import com.cascadiacollections.sir.core.playback.StreamFailure
import com.cascadiacollections.sir.ui.icons.Backup
import com.cascadiacollections.sir.ui.icons.DragHandle
import com.cascadiacollections.sir.ui.icons.FileDownload
import com.cascadiacollections.sir.ui.icons.FileUpload
import com.cascadiacollections.sir.ui.icons.QueueMusic
import com.cascadiacollections.sir.ui.theme.SirTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.ReorderableLazyListState
import sh.calvin.reorderable.rememberReorderableLazyListState

/**
 * Saved stations, listening history, Top Tracks and the Recently Heard drill-in.
 *
 * Everything lives in one scrolling list rather than nested lazy lists, so the whole tab
 * scrolls as a single surface. Saved stations can be reordered by dragging in reorder mode
 * (or with the "Move up"/"Move down" accessibility actions at any time); the dragged order
 * is held locally and persisted once, when the drag ends.
 */
@Composable
fun LibraryScreen(
    settingsRepository: SettingsRepository,
    modifier: Modifier = Modifier,
    playbackStatus: PlaybackStatus = PlaybackStatus.LIVE,
    playbackFailure: StreamFailure? = null,
    onOpenRecentlyHeard: () -> Unit = {},
    onFindStations: () -> Unit = {},
    viewModel: RadioBrowserViewModel = viewModel(
        factory = RadioBrowserViewModel.Factory(
            directory = AppDirectory.instance,
            settingsRepository = settingsRepository,
            trackHistoryRepository = TrackHistoryRepository(LocalContext.current.applicationContext)
        )
    )
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    val uiState by viewModel.uiState.collectAsState()

    var editingStation by remember { mutableStateOf<Station?>(null) }
    var addingStation by rememberSaveable { mutableStateOf(false) }
    var reordering by rememberSaveable { mutableStateOf(false) }
    var topTracksTimeframe by rememberSaveable { mutableStateOf(TopTracksTimeframe.WEEK) }

    // The order shown while dragging. Re-seeded whenever the persisted list changes, which
    // (being a data-class list) only happens on a real change, not on unrelated writes.
    var savedOrder by remember(uiState.savedStations) { mutableStateOf(uiState.savedStations) }

    // Removing is a swipe (or the edit sheet, or a TalkBack action), with no confirmation, so
    // every removal can be undone from the snackbar. One at a time: a second removal replaces
    // the first one's snackbar.
    val snackbarHostState = remember { SnackbarHostState() }
    // How many times each station has been brought back by Undo. Part of the row keys, so a
    // restored row is a new row with a fresh swipe state (see [SwipeToRemove]).
    val restoreCounts = remember { mutableStateMapOf<String, Int>() }
    val savedKey: (Station) -> String = { "saved-${it.id}-${restoreCounts[it.id] ?: 0}" }
    val undoLabel = stringResource(R.string.undo)
    val removedMessage = stringResource(R.string.station_removed)
    val offerUndo: (() -> Unit) -> Unit = { undo ->
        scope.launch {
            snackbarHostState.currentSnackbarData?.dismiss()
            val result = snackbarHostState.showSnackbar(
                message = removedMessage,
                actionLabel = undoLabel,
                // Long: this is the only way back from a removal that took one swipe.
                duration = SnackbarDuration.Long
            )
            if (result == SnackbarResult.ActionPerformed) undo()
        }
    }
    val removeSaved: (Station) -> Unit = { station ->
        val order = savedOrder.map { it.id }
        viewModel.removeStation(station.id)
        offerUndo {
            restoreCounts[station.id] = (restoreCounts[station.id] ?: 0) + 1
            viewModel.restoreSavedStation(station, order)
        }
    }
    val removeRecent: (Station) -> Unit = { station ->
        val index = uiState.recentStations.indexOfFirst { it.id == station.id }
        val wasHidden = station.id in uiState.hiddenRecentStationIds
        viewModel.removeRecentStation(station.id)
        offerUndo {
            restoreCounts[station.id] = (restoreCounts[station.id] ?: 0) + 1
            viewModel.restoreRecentStation(station, index.coerceAtLeast(0), hidden = wasHidden)
        }
    }
    val topTracks = remember(uiState.heardTracks, topTracksTimeframe) {
        TopTracks.rank(uiState.heardTracks, topTracksTimeframe, nowMillis = System.currentTimeMillis())
    }

    val lazyListState = rememberLazyListState()
    val reorderState = rememberReorderableLazyListState(lazyListState) { from, to ->
        val fromIndex = savedOrder.indexOfFirst { savedKey(it) == from.key }
        val toIndex = savedOrder.indexOfFirst { savedKey(it) == to.key }
        if (fromIndex >= 0 && toIndex >= 0) {
            savedOrder = savedOrder.toMutableList().apply { add(toIndex, removeAt(fromIndex)) }
        }
    }

    val showImportResult: (PlaylistImportResult) -> Unit = { result ->
        val message = when (result) {
            is PlaylistImportResult.Empty -> resources.getString(R.string.import_empty)

            is PlaylistImportResult.Unreadable -> resources.getString(R.string.import_unreadable)

            is PlaylistImportResult.Imported -> resources.getString(
                R.string.import_result,
                result.added,
                result.skipped
            )
        }
        Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
    }

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val text = readPlaylistText(context, uri)
            if (text == null) {
                Toast.makeText(context, resources.getString(R.string.import_failed), Toast.LENGTH_SHORT).show()
                return@launch
            }
            viewModel.importStations(text = text, fileName = displayName(context, uri), onResult = showImportResult)
        }
    }

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("audio/mpegurl")
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val written = writePlaylistText(context, uri, viewModel.exportPlaylist())
            Toast.makeText(
                context,
                resources.getString(if (written) R.string.export_success else R.string.export_failed),
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    val backupLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument(FavoritesBackupCodec.MIME_TYPE)
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val written = writePlaylistText(context, uri, viewModel.exportFavoritesBackup())
            Toast.makeText(
                context,
                resources.getString(if (written) R.string.export_success else R.string.export_failed),
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    editingStation?.let { station ->
        EditStationSheet(
            station = station,
            actions = stationAutomationActions(station),
            onDismiss = { editingStation = null },
            onRemove = {
                editingStation = null
                removeSaved(station)
            },
            onSave = { updated ->
                viewModel.saveStation(updated)
                editingStation = null
                Toast.makeText(context, resources.getString(R.string.station_updated), Toast.LENGTH_SHORT).show()
            }
        )
    }

    if (addingStation) {
        AddStationSheet(
            onDismiss = { addingStation = false },
            onAdd = { station ->
                addingStation = false
                viewModel.addStationByUrl(station) { added ->
                    val message = if (added) R.string.station_added else R.string.station_already_saved
                    Toast.makeText(context, resources.getString(message), Toast.LENGTH_SHORT).show()
                }
            }
        )
    }

    LibraryContent(
        savedStations = savedOrder,
        recentStations = uiState.recentStations,
        heardTracks = uiState.heardTracks,
        topTracks = topTracks,
        selectedStationId = uiState.selectedStationId,
        playbackStatus = playbackStatus,
        playbackFailure = playbackFailure,
        reordering = reordering,
        topTracksTimeframe = topTracksTimeframe,
        restoreCounts = restoreCounts,
        snackbarHostState = snackbarHostState,
        lazyListState = lazyListState,
        reorderState = reorderState,
        savedKey = savedKey,
        onToggleReorder = { reordering = !reordering },
        onPlay = viewModel::playStation,
        onEditStation = { editingStation = it },
        onRemoveStation = removeSaved,
        onRemoveRecentStation = removeRecent,
        onMoveStation = viewModel::moveSavedStation,
        onPersistReorder = { viewModel.reorderSavedStations(savedOrder.map { it.id }) },
        onClearRecents = viewModel::clearRecentStations,
        onAddByUrl = { addingStation = true },
        onImport = { importLauncher.launch(arrayOf("*/*")) },
        onExport = { exportLauncher.launch("sir_stations.m3u") },
        onExportBackup = { backupLauncher.launch(FavoritesBackupCodec.DEFAULT_FILE_NAME) },
        onSelectTimeframe = { topTracksTimeframe = it },
        onOpenHeardHistory = onOpenRecentlyHeard,
        onPlayDefaultStream = viewModel::playDefaultStream,
        modifier = modifier,
        onFindStations = onFindStations
    )
}

/**
 * Stateless body of [LibraryScreen], split out so previews and screenshot checks can
 * render saved stations, recents and Top Tracks from fixture lists.
 */
@Composable
internal fun LibraryContent(
    savedStations: List<Station>,
    recentStations: List<Station>,
    heardTracks: List<HeardTrack>,
    topTracks: List<TopTrack>,
    selectedStationId: String?,
    playbackStatus: PlaybackStatus,
    playbackFailure: StreamFailure?,
    reordering: Boolean,
    topTracksTimeframe: TopTracksTimeframe,
    restoreCounts: Map<String, Int>,
    snackbarHostState: SnackbarHostState,
    lazyListState: LazyListState,
    reorderState: ReorderableLazyListState,
    savedKey: (Station) -> String,
    onToggleReorder: () -> Unit,
    onPlay: (Station) -> Unit,
    onEditStation: (Station) -> Unit,
    onRemoveStation: (Station) -> Unit,
    onRemoveRecentStation: (Station) -> Unit,
    onMoveStation: (Int, Int) -> Unit,
    onPersistReorder: () -> Unit,
    onClearRecents: () -> Unit,
    onAddByUrl: () -> Unit,
    onImport: () -> Unit,
    onExport: () -> Unit,
    onExportBackup: () -> Unit,
    onSelectTimeframe: (TopTracksTimeframe) -> Unit,
    onOpenHeardHistory: () -> Unit,
    onPlayDefaultStream: () -> Unit,
    modifier: Modifier = Modifier,
    onFindStations: () -> Unit = {}
) {
    if (savedStations.isEmpty() && recentStations.isEmpty() && heardTracks.isEmpty()) {
        LibraryEmptyState(
            onFindStations = onFindStations,
            onAddByUrl = onAddByUrl,
            onImport = onImport,
            onOpenHeardHistory = onOpenHeardHistory,
            modifier = modifier
        )
        return
    }

    Box(modifier = modifier.fillMaxSize()) {
        LazyColumn(state = lazyListState, modifier = Modifier.fillMaxSize()) {
            librarySavedStations(
                savedStations = savedStations,
                selectedStationId = selectedStationId,
                playbackStatus = playbackStatus,
                playbackFailure = playbackFailure,
                reordering = reordering,
                reorderState = reorderState,
                savedKey = savedKey,
                onToggleReorder = onToggleReorder,
                onPlay = onPlay,
                onEditStation = onEditStation,
                onRemoveStation = onRemoveStation,
                onMoveStation = onMoveStation,
                onPersistReorder = onPersistReorder,
                onAddByUrl = onAddByUrl,
                onImport = onImport,
                onExport = onExport,
                onExportBackup = onExportBackup
            )
            libraryRecentStations(
                recentStations = recentStations,
                selectedStationId = selectedStationId,
                playbackStatus = playbackStatus,
                playbackFailure = playbackFailure,
                restoreCounts = restoreCounts,
                onPlay = onPlay,
                onRemoveRecentStation = onRemoveRecentStation,
                onClearRecents = onClearRecents
            )
            libraryTopTracks(
                heardTracks = heardTracks,
                topTracks = topTracks,
                topTracksTimeframe = topTracksTimeframe,
                onSelectTimeframe = onSelectTimeframe
            )
            item(key = "recently-heard") {
                HorizontalDivider()
                RecentlyHeardRow(count = heardTracks.size, onClick = onOpenHeardHistory)
            }
            if (selectedStationId != null) {
                item(key = "default-stream") {
                    HorizontalDivider()
                    TextButton(
                        onClick = onPlayDefaultStream,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp)
                    ) {
                        Text(stringResource(R.string.play_default_stream))
                    }
                }
            }
        }
        SnackbarHost(hostState = snackbarHostState, modifier = Modifier.align(Alignment.BottomCenter))
    }
}

@Composable
private fun LibraryEmptyState(
    onFindStations: () -> Unit,
    onAddByUrl: () -> Unit,
    onImport: () -> Unit,
    onOpenHeardHistory: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(modifier = modifier.fillMaxSize()) {
        Text(
            text = stringResource(R.string.library_empty),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(16.dp)
        )
        // The way most listeners fill a library, so it is the filled button; adding by URL
        // and importing are for the few who arrive with stations in hand.
        FindStationsButton(onClick = onFindStations, modifier = Modifier.padding(start = 16.dp, bottom = 8.dp))
        NoSavedStationsActions(
            onAddByUrl = onAddByUrl,
            onImport = onImport
        )
        HorizontalDivider()
        RecentlyHeardRow(count = 0, onClick = onOpenHeardHistory)
    }
}

private fun LazyListScope.librarySavedStations(
    savedStations: List<Station>,
    selectedStationId: String?,
    playbackStatus: PlaybackStatus,
    playbackFailure: StreamFailure?,
    reordering: Boolean,
    reorderState: ReorderableLazyListState,
    savedKey: (Station) -> String,
    onToggleReorder: () -> Unit,
    onPlay: (Station) -> Unit,
    onEditStation: (Station) -> Unit,
    onRemoveStation: (Station) -> Unit,
    onMoveStation: (Int, Int) -> Unit,
    onPersistReorder: () -> Unit,
    onAddByUrl: () -> Unit,
    onImport: () -> Unit,
    onExport: () -> Unit,
    onExportBackup: () -> Unit
) {
    if (savedStations.isEmpty()) {
        item(key = "import-row") {
            NoSavedStationsActions(
                onAddByUrl = onAddByUrl,
                onImport = onImport
            )
        }
        return
    }
    item(key = "saved-header") {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SectionHeader(stringResource(R.string.saved_stations), Modifier.weight(1f))
            if (savedStations.size > 1) {
                // Down by half the header's extra top padding, onto the header's own line. As
                // tall as a touch target in its own right: a text button's own height falls a
                // fraction of a dp short of 48, and its node is what a switch or TalkBack acts on.
                TextButton(
                    onClick = onToggleReorder,
                    modifier = Modifier
                        .padding(top = 8.dp)
                        .heightIn(min = MIN_TOUCH_TARGET)
                ) {
                    Text(stringResource(if (reordering) R.string.done else R.string.reorder_stations))
                }
            }
            ImportExportMenu(
                onAddByUrl = onAddByUrl,
                onImport = onImport,
                onExport = onExport,
                onExportBackup = onExportBackup
            )
        }
    }
    itemsIndexed(savedStations, key = { _, station -> savedKey(station) }) { index, station ->
        LibrarySavedStationRow(
            station = station,
            index = index,
            lastIndex = savedStations.lastIndex,
            selectedStationId = selectedStationId,
            playbackStatus = playbackStatus,
            playbackFailure = playbackFailure,
            reordering = reordering,
            reorderState = reorderState,
            itemKey = savedKey(station),
            onPlay = onPlay,
            onEditStation = onEditStation,
            onRemoveStation = onRemoveStation,
            onMoveStation = onMoveStation,
            onPersistReorder = onPersistReorder
        )
    }
}

@Composable
private fun LazyItemScope.LibrarySavedStationRow(
    station: Station,
    index: Int,
    lastIndex: Int,
    selectedStationId: String?,
    playbackStatus: PlaybackStatus,
    playbackFailure: StreamFailure?,
    reordering: Boolean,
    reorderState: ReorderableLazyListState,
    itemKey: String,
    onPlay: (Station) -> Unit,
    onEditStation: (Station) -> Unit,
    onRemoveStation: (Station) -> Unit,
    onMoveStation: (Int, Int) -> Unit,
    onPersistReorder: () -> Unit
) {
    ReorderableItem(reorderState, key = itemKey, enabled = reordering) { isDragging ->
        val elevation by animateDpAsState(if (isDragging) 6.dp else 0.dp, label = "dragElevation")
        val moveUp = stringResource(R.string.move_up)
        val moveDown = stringResource(R.string.move_down)
        val removeLabel = stringResource(R.string.remove_station)
        SwipeToRemove(enabled = !reordering, onRemove = { onRemoveStation(station) }) {
            Surface(shadowElevation = elevation) {
                StationRow(
                    station = station,
                    isPlaying = station.id == selectedStationId,
                    playback = playbackStatus,
                    failure = playbackFailure,
                    onPlay = { onPlay(station) },
                    onLongClick = if (reordering) null else ({ onEditStation(station) }),
                    modifier = Modifier.semantics {
                        customActions = listOfNotNull(
                            CustomAccessibilityAction(moveUp) {
                                onMoveStation(index, index - 1)
                                true
                            }.takeIf { index > 0 },
                            CustomAccessibilityAction(moveDown) {
                                onMoveStation(index, index + 1)
                                true
                            }.takeIf { index < lastIndex },
                            CustomAccessibilityAction(removeLabel) {
                                onRemoveStation(station)
                                true
                            }
                        )
                    },
                    trailing = if (reordering) {
                        {
                            IconButton(
                                onClick = {},
                                modifier = Modifier.draggableHandle(
                                    onDragStopped = onPersistReorder
                                )
                            ) {
                                Icon(
                                    Icons.Default.DragHandle,
                                    contentDescription = stringResource(R.string.drag_to_reorder)
                                )
                            }
                        }
                    } else {
                        null
                    }
                )
            }
        }
    }
}

private fun LazyListScope.libraryRecentStations(
    recentStations: List<Station>,
    selectedStationId: String?,
    playbackStatus: PlaybackStatus,
    playbackFailure: StreamFailure?,
    restoreCounts: Map<String, Int>,
    onPlay: (Station) -> Unit,
    onRemoveRecentStation: (Station) -> Unit,
    onClearRecents: () -> Unit
) {
    if (recentStations.isEmpty()) return
    item(key = "recent-header") {
        SectionHeader(stringResource(R.string.recent_stations))
    }
    items(
        recentStations.take(StationCollections.RECENT_LIBRARY_LIMIT),
        key = { "recent-${it.id}-${restoreCounts[it.id] ?: 0}" }
    ) { station ->
        val removeLabel = stringResource(R.string.remove_from_recents)
        SwipeToRemove(enabled = true, onRemove = { onRemoveRecentStation(station) }) {
            StationRow(
                station = station,
                isPlaying = station.id == selectedStationId,
                playback = playbackStatus,
                failure = playbackFailure,
                onPlay = { onPlay(station) },
                modifier = Modifier.semantics {
                    customActions = listOf(
                        CustomAccessibilityAction(removeLabel) {
                            onRemoveRecentStation(station)
                            true
                        }
                    )
                }
            )
        }
    }
    item(key = "recent-clear") {
        TextButton(
            onClick = onClearRecents,
            // The button's own padding brings its label to the 16 dp margin of the rows above.
            modifier = Modifier.padding(horizontal = 4.dp)
        ) {
            Text(stringResource(R.string.clear_recent_stations))
        }
    }
}

private fun LazyListScope.libraryTopTracks(
    heardTracks: List<HeardTrack>,
    topTracks: List<TopTrack>,
    topTracksTimeframe: TopTracksTimeframe,
    onSelectTimeframe: (TopTracksTimeframe) -> Unit
) {
    if (heardTracks.isEmpty()) return
    item(key = "top-header") {
        SectionHeader(stringResource(R.string.top_tracks))
        TopTracksTimeframePicker(
            selected = topTracksTimeframe,
            onSelect = onSelectTimeframe
        )
    }
    if (topTracks.isEmpty()) {
        item(key = "top-empty") {
            Text(
                text = stringResource(R.string.top_tracks_empty),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(16.dp)
            )
        }
    } else {
        items(topTracks, key = ::topTrackItemKey) { track ->
            TopTrackRow(title = track.title, artist = track.artist, playCount = track.playCount) {
                TrackArtwork(track.artworkUrl)
            }
        }
    }
}

/**
 * Unambiguous Compose list key for a ranked [TopTrack]. Length-prefixing the lowercased title
 * prevents distinct `(title, artist)` pairs that contain control or separator characters from
 * colliding and crashing [LazyColumn].
 */
internal fun topTrackItemKey(track: TopTrack): String {
    val title = track.title.lowercase()
    val artist = track.artist.lowercase()
    return "top-${title.length}:$title:$artist"
}

/**
 * A row that is removed by swiping it off either side, over a "delete" backdrop. The list
 * drops the row when [onRemove] runs, so this only has to report the swipe once it settles.
 *
 * The swipe state is saved under the row's list key. A row that Undo brings back under the
 * same key would come back already swiped away and remove itself again, which is why the
 * list keys carry a restore count (see `restoreCounts` in [LibraryScreen]).
 */
@Composable
internal fun SwipeToRemove(
    enabled: Boolean,
    onRemove: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    val state = rememberSwipeToDismissBoxState()
    val currentOnRemove by rememberUpdatedState(onRemove)
    LaunchedEffect(state.currentValue) {
        if (state.currentValue != SwipeToDismissBoxValue.Settled) currentOnRemove()
    }
    SwipeToDismissBox(
        state = state,
        modifier = modifier,
        gesturesEnabled = enabled,
        backgroundContent = {
            // The backdrop is only drawn while the row is off centre. At rest the row covers
            // it, except at the row's rounded corners, where it showed as red slivers.
            val direction = state.dismissDirection
            if (direction != SwipeToDismissBoxValue.Settled) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag(SWIPE_TO_REMOVE_BACKDROP_TAG)
                        .background(MaterialTheme.colorScheme.errorContainer)
                        .padding(horizontal = 24.dp),
                    contentAlignment = if (direction == SwipeToDismissBoxValue.StartToEnd) {
                        Alignment.CenterStart
                    } else {
                        Alignment.CenterEnd
                    }
                ) {
                    Icon(
                        Icons.Default.Delete,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onErrorContainer
                    )
                }
            }
        }
    ) {
        content()
    }
}

/** Test tag on [SwipeToRemove]'s "delete" backdrop, which only exists mid-swipe. */
internal const val SWIPE_TO_REMOVE_BACKDROP_TAG = "swipeToRemoveBackdrop"

@Composable
private fun TopTracksTimeframePicker(selected: TopTracksTimeframe, onSelect: (TopTracksTimeframe) -> Unit) {
    val options = TopTracksTimeframe.entries
    SingleChoiceSegmentedButtonRow(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)
    ) {
        options.forEachIndexed { index, timeframe ->
            SegmentedButton(
                selected = timeframe == selected,
                onClick = { onSelect(timeframe) },
                shape = SegmentedButtonDefaults.itemShape(index = index, count = options.size)
            ) {
                Text(
                    stringResource(
                        when (timeframe) {
                            TopTracksTimeframe.WEEK -> R.string.top_tracks_week
                            TopTracksTimeframe.MONTH -> R.string.top_tracks_month
                            TopTracksTimeframe.ALL_TIME -> R.string.top_tracks_all_time
                        }
                    ),
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
private fun RecentlyHeardRow(count: Int, onClick: () -> Unit) {
    ListItem(
        modifier = Modifier.clickable(onClick = onClick),
        leadingContent = { Icon(Icons.AutoMirrored.Filled.QueueMusic, contentDescription = null) },
        trailingContent = {
            if (count > 0) {
                Badge { Text(count.toString()) }
            }
        }
    ) {
        Text(stringResource(R.string.recently_heard))
    }
}

/**
 * One Top Tracks row: artwork, title over artist, and the play count. One TalkBack stop
 * ("Title, Artist, played 3 times") rather than three, and the count read in words: "3×"
 * came out as "3 multiplication sign".
 */
@Composable
internal fun TopTrackRow(
    title: String,
    artist: String,
    playCount: Int,
    modifier: Modifier = Modifier,
    artwork: @Composable () -> Unit = {}
) {
    val playCountDescription = pluralStringResource(R.plurals.top_track_play_count_description, playCount, playCount)
    ListItem(
        modifier = modifier.semantics(mergeDescendants = true) {},
        leadingContent = artwork,
        supportingContent = {
            Text(artist, maxLines = 1, overflow = TextOverflow.Ellipsis)
        },
        trailingContent = {
            Text(
                text = stringResource(R.string.top_track_play_count, playCount),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.clearAndSetSemantics { contentDescription = playCountDescription }
            )
        }
    ) {
        Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/**
 * Import and export for the saved stations, behind one "More options" button in the section
 * header. Three unlabelled icons used to sit on a row of their own here; a menu names each
 * action and gives the row back to the list.
 */
@Composable
private fun ImportExportMenu(
    onAddByUrl: () -> Unit,
    onImport: () -> Unit,
    onExport: () -> Unit,
    onExportBackup: () -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    Box(modifier = Modifier.padding(end = 4.dp)) {
        IconButton(onClick = { expanded = true }) {
            Icon(Icons.Default.MoreVert, contentDescription = stringResource(R.string.more_options))
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.add_station_by_url)) },
                leadingIcon = { Icon(Icons.Default.Add, contentDescription = null) },
                onClick = {
                    expanded = false
                    onAddByUrl()
                }
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.import_stations)) },
                leadingIcon = { Icon(Icons.Default.FileUpload, contentDescription = null) },
                onClick = {
                    expanded = false
                    onImport()
                }
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.export_stations)) },
                leadingIcon = { Icon(Icons.Default.FileDownload, contentDescription = null) },
                onClick = {
                    expanded = false
                    onExport()
                }
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.export_favorites_backup)) },
                leadingIcon = { Icon(Icons.Default.Backup, contentDescription = null) },
                onClick = {
                    expanded = false
                    onExportBackup()
                }
            )
        }
    }
}

/**
 * With no saved stations there is nothing to export, so the ways to add some get labelled
 * buttons instead of the menu.
 */
@Composable
private fun NoSavedStationsActions(onAddByUrl: () -> Unit, onImport: () -> Unit) {
    FlowRow(modifier = Modifier.padding(horizontal = 4.dp)) {
        TextButton(onClick = onAddByUrl) {
            Icon(Icons.Default.Add, contentDescription = null)
            Text(stringResource(R.string.add_station_by_url), modifier = Modifier.padding(start = 8.dp))
        }
        TextButton(onClick = onImport) {
            Icon(Icons.Default.FileUpload, contentDescription = null)
            Text(stringResource(R.string.import_stations), modifier = Modifier.padding(start = 8.dp))
        }
    }
}

/** Reads the document at [uri] as text, or null if it couldn't be opened/read. */
private suspend fun readPlaylistText(context: Context, uri: Uri): String? = withContext(Dispatchers.IO) {
    runCatching {
        context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
    }.getOrNull()
}

/** Writes [text] to the document at [uri]; returns whether the write succeeded. */
private suspend fun writePlaylistText(context: Context, uri: Uri, text: String): Boolean = withContext(Dispatchers.IO) {
    runCatching {
        context.contentResolver.openOutputStream(uri)?.bufferedWriter()?.use { it.write(text) }
    }.isSuccess
}

/**
 * The picked document's display name, used to tell PLS from M3U (and as a fallback signal
 * for a JSON backup). Content pickers rarely report a trustworthy MIME type for playlist
 * files, so the file extension is the more reliable signal.
 */
private fun displayName(context: Context, uri: Uri): String? = runCatching {
    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
        ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
}.getOrNull() ?: uri.lastPathSegment

@Preview(showBackground = true, name = "Library", widthDp = 400, heightDp = 800)
@Composable
private fun LibraryPreview() {
    val saved = PreviewFixtures.stations.take(2)
    val lazyListState = rememberLazyListState()
    SirTheme {
        LibraryContent(
            savedStations = saved,
            recentStations = listOf(PreviewFixtures.soma),
            heardTracks = PreviewFixtures.heardTracks,
            topTracks = PreviewFixtures.topTracks,
            selectedStationId = PreviewFixtures.kexp.id,
            playbackStatus = PlaybackStatus.LIVE,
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
            onAddByUrl = {},
            onImport = {},
            onExport = {},
            onExportBackup = {},
            onSelectTimeframe = {},
            onOpenHeardHistory = {},
            onPlayDefaultStream = {}
        )
    }
}

@Preview(showBackground = true, name = "Library empty", widthDp = 400, heightDp = 480)
@Composable
private fun LibraryEmptyPreview() {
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
            onAddByUrl = {},
            onImport = {},
            onExport = {},
            onExportBackup = {},
            onSelectTimeframe = {},
            onOpenHeardHistory = {},
            onPlayDefaultStream = {}
        )
    }
}

@Preview(showBackground = true, name = "Top track row")
@Composable
private fun TopTrackRowPreview() {
    SirTheme {
        TopTrackRow(
            title = "Sweet Home Alabama",
            artist = "Lynyrd Skynyrd",
            playCount = 4
        ) {
            TrackArtwork(artworkUrl = null)
        }
    }
}

/** The least a control may measure in either direction and still be easy to hit. */
private val MIN_TOUCH_TARGET = 48.dp
