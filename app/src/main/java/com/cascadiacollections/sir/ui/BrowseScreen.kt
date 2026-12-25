@file:OptIn(
    ExperimentalMaterial3Api::class,
    ExperimentalMaterial3ExpressiveApi::class
)

package com.cascadiacollections.sir.ui

import android.content.res.Resources
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridItemSpanScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.cascadiacollections.sir.AppDirectory
import com.cascadiacollections.sir.PlaybackStatus
import com.cascadiacollections.sir.R
import com.cascadiacollections.sir.RadioBrowserViewModel
import com.cascadiacollections.sir.SearchPhase
import com.cascadiacollections.sir.SearchUiState
import com.cascadiacollections.sir.SearchViewModel
import com.cascadiacollections.sir.core.directory.GenreCuration
import com.cascadiacollections.sir.core.directory.SearchRanking
import com.cascadiacollections.sir.core.directory.StationSearchFilters
import com.cascadiacollections.sir.core.directory.Tag
import com.cascadiacollections.sir.core.model.Station
import com.cascadiacollections.sir.core.persistence.SettingsRepository
import com.cascadiacollections.sir.core.persistence.TrackHistoryRepository
import com.cascadiacollections.sir.core.playback.StreamFailure
import com.cascadiacollections.sir.ui.icons.FilterList
import com.cascadiacollections.sir.ui.theme.SirTheme

/** Compose UI test tags exposed by [BrowseScreen] and its filter sheet. */
object BrowseScreenTestTags {
    const val SEARCH_FIELD = "browse_search_field"
    const val FILTER_BUTTON = "browse_filter_button"
    const val FILTER_TAG_FIELD = "browse_filter_tag"
    const val FILTER_COUNTRY_FIELD = "browse_filter_country"
    const val FILTER_MIN_BITRATE = "browse_filter_min_bitrate"
    const val FILTER_MAX_BITRATE = "browse_filter_max_bitrate"
    const val FILTER_DONE = "browse_filter_done"
    const val FILTER_CLEAR = "browse_filter_clear"
    const val LISTEN_NOW_GRID = "browse_listen_now_grid"
    const val GENRE_CHIPS = "browse_genre_chips"
    const val OTHER_TAGS = "browse_other_tags"
}

/** Bitrate choices offered by the filter sheet, matching ShoutKit; null is "Any". */
internal val BITRATE_OPTIONS_KBPS: List<Int?> = listOf(null, 64, 96, 128, 160, 192, 256, 320)

/**
 * Station discovery: search-as-you-type, genre browse and filters, as on ShoutKit.
 *
 * Search state lives in [SearchViewModel]; saving and playing go through the
 * [RadioBrowserViewModel] shared with the library tab. The listener's own stations are on
 * the listen tab and in the library; here they only appear when a typed name matches them.
 */
@Composable
fun BrowseScreen(
    settingsRepository: SettingsRepository,
    modifier: Modifier = Modifier,
    playbackStatus: PlaybackStatus = PlaybackStatus.LIVE,
    playbackFailure: StreamFailure? = null,
    viewModel: RadioBrowserViewModel = viewModel(
        factory = RadioBrowserViewModel.Factory(
            directory = AppDirectory.instance,
            settingsRepository = settingsRepository,
            trackHistoryRepository = TrackHistoryRepository(LocalContext.current.applicationContext)
        )
    ),
    searchViewModel: SearchViewModel = viewModel(
        factory = SearchViewModel.Factory(AppDirectory.instance)
    ),
    focusSearch: Boolean = false,
    onSearchFocus: () -> Unit = {},
    searchBarActions: @Composable () -> Unit = {}
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val browserState by viewModel.uiState.collectAsState()
    val searchState by searchViewModel.uiState.collectAsState()
    // Back in the foreground or back online: a failed search, genre or popular list loads again.
    RetryOnReturn(searchViewModel::retryFailed)
    val savedIds = remember(browserState.savedStations) {
        browserState.savedStations.mapTo(HashSet()) { it.id }
    }
    // A typed name is matched against the listener's own stations first: no network needed,
    // so they are there at once and when the directory cannot answer.
    val localMatches = remember(searchState.query, searchState.selectedGenre, browserState) {
        if (searchState.selectedGenre != null) {
            emptyList()
        } else {
            // Not the recents the listener hid: "Your Stations" here is the same set as on Listen.
            SearchRanking.localMatches(searchState.query, browserState.savedStations, browserState.shownRecentStations)
        }
    }

    BrowseContent(
        state = searchState,
        savedStationIds = savedIds,
        selectedStationId = browserState.selectedStationId,
        playbackStatus = playbackStatus,
        playbackFailure = playbackFailure,
        onQueryChange = searchViewModel::onQueryChange,
        onSubmit = searchViewModel::submit,
        onSelectGenre = searchViewModel::selectGenre,
        onFiltersChange = searchViewModel::setFilters,
        onRetry = searchViewModel::retry,
        onPlay = viewModel::playStation,
        onRefresh = searchViewModel::refresh,
        onRetryPopular = searchViewModel::retryPopular,
        localMatches = localMatches,
        focusSearch = focusSearch,
        onSearchFocus = onSearchFocus,
        searchBarActions = searchBarActions,
        isOffline = rememberIsOffline(),
        onToggleSaved = { station, isSaved ->
            if (isSaved) {
                viewModel.removeStation(station.id)
                Toast.makeText(context, resources.getString(R.string.station_removed), Toast.LENGTH_SHORT).show()
            } else {
                viewModel.saveStation(station)
                Toast.makeText(context, resources.getString(R.string.station_saved), Toast.LENGTH_SHORT).show()
            }
        },
        modifier = modifier
    )
}

/** Stateless body of [BrowseScreen], split out so it can be tested without a directory. */
@Composable
fun BrowseContent(
    state: SearchUiState,
    savedStationIds: Set<String>,
    selectedStationId: String?,
    onQueryChange: (String) -> Unit,
    onSubmit: () -> Unit,
    onSelectGenre: (Tag) -> Unit,
    onFiltersChange: (StationSearchFilters) -> Unit,
    onRetry: () -> Unit,
    onPlay: (Station) -> Unit,
    onToggleSaved: (Station, Boolean) -> Unit,
    modifier: Modifier = Modifier,
    playbackStatus: PlaybackStatus = PlaybackStatus.LIVE,
    playbackFailure: StreamFailure? = null,
    onRefresh: () -> Unit = {},
    onRetryPopular: () -> Unit = {},
    localMatches: List<Station> = emptyList(),
    focusSearch: Boolean = false,
    onSearchFocus: () -> Unit = {},
    searchBarActions: @Composable () -> Unit = {},
    isOffline: Boolean = false
) {
    var showFilters by rememberSaveable { mutableStateOf(false) }
    val keyboard = LocalSoftwareKeyboardController.current
    // One "More genres" state for the idle page and a genre's results, so the chip just tapped
    // is still where it was when the results replace the page.
    val genres = rememberSaveable(saver = GenreChipsState.Saver) { GenreChipsState() }
    val focusRequester = remember { FocusRequester() }
    val onFocused by rememberUpdatedState(onSearchFocus)
    LaunchedEffect(focusSearch) {
        if (focusSearch) {
            focusRequester.requestFocus()
            keyboard?.show()
            onFocused()
        }
    }
    val paneTitle = stringResource(R.string.tab_browse)

    // The search field is this tab's top bar: the tab is for finding, and a title bar that only
    // said "Browse" spent a sixth of the screen repeating the navigation bar. A screen reader
    // hears the name as the pane's title instead.
    Column(
        modifier = modifier
            .fillMaxSize()
            .semantics { this.paneTitle = paneTitle }
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            val fieldColor = MaterialTheme.colorScheme.surfaceContainerHigh
            OutlinedTextField(
                value = state.query,
                onValueChange = onQueryChange,
                placeholder = { Text(stringResource(R.string.search_stations_hint)) },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                singleLine = true,
                // A filled pill, as Material's search bar is; the outline is kept for focus,
                // where it tells a keyboard user where they are.
                shape = CircleShape,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = fieldColor,
                    unfocusedContainerColor = fieldColor,
                    unfocusedBorderColor = Color.Transparent
                ),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = {
                    onSubmit()
                    keyboard?.hide()
                }),
                modifier = Modifier
                    .weight(1f)
                    .focusRequester(focusRequester)
                    .testTag(BrowseScreenTestTags.SEARCH_FIELD),
                trailingIcon = {
                    if (state.query.isNotEmpty()) {
                        IconButton(onClick = { onQueryChange("") }) {
                            Icon(Icons.Default.Clear, contentDescription = stringResource(R.string.clear_search))
                        }
                    }
                }
            )
            FilterButton(
                active = state.filters.isActive,
                onClick = { showFilters = true }
            )
            searchBarActions()
        }

        if (state.phase == SearchPhase.Idle) {
            DiscoverContent(
                state = state,
                savedStationIds = savedStationIds,
                selectedStationId = selectedStationId,
                playbackStatus = playbackStatus,
                playbackFailure = playbackFailure,
                genreChips = genres,
                onSelectGenre = onSelectGenre,
                onPlay = onPlay,
                onToggleSaved = onToggleSaved,
                onRefresh = onRefresh,
                onRetryPopular = onRetryPopular,
                isOffline = isOffline,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            SearchResultsList(
                state = state,
                localMatches = localMatches,
                savedStationIds = savedStationIds,
                selectedStationId = selectedStationId,
                playbackStatus = playbackStatus,
                playbackFailure = playbackFailure,
                genreChips = genres,
                onSelectGenre = onSelectGenre,
                onFiltersChange = onFiltersChange,
                onRetry = onRetry,
                onPlay = onPlay,
                onToggleSaved = onToggleSaved,
                isOffline = isOffline
            )
        }
    }

    if (showFilters) {
        FilterSheet(
            filters = state.filters,
            onApply = onFiltersChange,
            onDismiss = { showFilters = false }
        )
    }
}

/**
 * The idle browse tab, for coming across something new: genres to browse by, then the
 * directory's popular stations, in one pull-to-refresh grid so the whole page scrolls together.
 *
 * The listener's own stations are on the Listen tab, so nothing here repeats them and the
 * first popular stations are on screen without scrolling. Tiles are three across on a phone;
 * at large text sizes, where a tile would cut every name short, the stations are rows.
 */
@Composable
private fun DiscoverContent(
    state: SearchUiState,
    savedStationIds: Set<String>,
    selectedStationId: String?,
    playbackStatus: PlaybackStatus,
    playbackFailure: StreamFailure?,
    genreChips: GenreChipsState,
    onSelectGenre: (Tag) -> Unit,
    onPlay: (Station) -> Unit,
    onToggleSaved: (Station, Boolean) -> Unit,
    onRefresh: () -> Unit,
    onRetryPopular: () -> Unit,
    isOffline: Boolean,
    modifier: Modifier = Modifier
) {
    val largeText = LocalDensity.current.fontScale >= LARGE_TEXT_FONT_SCALE
    PullToRefreshBox(
        isRefreshing = state.isRefreshing,
        onRefresh = onRefresh,
        modifier = modifier
    ) {
        LazyVerticalGrid(
            columns = if (largeText) GridCells.Fixed(1) else GridCells.Adaptive(POPULAR_TILE_MIN_WIDTH),
            contentPadding = PaddingValues(start = GRID_GUTTER, end = GRID_GUTTER, bottom = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(if (largeText) 0.dp else 12.dp),
            modifier = Modifier
                .fillMaxSize()
                .testTag(BrowseScreenTestTags.LISTEN_NOW_GRID)
        ) {
            val fullSpan: (LazyGridItemSpanScope.() -> GridItemSpan) = { GridItemSpan(maxLineSpan) }

            item(key = "genres", span = fullSpan) {
                GenreSection(state, genreChips, onSelectGenre, Modifier.bleed(), showOtherTags = true)
            }

            item(key = "popular_header", span = fullSpan) {
                SectionHeader(stringResource(R.string.popular_stations), Modifier.bleed())
            }
            if (state.showsSavedCopy(isOffline)) {
                item(key = "saved_notice", span = fullSpan) {
                    SavedStationsNotice(Modifier.bleed())
                }
            }

            when {
                state.popularStations.isEmpty() && (state.isLoadingPopular || state.isRefreshing) ->
                    item(key = "popular_loading", span = fullSpan) { PopularLoading() }

                state.showsDirectoryUnavailable ->
                    item(key = "popular_failed", span = fullSpan) {
                        MessageBlock(stringResource(R.string.directory_unavailable)) {
                            Button(onClick = onRetryPopular) {
                                Text(stringResource(R.string.try_again))
                            }
                        }
                    }

                // Unkeyed: directory results are not guaranteed unique, and a duplicate key crashes.
                largeText -> gridItems(state.popularStations) { station ->
                    SearchResultRow(
                        station = station,
                        isSaved = station.id in savedStationIds,
                        isPlaying = station.id == selectedStationId,
                        playback = playbackStatus,
                        failure = playbackFailure,
                        onPlay = { onPlay(station) },
                        onToggleSaved = onToggleSaved,
                        modifier = Modifier
                            .bleed()
                            .testTag(ListenNowTestTags.popularTile(station.id))
                    )
                }

                else -> gridItems(state.popularStations) { station ->
                    val isSaved = station.id in savedStationIds
                    PopularStationTile(
                        station = station,
                        isSaved = isSaved,
                        isPlaying = station.id == selectedStationId,
                        playback = playbackStatus,
                        onPlay = { onPlay(station) },
                        onToggleSaved = { onToggleSaved(station, isSaved) }
                    )
                }
            }
        }
    }
}

private val GRID_GUTTER = 16.dp

/**
 * Lets a full-span grid item draw across the grid's side gutters, so headers, chips and the
 * shelf keep the same 16dp insets (and the shelf scrolls edge to edge) as on the list.
 */
private fun Modifier.bleed(): Modifier = layout { measurable, constraints ->
    val extra = (GRID_GUTTER * 2).roundToPx()
    val placeable = measurable.measure(
        constraints.copy(
            minWidth = constraints.minWidth + extra,
            maxWidth = if (constraints.hasBoundedWidth) constraints.maxWidth + extra else constraints.maxWidth
        )
    )
    layout((placeable.width - extra).coerceAtLeast(0), placeable.height) {
        placeable.place(-extra / 2, 0)
    }
}

/**
 * One search result. Long-press opens the automation menu (copy link, add to home screen),
 * also offered to TalkBack as custom actions since a long-press menu isn't discoverable there.
 */
@Composable
private fun SearchResultRow(
    station: Station,
    isSaved: Boolean,
    isPlaying: Boolean,
    onPlay: () -> Unit,
    onToggleSaved: (Station, Boolean) -> Unit,
    modifier: Modifier = Modifier,
    playback: PlaybackStatus = PlaybackStatus.LIVE,
    failure: StreamFailure? = null
) {
    val resources = LocalResources.current
    var menuOpen by remember { mutableStateOf(false) }
    val automationActions = stationAutomationActions(station)
    Box(modifier = modifier) {
        StationRow(
            station = station,
            isPlaying = isPlaying,
            playback = playback,
            failure = failure,
            onPlay = onPlay,
            onLongClick = { menuOpen = true }.takeIf { automationActions.isNotEmpty() },
            modifier = Modifier.semantics {
                customActions = automationActions.map { action ->
                    CustomAccessibilityAction(action.label) {
                        action.onClick()
                        true
                    }
                }
            },
            subtitle = station.browseSubtitle {
                resources.getString(R.string.bitrate_kbps, it)
            },
            trailing = {
                IconButton(onClick = { onToggleSaved(station, isSaved) }) {
                    if (isSaved) {
                        Icon(Icons.Default.Check, contentDescription = stringResource(R.string.station_saved))
                    } else {
                        Icon(Icons.Default.Add, contentDescription = stringResource(R.string.save_station))
                    }
                }
            }
        )
        StationActionsMenu(expanded = menuOpen, onDismiss = { menuOpen = false }, actions = automationActions)
    }
}

/**
 * What stands over the directory's results ([others]): a heading when the listener's own
 * matches are listed above them, and while offline a notice, since results then are an earlier
 * answer kept on the device and may be short.
 */
private fun LazyListScope.directoryResultsLead(hasLocalMatches: Boolean, others: List<Station>, isOffline: Boolean) {
    if (others.isEmpty()) return
    if (hasLocalMatches) {
        item(key = "directory_header") { SectionHeader(stringResource(R.string.search_all_stations)) }
    }
    if (isOffline) {
        item(key = "saved_notice") { SavedStationsNotice() }
    }
}

/**
 * Typed search and genre browse results, with the genre chips kept while browsing a genre.
 *
 * A typed name lists the listener's own matching stations ([localMatches]) first, under their
 * own heading: they are the likeliest thing being looked for, they are there before the
 * directory answers, and they are still there when it cannot. The directory's results follow,
 * without the stations already listed.
 */
@Composable
private fun SearchResultsList(
    state: SearchUiState,
    localMatches: List<Station>,
    savedStationIds: Set<String>,
    selectedStationId: String?,
    genreChips: GenreChipsState,
    onSelectGenre: (Tag) -> Unit,
    onFiltersChange: (StationSearchFilters) -> Unit,
    onRetry: () -> Unit,
    onPlay: (Station) -> Unit,
    onToggleSaved: (Station, Boolean) -> Unit,
    playbackStatus: PlaybackStatus = PlaybackStatus.LIVE,
    playbackFailure: StreamFailure? = null,
    isOffline: Boolean = false
) {
    LazyColumn(modifier = Modifier.fillMaxSize()) {
        if (state.showsGenres) {
            item(key = "genres") { GenreSection(state, genreChips, onSelectGenre) }
        }

        val stationRows: LazyListScope.(List<Station>) -> Unit = { stations ->
            // Unkeyed: directory results are not guaranteed unique, and a duplicate key crashes.
            items(stations) { station ->
                SearchResultRow(
                    station = station,
                    isSaved = station.id in savedStationIds,
                    isPlaying = station.id == selectedStationId,
                    playback = playbackStatus,
                    failure = playbackFailure,
                    onPlay = { onPlay(station) },
                    onToggleSaved = onToggleSaved
                )
            }
        }

        if (localMatches.isNotEmpty()) {
            item(key = "local_header") { SectionHeader(stringResource(R.string.your_stations)) }
            stationRows(localMatches)
        }

        when (val phase = state.phase) {
            // Idle renders DiscoverContent instead.
            SearchPhase.Idle -> Unit

            SearchPhase.Searching -> item(key = "searching") { LoadingRow() }

            is SearchPhase.Results -> {
                val others = SearchRanking.withoutLocal(phase.stations, localMatches)
                directoryResultsLead(hasLocalMatches = localMatches.isNotEmpty(), others, isOffline)
                stationRows(others)
            }

            // The listener's own matches are an answer: no "nothing found" under them, unless
            // filters are on, which they ignore and which may be why the directory had nothing.
            SearchPhase.Empty -> if (localMatches.isEmpty() || state.filters.isActive) {
                item(key = "empty") { NoResults(state.filters, onFiltersChange) }
            }

            SearchPhase.Failed -> item(key = "failed") { SearchFailed(isOffline = isOffline, onRetry = onRetry) }
        }
    }
}

/**
 * Whether the popular grid is a copy from an earlier visit. Said whenever the device is offline,
 * not only after a refresh has failed: the copy looks no different from a live list.
 */
private fun SearchUiState.showsSavedCopy(isOffline: Boolean): Boolean =
    showsSavedStationsNotice || (isOffline && popularStations.isNotEmpty())

/** "Search unavailable", with the reason when it is the device's connection, and Retry. */
@Composable
private fun SearchFailed(isOffline: Boolean, onRetry: () -> Unit) {
    MessageBlock(stringResource(R.string.search_unavailable)) {
        if (isOffline) {
            Text(
                text = stringResource(R.string.failure_no_network),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
        }
        Button(onClick = onRetry) { Text(stringResource(R.string.retry)) }
    }
}

/** "No matching stations", with the active filters and a way to clear them when there are any. */
@Composable
private fun NoResults(filters: StationSearchFilters, onFiltersChange: (StationSearchFilters) -> Unit) {
    val resources = LocalResources.current
    MessageBlock(stringResource(R.string.search_no_results)) {
        if (filters.isActive) {
            Text(
                text = filterSummary(resources, filters),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            OutlinedButton(onClick = { onFiltersChange(StationSearchFilters.NONE) }) {
                Text(stringResource(R.string.clear_filters))
            }
        }
    }
}

/**
 * "Browse by Genre" over its chips. One item on the idle page and on a genre's results alike,
 * so the chips are the same distance under their heading on both and do not jump when one is
 * tapped.
 */
@Composable
private fun GenreSection(
    state: SearchUiState,
    chips: GenreChipsState,
    onSelectGenre: (Tag) -> Unit,
    modifier: Modifier = Modifier,
    showOtherTags: Boolean = false
) {
    Column(modifier = modifier) {
        SectionHeader(stringResource(R.string.browse_genres_header))
        GenreChips(state, chips, onSelectGenre, showOtherTags)
    }
}

/** Whether the genre chips show every genre or only the first few ("More genres"). */
@Stable
internal class GenreChipsState(expanded: Boolean = false) {
    var expanded by mutableStateOf(expanded)

    companion object {
        /** Kept across a rotation or a theme change, like the filter sheet and the query. */
        val Saver: Saver<GenreChipsState, Boolean> = Saver(save = { it.expanded }, restore = { GenreChipsState(it) })
    }
}

/**
 * The genres as chips that wrap, the first [COLLAPSED_GENRE_COUNT] until "More genres" asks
 * for the rest: nothing to scroll sideways, and what is not shown is one labelled tap away.
 * A genre being browsed that is past the cut, or that the list does not have at all (one a
 * link or the welcome screen chose), is shown after them, so the others keep their places.
 * With [showOtherTags] and the genres all on show, the directory's tags that are not genres
 * follow under their own label ([OtherTags]).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun GenreChips(
    state: SearchUiState,
    chips: GenreChipsState,
    onSelectGenre: (Tag) -> Unit,
    showOtherTags: Boolean,
    modifier: Modifier = Modifier
) {
    val focusManager = LocalFocusManager.current
    val selected = state.selectedGenre
    // Only the idle page lists the other tags. Above a tag's results they would push the
    // stations off the screen, so there the chosen tag joins the genres instead.
    val others = if (showOtherTags) state.otherTags else emptyList()
    val shown = remember(state.genres, others, selected, chips.expanded) {
        shownGenres(state.genres, selected, chips.expanded, others)
    }
    val select: (Tag) -> Unit = { tag ->
        // A genre is not typing: the search field gives up its focus and caret.
        focusManager.clearFocus()
        onSelectGenre(tag)
    }
    Column(modifier = modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        FlowRow(
            modifier = Modifier.fillMaxWidth().testTag(BrowseScreenTestTags.GENRE_CHIPS),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            shown.forEach { tag -> GenreChip(tag, isSelected = selected?.name == tag.name, onClick = { select(tag) }) }
            if (state.genres.size + others.size > COLLAPSED_GENRE_COUNT) {
                MoreGenresChip(expanded = chips.expanded, onClick = { chips.expanded = !chips.expanded })
            }
        }
        if (chips.expanded && others.isNotEmpty()) {
            OtherTags(others, selected, select)
        }
    }
}

/**
 * The directory's popular tags that are not genres (places, languages, the word "radio"),
 * under their own label so the genres above stay a list of genres. Before the chips were
 * curated each of these was a chip among the genres, and nothing else in the app lists a
 * tag's stations, so they stay, one tap further away.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ColumnScope.OtherTags(tags: List<Tag>, selected: Tag?, onSelect: (Tag) -> Unit) {
    Text(
        text = stringResource(R.string.browse_other_tags),
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier
            .padding(top = 12.dp, bottom = 4.dp)
            .semantics { heading() }
    )
    FlowRow(
        modifier = Modifier.fillMaxWidth().testTag(BrowseScreenTestTags.OTHER_TAGS),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        tags.forEach { tag -> GenreChip(tag, isSelected = selected?.name == tag.name, onClick = { onSelect(tag) }) }
    }
}

/** Shows the rest of the genres, or puts them away: an action, so it carries an arrow and no check. */
@Composable
private fun MoreGenresChip(expanded: Boolean, onClick: () -> Unit) {
    AssistChip(
        onClick = onClick,
        label = { Text(stringResource(if (expanded) R.string.browse_fewer_genres else R.string.browse_more_genres)) },
        trailingIcon = {
            Icon(
                imageVector = if (expanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                contentDescription = null,
                modifier = Modifier.size(AssistChipDefaults.IconSize)
            )
        }
    )
}

@Composable
private fun GenreChip(tag: Tag, isSelected: Boolean, onClick: () -> Unit) {
    FilterChip(
        selected = isSelected,
        onClick = onClick,
        label = { Text(tag.displayName) },
        leadingIcon = if (isSelected) {
            { Icon(Icons.Default.Check, null, Modifier.size(FilterChipDefaults.IconSize)) }
        } else {
            null
        }
    )
}

/**
 * The genre chips to show: the first few [genres], or all of them once the listener asks for
 * more. [selected] comes after them when it is not among them, unless it is one of [others]
 * (the directory's tags that are not genres) and those are on show under the genres.
 */
internal fun shownGenres(
    genres: List<Tag>,
    selected: Tag?,
    expanded: Boolean,
    others: List<Tag> = emptyList()
): List<Tag> {
    val head = if (expanded) genres else genres.take(COLLAPSED_GENRE_COUNT)
    val shownBelow = expanded && others.any { it.name == selected?.name }
    return if (selected == null || shownBelow || head.any { it.name == selected.name }) head else head + selected
}

/** Two rows of chips on a phone at the default text size, "More genres" included. */
private const val COLLAPSED_GENRE_COUNT = 8

@Composable
private fun FilterButton(active: Boolean, onClick: () -> Unit) {
    val description =
        stringResource(if (active) R.string.search_filters_active else R.string.search_filters)
    val modifier = Modifier.testTag(BrowseScreenTestTags.FILTER_BUTTON)
    if (active) {
        FilledTonalIconButton(onClick = onClick, modifier = modifier) {
            BadgedBox(badge = { Badge() }) {
                Icon(Icons.Default.FilterList, contentDescription = description)
            }
        }
    } else {
        IconButton(onClick = onClick, modifier = modifier) {
            Icon(Icons.Default.FilterList, contentDescription = description)
        }
    }
}

/**
 * Popular stations on their way: "Tuning in…", alone when the system removes animations,
 * because the indicator then stops on one shape and says nothing.
 */
@Composable
private fun PopularLoading() {
    val reduceMotion = rememberReduceMotion()
    MessageBlock(stringResource(R.string.tuning_in)) {
        if (!reduceMotion) LoadingIndicator()
    }
}

/**
 * A search in progress: the loading indicator, or the word for it when the system removes
 * animations and the indicator would stop on one shape.
 */
@Composable
private fun LoadingRow() {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(24.dp),
        contentAlignment = Alignment.Center
    ) {
        if (rememberReduceMotion()) {
            Text(
                text = stringResource(R.string.tv_searching),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        } else {
            LoadingIndicator()
        }
    }
}

@Composable
private fun MessageBlock(title: String, content: @Composable () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        content()
    }
}

/**
 * Edits [filters] as a draft and applies it when the sheet closes ("Done" or a swipe),
 * so typing a tag or country does not rerun the search on every keystroke.
 */
@Composable
private fun FilterSheet(filters: StationSearchFilters, onApply: (StationSearchFilters) -> Unit, onDismiss: () -> Unit) {
    var minKbps by remember { mutableStateOf(filters.bitrateMinKbps) }
    var maxKbps by remember { mutableStateOf(filters.bitrateMaxKbps) }
    var tag by remember { mutableStateOf(filters.tag.orEmpty()) }
    var country by remember { mutableStateOf(filters.countryCode.orEmpty()) }
    val draft = StationSearchFilters(minKbps, maxKbps, tag, country)
    val close = {
        onApply(draft)
        onDismiss()
    }

    ModalBottomSheet(
        onDismissRequest = close,
        sheetState = rememberBottomSheetState(
            initialValue = SheetValue.Hidden,
            enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded)
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(stringResource(R.string.search_filters), style = MaterialTheme.typography.titleLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                BitratePicker(
                    label = stringResource(R.string.filter_min_bitrate),
                    value = minKbps,
                    onValueChange = { minKbps = it },
                    testTag = BrowseScreenTestTags.FILTER_MIN_BITRATE,
                    modifier = Modifier.weight(1f)
                )
                BitratePicker(
                    label = stringResource(R.string.filter_max_bitrate),
                    value = maxKbps,
                    onValueChange = { maxKbps = it },
                    testTag = BrowseScreenTestTags.FILTER_MAX_BITRATE,
                    modifier = Modifier.weight(1f)
                )
            }
            OutlinedTextField(
                value = tag,
                onValueChange = { tag = it },
                label = { Text(stringResource(R.string.filter_tag)) },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag(BrowseScreenTestTags.FILTER_TAG_FIELD)
            )
            OutlinedTextField(
                value = country,
                onValueChange = { input -> country = sanitizeCountryCode(input) },
                label = { Text(stringResource(R.string.filter_country_code)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag(BrowseScreenTestTags.FILTER_COUNTRY_FIELD)
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)
            ) {
                TextButton(
                    onClick = {
                        minKbps = null
                        maxKbps = null
                        tag = ""
                        country = ""
                        onApply(StationSearchFilters.NONE)
                    },
                    enabled = draft.isActive || filters.isActive,
                    modifier = Modifier.testTag(BrowseScreenTestTags.FILTER_CLEAR)
                ) {
                    Text(stringResource(R.string.clear_filters))
                }
                Button(onClick = close, modifier = Modifier.testTag(BrowseScreenTestTags.FILTER_DONE)) {
                    Text(stringResource(R.string.done))
                }
            }
        }
    }
}

@Composable
private fun BitratePicker(
    label: String,
    value: Int?,
    onValueChange: (Int?) -> Unit,
    testTag: String,
    modifier: Modifier = Modifier
) {
    var expanded by remember { mutableStateOf(false) }
    val any = stringResource(R.string.filter_any)
    val resources = LocalResources.current
    fun labelFor(kbps: Int?) = kbps?.let { resources.getString(R.string.bitrate_kbps, it) } ?: any

    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, style = MaterialTheme.typography.labelMedium)
        Box {
            OutlinedButton(
                onClick = { expanded = true },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag(testTag)
            ) {
                Text(labelFor(value))
            }
            DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                BITRATE_OPTIONS_KBPS.forEach { option ->
                    DropdownMenuItem(
                        text = { Text(labelFor(option)) },
                        onClick = {
                            onValueChange(option)
                            expanded = false
                        }
                    )
                }
            }
        }
    }
}

/** Two ASCII letters, upper-cased; anything else typed is dropped. */
internal fun sanitizeCountryCode(input: String): String =
    input.filter { it in 'a'..'z' || it in 'A'..'Z' }.take(2).uppercase()

/**
 * ShoutKit's row subtitle: "Genre · 128 kbps" — the first tag that is a genre, or failing
 * that the first tag (stations lead with "1930" or "season" as readily as with a genre),
 * capitalized; the bitrate only when the directory reported one. Empty when neither is known.
 */
internal fun Station.browseSubtitle(kbpsLabel: (Int) -> String): String = listOfNotNull(
    (GenreCuration.primaryGenre(tagList) ?: tagList.firstOrNull()?.let(::Tag))?.displayName,
    bitrate.takeIf { it > 0 }?.let(kbpsLabel)
).joinToString(" · ")

/** "Filters: min 128 kbps, tag jazz, country US" for the empty state. */
internal fun filterSummary(resources: Resources, filters: StationSearchFilters): String {
    val parts = listOfNotNull(
        filters.bitrateMinKbps?.let { resources.getString(R.string.filter_summary_min, it) },
        filters.bitrateMaxKbps?.let { resources.getString(R.string.filter_summary_max, it) },
        filters.tag?.let { resources.getString(R.string.filter_summary_tag, it) },
        filters.countryCode?.let { resources.getString(R.string.filter_summary_country, it) }
    )
    return resources.getString(R.string.filter_summary, parts.joinToString(", "))
}

@Preview(showBackground = true, name = "Listen Now", widthDp = 400, heightDp = 800)
@Composable
private fun ListenNowPreview() {
    SirTheme {
        BrowseContent(
            state = SearchUiState(
                genres = PreviewFixtures.genres,
                popularStations = PreviewFixtures.stations
            ),
            savedStationIds = setOf(PreviewFixtures.kexp.id),
            selectedStationId = PreviewFixtures.kexp.id,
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

@Preview(showBackground = true, name = "Browse search results", widthDp = 400, heightDp = 800)
@Composable
private fun BrowseSearchResultsPreview() {
    SirTheme {
        BrowseContent(
            state = SearchUiState(
                query = "kexp",
                phase = SearchPhase.Results(PreviewFixtures.stations)
            ),
            savedStationIds = setOf(PreviewFixtures.npr.id),
            selectedStationId = PreviewFixtures.kexp.id,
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
