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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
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
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.cascadiacollections.sir.AppDirectory
import com.cascadiacollections.sir.PlaybackStatus
import com.cascadiacollections.sir.PlaylistImportResult
import com.cascadiacollections.sir.R
import com.cascadiacollections.sir.RadioBrowserViewModel
import com.cascadiacollections.sir.core.model.Station
import com.cascadiacollections.sir.core.persistence.FavoritesBackupCodec
import com.cascadiacollections.sir.core.persistence.SettingsRepository
import com.cascadiacollections.sir.core.persistence.StationCollections
import com.cascadiacollections.sir.core.persistence.TopTracks
import com.cascadiacollections.sir.core.persistence.TopTracksTimeframe
import com.cascadiacollections.sir.core.persistence.TrackHistoryRepository
import com.cascadiacollections.sir.core.playback.StreamFailure
import com.cascadiacollections.sir.ui.icons.Backup
import com.cascadiacollections.sir.ui.icons.DragHandle
import com.cascadiacollections.sir.ui.icons.FileDownload
import com.cascadiacollections.sir.ui.icons.FileUpload
import com.cascadiacollections.sir.ui.icons.QueueMusic
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import sh.calvin.reorderable.ReorderableItem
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
        viewModel.removeRecentStation(station.id)
        offerUndo {
            restoreCounts[station.id] = (restoreCounts[station.id] ?: 0) + 1
            viewModel.restoreRecentStation(station, index.coerceAtLeast(0))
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

    if (uiState.savedStations.isEmpty() && uiState.recentStations.isEmpty() && uiState.heardTracks.isEmpty()) {
        Column(modifier = modifier.fillMaxSize()) {
            Text(
                text = stringResource(R.string.library_empty),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(16.dp)
            )
            NoSavedStationsActions(
                onAddByUrl = { addingStation = true },
                onImport = { importLauncher.launch(arrayOf("*/*")) }
            )
            HorizontalDivider()
            RecentlyHeardRow(count = 0, onClick = onOpenRecentlyHeard)
        }
        return
    }

    Box(modifier = modifier.fillMaxSize()) {
        LazyColumn(state = lazyListState, modifier = Modifier.fillMaxSize()) {
            if (savedOrder.isNotEmpty()) {
                item(key = "saved-header") {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        SectionHeader(stringResource(R.string.saved_stations), Modifier.weight(1f))
                        if (savedOrder.size > 1) {
                            TextButton(onClick = { reordering = !reordering }) {
                                Text(stringResource(if (reordering) R.string.done else R.string.reorder_stations))
                            }
                        }
                        ImportExportMenu(
                            onAddByUrl = { addingStation = true },
                            onImport = { importLauncher.launch(arrayOf("*/*")) },
                            onExport = { exportLauncher.launch("sir_stations.m3u") },
                            onExportBackup = {
                                backupLauncher.launch(FavoritesBackupCodec.DEFAULT_FILE_NAME)
                            }
                        )
                    }
                }
                itemsIndexed(savedOrder, key = { _, station -> savedKey(station) }) { index, station ->
                    ReorderableItem(reorderState, key = savedKey(station), enabled = reordering) { isDragging ->
                        val elevation by animateDpAsState(if (isDragging) 6.dp else 0.dp, label = "dragElevation")
                        val moveUp = stringResource(R.string.move_up)
                        val moveDown = stringResource(R.string.move_down)
                        val removeLabel = stringResource(R.string.remove_station)
                        SwipeToRemove(enabled = !reordering, onRemove = { removeSaved(station) }) {
                            Surface(shadowElevation = elevation) {
                                StationRow(
                                    station = station,
                                    isPlaying = station.id == uiState.selectedStationId,
                                    playback = playbackStatus,
                                    failure = playbackFailure,
                                    onPlay = { viewModel.playStation(station) },
                                    onLongClick = if (reordering) null else ({ editingStation = station }),
                                    modifier = Modifier.semantics {
                                        customActions = listOfNotNull(
                                            CustomAccessibilityAction(moveUp) {
                                                viewModel.moveSavedStation(index, index - 1)
                                                true
                                            }.takeIf { index > 0 },
                                            CustomAccessibilityAction(moveDown) {
                                                viewModel.moveSavedStation(index, index + 1)
                                                true
                                            }.takeIf { index < savedOrder.lastIndex },
                                            // A swipe is not something TalkBack can do, so removing
                                            // is an action here too.
                                            CustomAccessibilityAction(removeLabel) {
                                                removeSaved(station)
                                                true
                                            }
                                        )
                                    },
                                    trailing = if (reordering) {
                                        {
                                            IconButton(
                                                onClick = {},
                                                modifier = Modifier.draggableHandle(
                                                    onDragStopped = {
                                                        viewModel.reorderSavedStations(savedOrder.map { it.id })
                                                    }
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
            } else {
                item(key = "import-row") {
                    NoSavedStationsActions(
                        onAddByUrl = { addingStation = true },
                        onImport = { importLauncher.launch(arrayOf("*/*")) }
                    )
                }
            }

            if (uiState.recentStations.isNotEmpty()) {
                item(key = "recent-header") {
                    HorizontalDivider()
                    SectionHeader(stringResource(R.string.recent_stations))
                }
                items(
                    uiState.recentStations.take(StationCollections.RECENT_LIBRARY_LIMIT),
                    key = { "recent-${it.id}-${restoreCounts[it.id] ?: 0}" }
                ) { station ->
                    val removeLabel = stringResource(R.string.remove_from_recents)
                    SwipeToRemove(enabled = true, onRemove = { removeRecent(station) }) {
                        StationRow(
                            station = station,
                            isPlaying = station.id == uiState.selectedStationId,
                            playback = playbackStatus,
                            failure = playbackFailure,
                            onPlay = { viewModel.playStation(station) },
                            modifier = Modifier.semantics {
                                customActions = listOf(
                                    CustomAccessibilityAction(removeLabel) {
                                        removeRecent(station)
                                        true
                                    }
                                )
                            }
                        )
                    }
                }
                item(key = "recent-clear") {
                    TextButton(
                        onClick = { viewModel.clearRecentStations() },
                        modifier = Modifier.padding(horizontal = 16.dp)
                    ) {
                        Text(stringResource(R.string.clear_recent_stations))
                    }
                }
            }

            if (uiState.heardTracks.isNotEmpty()) {
                item(key = "top-header") {
                    HorizontalDivider()
                    SectionHeader(stringResource(R.string.top_tracks))
                    TopTracksTimeframePicker(
                        selected = topTracksTimeframe,
                        onSelect = { topTracksTimeframe = it }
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
                    items(topTracks, key = {
                        "top-${it.title.lowercase()}\u001F${it.artist.lowercase()}"
                    }) { track ->
                        TopTrackRow(title = track.title, artist = track.artist, playCount = track.playCount) {
                            TrackArtwork(track.artworkUrl)
                        }
                    }
                }
            }

            item(key = "recently-heard") {
                HorizontalDivider()
                RecentlyHeardRow(count = uiState.heardTracks.size, onClick = onOpenRecentlyHeard)
            }

            // Escape hatch back to the app's own stream
            if (uiState.selectedStationId != null) {
                item(key = "default-stream") {
                    HorizontalDivider()
                    TextButton(
                        onClick = { viewModel.playDefaultStream() },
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

/** A section title, marked as a heading for TalkBack's heading navigation. */
@Composable
private fun SectionHeader(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier
            .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp)
            .semantics { heading() }
    )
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
