@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package com.cascadiacollections.sir.ui

import android.content.ActivityNotFoundException
import android.content.Intent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridItemScope
import androidx.compose.foundation.lazy.grid.LazyGridItemSpanScope
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilledTonalIconToggleButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.cascadiacollections.android.audiolevels.AudioLevels
import com.cascadiacollections.sir.PlaybackStatus
import com.cascadiacollections.sir.R
import com.cascadiacollections.sir.RadioUiState
import com.cascadiacollections.sir.TransportAction
import com.cascadiacollections.sir.canFavorite
import com.cascadiacollections.sir.core.model.Station
import com.cascadiacollections.sir.core.playback.SleepTimerDuration
import com.cascadiacollections.sir.core.playback.StreamFailure
import com.cascadiacollections.sir.displayedFailure
import com.cascadiacollections.sir.status
import com.cascadiacollections.sir.trackLine
import com.cascadiacollections.sir.transportAction
import com.cascadiacollections.sir.ui.icons.Bedtime
import com.cascadiacollections.sir.ui.theme.SirTheme
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow

/**
 * The full-screen listen surface, including its own app bar.
 *
 * Kept as the entry point used by previews and screenshot tests; the tabbed shell
 * renders [ListenScreen] directly instead, because the shell owns the scaffold.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RadioUi(
    isConnected: Boolean,
    isPlaying: Boolean,
    isBuffering: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
    isError: Boolean = false,
    trackTitle: String? = null,
    artist: String? = null,
    sleepTimerLabel: String? = null,
    showSettingsButton: Boolean = false,
    station: Station? = null,
    failure: StreamFailure? = null,
    onSettingsClick: () -> Unit = {}
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    Scaffold(
        modifier = modifier,
        topBar = {
            if (showSettingsButton) {
                TopAppBar(
                    title = {},
                    actions = {
                        if (isPlaying && trackTitle != null) {
                            IconButton(onClick = {
                                val shareText = listOfNotNull(trackTitle, artist).joinToString(" — ")
                                context.startActivity(
                                    Intent.createChooser(
                                        Intent(Intent.ACTION_SEND).apply {
                                            type = "text/plain"
                                            putExtra(
                                                Intent.EXTRA_TEXT,
                                                resources.getString(R.string.share_now_playing, shareText)
                                            )
                                        },
                                        null
                                    )
                                )
                            }) {
                                Icon(
                                    imageVector = Icons.Default.Share,
                                    contentDescription = stringResource(R.string.share),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        IconButton(onClick = onSettingsClick) {
                            Icon(
                                imageVector = Icons.Default.Settings,
                                contentDescription = stringResource(R.string.settings),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.background
                    )
                )
            }
        },
        containerColor = MaterialTheme.colorScheme.background
    ) { paddingValues ->
        ListenScreen(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues),
            state = RadioUiState(
                isConnected = isConnected,
                isPlaying = isPlaying,
                isBuffering = isBuffering,
                isError = isError,
                trackTitle = trackTitle,
                artist = artist,
                sleepTimerLabel = sleepTimerLabel,
                station = station,
                failure = failure
            ),
            onToggle = onToggle
        )
    }
}

/**
 * The Listen tab: what is playing, and the listener's own stations one tap away.
 *
 * The app opens here, so this screen answers "play my usual station" before anything else.
 * A player card (artwork, status, station and track, and the transport row: favourite, a
 * play button whose action follows the state, and the sleep timer) sits over "Your stations"
 * ([stations]): favourites in the listener's order, then stations played recently.
 *
 * Kept free of scaffolding so it can be dropped into the tabbed shell (which owns the app bar
 * and navigation bar) as well as into [RadioUi].
 *
 * [stations] is `null` while the saved stations are still being read, so the empty state
 * ([YourStationsEmpty]) is only shown when there really are none. [suggestions] (popular
 * stations, for a listener who has few of their own yet) follow under their own heading, and
 * [onFindStations] leads on to Browse.
 */
@Composable
fun ListenScreen(
    state: RadioUiState,
    modifier: Modifier = Modifier,
    isWideLayout: Boolean = false,
    showVisualizer: Boolean = true,
    audioLevels: Flow<AudioLevels> = emptyFlow(),
    onToggleFavorite: () -> Unit = {},
    sleepTimer: SleepTimerDuration = SleepTimerDuration.OFF,
    onSleepTimer: ((SleepTimerDuration) -> Unit)? = null,
    stations: List<Station>? = emptyList(),
    savedStationIds: Set<String> = emptySet(),
    onPlayStation: (Station) -> Unit = {},
    onSaveToggle: (Station, Boolean) -> Unit = { _, _ -> },
    onHideStation: (Station) -> Unit = {},
    onFindStations: () -> Unit = {},
    suggestions: List<Station> = emptyList(),
    hideableStationIds: Set<String> = emptySet(),
    scrollToTop: Int = 0,
    onPlayerOffScreen: (Boolean) -> Unit = {},
    onToggle: () -> Unit
) {
    val largeText = LocalDensity.current.fontScale >= LARGE_TEXT_FONT_SCALE
    val shown = rememberListenStations(stations, suggestions)
    val player: @Composable (PlayerLayout, Modifier) -> Unit = { layout, playerModifier ->
        PlayerCard(
            state = state,
            layout = layout,
            showVisualizer = showVisualizer,
            audioLevels = audioLevels,
            sleepTimer = sleepTimer,
            onToggleFavorite = onToggleFavorite,
            onSleepTimer = onSleepTimer,
            onToggle = onToggle,
            modifier = playerModifier
        )
    }
    val yourStations = YourStationsSlot(
        stations = shown.own,
        suggestions = shown.suggestions,
        savedStationIds = savedStationIds,
        hideableStationIds = hideableStationIds,
        selectedStationId = state.station?.id,
        playback = state.status,
        failure = state.displayedFailure,
        onPlay = onPlayStation,
        onSaveToggle = onSaveToggle,
        onHide = onHideStation,
        onFindStations = onFindStations
    )

    Box(modifier = modifier) {
        // Measured before the scroll containers (inside them the height is unbounded), so the
        // layout can follow the window: one that is wide and wider than it is tall (a phone
        // or tablet held sideways, an open foldable) puts the player beside the stations;
        // any other stacks them, a tablet held upright included, where half the width would
        // cut the station names short.
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            if (maxWidth >= TWO_PANE_MIN_WIDTH && maxWidth > maxHeight) {
                TwoPaneListen(
                    windowHeight = maxHeight,
                    isWideLayout = isWideLayout,
                    largeText = largeText,
                    yourStations = yourStations,
                    player = player
                )
            } else {
                OnePaneListen(
                    largeText = largeText,
                    yourStations = yourStations,
                    scrollToTop = scrollToTop,
                    onPlayerOffScreen = onPlayerOffScreen,
                    player = player
                )
            }
        }
    }
}

/** What the listen tab lists: the listener's [own] stations (`null` while being read) and [suggestions]. */
private class ListenStations(val own: List<Station>?, val suggestions: List<Station>)

/**
 * [stations] and [suggestions] held still for one visit of the screen: tiles keep their
 * places as playing one reorders the list ([SettledOrder]), and a suggestion that is played
 * stays among the suggestions ([HeldSuggestions]) instead of jumping to the listener's own.
 * A visit ends when the screen leaves composition or the app goes to the background; the
 * next one shows the real order.
 */
@Composable
private fun rememberListenStations(stations: List<Station>?, suggestions: List<Station>): ListenStations {
    var visit by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { visit++ }
    val order = remember(visit) { SettledOrder<String>() }
    val held = remember(visit) { HeldSuggestions() }
    return remember(stations, suggestions, order, held) {
        val settled = stations?.let { list -> order.settle(list) { it.id } }
        val offered = if (settled == null) emptyList() else held.hold(settled, suggestions)
        val offeredIds = offered.mapTo(HashSet()) { it.id }
        ListenStations(own = settled?.filterNot { it.id in offeredIds }, suggestions = offered)
    }
}

/**
 * Whether the player card, the grid's first item, has scrolled far enough up that its play
 * button is out of reach: gone altogether, or with less than [remainderPx] of its foot still
 * showing (the button is at the foot, so it is the last of the card to go).
 */
private fun LazyGridState.playerIsOffScreen(remainderPx: Int): Boolean {
    if (firstVisibleItemIndex > 0) return true
    val player = layoutInfo.visibleItemsInfo.firstOrNull { it.index == 0 }
    return player != null && player.offset.y + player.size.height - layoutInfo.viewportStartOffset < remainderPx
}

/**
 * The player over "Your stations", scrolling as one page. Once the player has scrolled out
 * of sight [onPlayerOffScreen] says so, so the shell can show its mini player in its place;
 * a new [scrollToTop] brings the player back.
 */
@Composable
private fun OnePaneListen(
    largeText: Boolean,
    yourStations: YourStationsSlot,
    scrollToTop: Int,
    onPlayerOffScreen: (Boolean) -> Unit,
    player: @Composable (PlayerLayout, Modifier) -> Unit
) {
    val gridState = rememberLazyGridState()
    val playButtonReach = with(LocalDensity.current) { PLAYER_OFF_SCREEN_REMAINDER.roundToPx() }
    val offScreen by remember(playButtonReach) { derivedStateOf { gridState.playerIsOffScreen(playButtonReach) } }
    val report by rememberUpdatedState(onPlayerOffScreen)
    LaunchedEffect(offScreen) { report(offScreen) }
    DisposableEffect(Unit) { onDispose { report(false) } }
    LaunchedEffect(scrollToTop) {
        if (scrollToTop > 0) gridState.animateScrollToItem(0)
    }
    YourStationsGrid(
        slot = yourStations,
        largeText = largeText,
        modifier = Modifier.fillMaxSize(),
        gridState = gridState
    ) {
        // Centred at its widest on a tablet held upright; the full width on a phone.
        Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            player(
                if (largeText) PlayerLayout.LargeText else PlayerLayout.Compact,
                Modifier
                    .padding(top = 8.dp)
                    .widthIn(max = PLAYER_MAX_WIDTH)
            )
        }
    }
}

/** The player beside "Your stations", each scrolling on its own. */
@Composable
private fun TwoPaneListen(
    windowHeight: Dp,
    isWideLayout: Boolean,
    largeText: Boolean,
    yourStations: YourStationsSlot,
    player: @Composable (PlayerLayout, Modifier) -> Unit
) {
    Row(modifier = Modifier.fillMaxSize()) {
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = if (isWideLayout) 24.dp else 16.dp, vertical = 8.dp),
            contentAlignment = Alignment.Center
        ) {
            // A short window has no room for the artwork over the controls.
            val layout = if (windowHeight < STACKED_MIN_HEIGHT && !largeText) {
                PlayerLayout.Compact
            } else {
                PlayerLayout.Stacked(min(MAX_STACKED_ARTWORK, windowHeight * ARTWORK_HEIGHT_FRACTION))
            }
            player(layout, Modifier.widthIn(max = PLAYER_MAX_WIDTH))
        }
        YourStationsGrid(
            slot = yourStations,
            largeText = largeText,
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
        )
    }
}

/** Everything "Your stations" needs, bundled so the one- and two-pane layouts share it. */
private class YourStationsSlot(
    val stations: List<Station>?,
    val suggestions: List<Station>,
    val savedStationIds: Set<String>,
    val hideableStationIds: Set<String>,
    val selectedStationId: String?,
    val playback: PlaybackStatus,
    val failure: StreamFailure?,
    val onPlay: (Station) -> Unit,
    val onSaveToggle: (Station, Boolean) -> Unit,
    val onHide: (Station) -> Unit,
    val onFindStations: () -> Unit
)

/**
 * "Your Stations" as a grid of as many columns as fit (two on a phone, more on a tablet; one
 * at large text sizes, where two tiles side by side would cut every name short), under an
 * optional [header] that scrolls with it.
 */
@Composable
private fun YourStationsGrid(
    slot: YourStationsSlot,
    largeText: Boolean,
    modifier: Modifier = Modifier,
    gridState: LazyGridState = rememberLazyGridState(),
    header: (@Composable () -> Unit)? = null
) {
    LazyVerticalGrid(
        state = gridState,
        columns = GridCells.Adaptive(if (largeText) LARGE_TEXT_TILE_MIN_WIDTH else TILE_MIN_WIDTH),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = modifier.testTag(ListenScreenTestTags.GRID)
    ) {
        val fullSpan: (LazyGridItemSpanScope.() -> GridItemSpan) = { GridItemSpan(maxLineSpan) }
        if (header != null) {
            item(key = "player", span = fullSpan) { header() }
        }
        val stations = slot.stations
        // Still reading the saved stations: leave the space empty rather than flash "none".
        if (stations == null) return@LazyVerticalGrid
        item(key = "your_stations_header", span = fullSpan) {
            GridSectionHeader(stringResource(R.string.your_stations))
        }
        if (stations.isEmpty()) {
            // Under the heading, so "here" in "will show up here" has something to point at.
            item(key = "empty", span = fullSpan) { YourStationsEmpty() }
        }
        // Keys carry a prefix: an id is whatever a directory or an imported backup says it is,
        // and one that matched a fixed key ("player") would be a duplicate key, which crashes.
        items(stations, key = { "station_${it.id}" }) { station ->
            StationGridTile(station = station, slot = slot)
        }
        if (slot.suggestions.isNotEmpty()) {
            item(key = "suggestions_header", span = fullSpan) {
                GridSectionHeader(stringResource(R.string.popular_stations))
            }
            items(slot.suggestions, key = { "suggestion_${it.id}" }) { station ->
                StationGridTile(station = station, slot = slot, suggested = true)
            }
        }
        // The way on from the listener's own stations to ones they do not have yet.
        item(key = "find_stations", span = fullSpan) {
            Box(modifier = Modifier.padding(top = 8.dp), contentAlignment = Alignment.Center) {
                FindStationsButton(onClick = slot.onFindStations)
            }
        }
    }
}

/**
 * One station of the grid. A [suggested] one the listener has not saved offers only to save
 * it; any other offers what "Your Stations" does ([yourStationActions]).
 */
@Composable
private fun LazyGridItemScope.StationGridTile(station: Station, slot: YourStationsSlot, suggested: Boolean = false) {
    val isSaved = station.id in slot.savedStationIds
    val onSaveToggle = { slot.onSaveToggle(station, isSaved) }
    YourStationTile(
        station = station,
        isSelected = station.id == slot.selectedStationId,
        playback = slot.playback,
        failure = slot.failure,
        onPlay = { slot.onPlay(station) },
        actions = if (suggested && !isSaved) {
            suggestionActions(station, onSaveToggle)
        } else {
            yourStationActions(
                station = station,
                isSaved = isSaved,
                canHide = !suggested && station.id in slot.hideableStationIds,
                onSaveToggle = onSaveToggle,
                onHide = { slot.onHide(station) }
            )
        },
        modifier = Modifier.animateItem()
    )
}

/** A [SectionHeader] inside the grid, which already insets its content by the header's margin. */
@Composable
private fun GridSectionHeader(text: String) {
    SectionHeader(
        text = text,
        modifier = Modifier.layout { measurable, constraints ->
            val inset = 16.dp.roundToPx()
            val placeable = measurable.measure(constraints.copy(maxWidth = constraints.maxWidth + inset))
            layout(constraints.maxWidth, placeable.height) { placeable.placeRelative(-inset, 0) }
        }
    )
}

/** How the player card arranges its artwork and text. */
private sealed interface PlayerLayout {
    /** Artwork beside the station and track: the phone's default, and a short window's. */
    data object Compact : PlayerLayout

    /**
     * Large text on a phone: a small artwork beside the status, then the station and track
     * across the full width, so the card leaves room for the stations under it.
     */
    data object LargeText : PlayerLayout

    /** Artwork of [artworkSize] over the station and track: the wide layout's player pane. */
    data class Stacked(val artworkSize: Dp) : PlayerLayout
}

/**
 * What is playing: artwork (the track's album art, or the station's), the status, the station
 * name and "Title — Artist", and the transport row. After a failure the track line gives way
 * to the failure in ShoutKit's words.
 *
 * The card takes the primary container colour while the stream is live and a neutral one
 * otherwise, so "is it on?" can be read from across the room; the badge says the same in
 * words. Its height does not depend on the state: the status row and the two lines under the
 * name are always there, so the stations below do not move when playback starts or fails.
 */
@Composable
private fun PlayerCard(
    state: RadioUiState,
    layout: PlayerLayout,
    showVisualizer: Boolean,
    audioLevels: Flow<AudioLevels>,
    sleepTimer: SleepTimerDuration,
    onToggleFavorite: () -> Unit,
    onSleepTimer: ((SleepTimerDuration) -> Unit)?,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier
) {
    val live = state.status == PlaybackStatus.LIVE
    val colors = MaterialTheme.colorScheme
    val container by animateColorAsState(
        targetValue = if (live) colors.primaryContainer else colors.surfaceContainerHigh,
        animationSpec = MaterialTheme.motionScheme.defaultEffectsSpec(),
        label = "playerCardContainer"
    )
    Surface(
        shape = RoundedCornerShape(28.dp),
        color = container,
        contentColor = if (live) colors.onPrimaryContainer else colors.onSurface,
        modifier = modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            PlayerCardBody(state = state, layout = layout, showVisualizer = showVisualizer, audioLevels = audioLevels)
            TransportRow(
                state = state,
                sleepTimer = sleepTimer,
                onToggleFavorite = onToggleFavorite,
                onSleepTimer = onSleepTimer,
                onToggle = onToggle
            )
        }
    }
}

/** The artwork, status and text of the [PlayerCard], arranged for [layout]. */
@Composable
private fun ColumnScope.PlayerCardBody(
    state: RadioUiState,
    layout: PlayerLayout,
    showVisualizer: Boolean,
    audioLevels: Flow<AudioLevels>
) {
    when (layout) {
        PlayerLayout.Compact -> Row(
            modifier = Modifier.fillMaxWidth(),
            // From the top, so the artwork stays put whatever the text's height.
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            CardArtwork(state, COMPACT_ARTWORK)
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                CardStatus(state, showVisualizer, audioLevels)
                CardText(state, Alignment.Start)
            }
        }

        PlayerLayout.LargeText -> Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                CardArtwork(state, LARGE_TEXT_ARTWORK)
                CardStatus(state, showVisualizer, audioLevels)
            }
            // Space is short at these sizes: no lines are held back for a longer track.
            CardText(state, Alignment.Start, reserveLines = false)
        }

        is PlayerLayout.Stacked -> {
            CardArtwork(state, layout.artworkSize)
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                CardStatus(state, showVisualizer, audioLevels)
                CardText(
                    state = state,
                    alignment = Alignment.CenterHorizontally,
                    large = layout.artworkSize >= LARGE_ARTWORK_THRESHOLD
                )
            }
        }
    }
}

@Composable
@ReadOnlyComposable
private fun RadioUiState.displayName(): String =
    station?.name?.takeIf { it.isNotBlank() } ?: stringResource(R.string.station_name)

@Composable
private fun CardArtwork(state: RadioUiState, size: Dp) {
    NowPlayingArtwork(
        albumArtUrl = state.albumArtUrl,
        station = state.station,
        stationName = state.displayName(),
        size = size,
        shape = RoundedCornerShape(artworkCorner(size))
    )
}

@Composable
private fun CardStatus(state: RadioUiState, showVisualizer: Boolean, audioLevels: Flow<AudioLevels>) {
    val status = state.status
    StatusRow(
        status = status,
        failure = state.displayedFailure,
        // Before the player is connected the badge says "Connecting…" for a moment at
        // launch; the indicator is kept for a stream the listener is waiting on.
        waiting = state.isConnected &&
            (status == PlaybackStatus.CONNECTING || status == PlaybackStatus.RECONNECTING),
        showMeter = showVisualizer,
        audioLevels = audioLevels
    )
}

@Composable
private fun CardText(
    state: RadioUiState,
    alignment: Alignment.Horizontal,
    large: Boolean = false,
    reserveLines: Boolean = true
) {
    val status = state.status
    val colors = MaterialTheme.colorScheme
    NameAndTrack(
        stationName = state.displayName(),
        trackLine = state.trackLine() ?: stringResource(R.string.track_live_radio),
        failure = state.displayedFailure.takeIf { status == PlaybackStatus.FAILED },
        supporting = if (status == PlaybackStatus.LIVE) colors.onPrimaryContainer else colors.onSurfaceVariant,
        alignment = alignment,
        large = large,
        reserveLines = reserveLines
    )
}

private fun artworkCorner(size: Dp): Dp = when {
    size >= LARGE_ARTWORK_THRESHOLD -> 28.dp
    size >= COMPACT_ARTWORK -> 20.dp
    else -> 16.dp
}

/**
 * The status badge, and beside it the sign of life that goes with the state: the level meter
 * while live, a loading indicator while a stream is on its way. The row is always there (it
 * reads "Paused" when nothing is sounding) and always as tall as the badge.
 */
@Composable
private fun StatusRow(
    status: PlaybackStatus,
    failure: StreamFailure?,
    waiting: Boolean,
    showMeter: Boolean,
    audioLevels: Flow<AudioLevels>
) {
    Row(
        modifier = Modifier.heightIn(min = STATUS_ROW_MIN_HEIGHT),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        StatusBadge(status = status, failure = failure)
        // Decorative: the badge says "Connecting…" and is a live region. Left out when the
        // system removes animations: the indicator morphs whatever the animator scale.
        if (waiting && !rememberReduceMotion()) {
            LoadingIndicator(modifier = Modifier.size(STATUS_INDICATOR_SIZE))
        }
        NowPlayingMeter(visible = showMeter, live = status == PlaybackStatus.LIVE, levels = audioLevels)
    }
}

/**
 * The station name over "Title — Artist", or after a [failure] over what went wrong, in the
 * error colour. One accessibility element: "<station>, <track>".
 *
 * With [reserveLines] the block is always as tall as two lines of name over two of track, so
 * the card is the same height for every station and state and tapping a tile does not move
 * the grid under the thumb that tapped it. A failure is never cut short: one that needs more
 * than two lines takes the name's second line, and only past that does the card grow.
 */
@Composable
private fun NameAndTrack(
    stationName: String,
    trackLine: String,
    failure: StreamFailure?,
    supporting: Color,
    alignment: Alignment.Horizontal,
    large: Boolean,
    reserveLines: Boolean
) {
    val textAlign = if (alignment == Alignment.Start) TextAlign.Start else TextAlign.Center
    val typography = MaterialTheme.typography
    val nameStyle = if (large) typography.headlineMediumEmphasized else typography.titleLargeEmphasized
    val underStyle = (if (large) typography.bodyLarge else typography.bodyMedium).copy(textAlign = textAlign)
    val message = failure?.let { stringResource(it.displayMessageRes(short = false)) }
    val reserved = if (reserveLines) Modifier.heightIn(min = nameAndTrackHeight(nameStyle, underStyle)) else Modifier
    BoxWithConstraints(modifier = Modifier.semantics(mergeDescendants = true) {}) {
        val nameLines = nameLines(message.takeIf { reserveLines }, underStyle, constraints.maxWidth)
        Column(modifier = reserved, horizontalAlignment = alignment) {
            Text(
                text = stationName,
                style = nameStyle,
                textAlign = textAlign,
                maxLines = nameLines,
                overflow = TextOverflow.Ellipsis
            )
            TrackOrFailure(trackLine = trackLine, failureMessage = message, supporting = supporting, style = underStyle)
        }
    }
}

/** Under the station's name: the track, or in its place and in the error colour why the stream failed. */
@Composable
private fun TrackOrFailure(trackLine: String, failureMessage: String?, supporting: Color, style: TextStyle) {
    Text(
        text = failureMessage ?: trackLine,
        modifier = Modifier.padding(top = NAME_TRACK_GAP),
        color = if (failureMessage == null) supporting else MaterialTheme.colorScheme.error,
        style = style,
        maxLines = if (failureMessage == null) TRACK_LINES else FAILURE_MAX_LINES,
        overflow = TextOverflow.Ellipsis
    )
}

/**
 * How many lines the station's name may take over [failureMessage]: both of its own, unless the
 * message needs more than the track's lines, when it gives one up. Known before layout, so the
 * line is given up in the same frame, not the next.
 */
@Composable
private fun nameLines(failureMessage: String?, messageStyle: TextStyle, maxWidthPx: Int): Int {
    if (failureMessage == null) return NAME_LINES
    return if (rememberLineCount(failureMessage, messageStyle, maxWidthPx) > TRACK_LINES) 1 else NAME_LINES
}

/** How many lines [text] takes in [style] at [maxWidthPx], measured without laying it out. */
@Composable
private fun rememberLineCount(text: String, style: TextStyle, maxWidthPx: Int): Int {
    val measurer = rememberTextMeasurer()
    return remember(text, style, maxWidthPx, measurer) {
        measurer.measure(text = text, style = style, constraints = Constraints(maxWidth = maxWidthPx)).lineCount
    }
}

/** The height of [NAME_LINES] lines of [name] over [TRACK_LINES] of [under], which follows the font scale. */
@Composable
@ReadOnlyComposable
private fun nameAndTrackHeight(name: TextStyle, under: TextStyle): Dp = with(LocalDensity.current) {
    (name.lineHeight * NAME_LINES).toDp() + NAME_TRACK_GAP + (under.lineHeight * TRACK_LINES).toDp()
}

/**
 * Favourite, the play button (Play / Pause / Cancel / Retry) and the sleep timer, with the
 * timer's countdown under them. The play button takes the width the two side buttons leave,
 * so it is the largest thing on the card after the artwork; without [onSleepTimer] an empty
 * slot keeps it centred.
 */
@Composable
private fun TransportRow(
    state: RadioUiState,
    sleepTimer: SleepTimerDuration,
    onToggleFavorite: () -> Unit,
    onSleepTimer: ((SleepTimerDuration) -> Unit)?,
    onToggle: () -> Unit
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            FavoriteButton(
                isFavorite = state.isFavorite,
                enabled = state.canFavorite,
                onToggle = onToggleFavorite
            )
            PlayButton(
                action = state.transportAction,
                // The label names the action ("Pause"); the state says what is happening now.
                state = stringResource(state.transportStateRes),
                onClick = onToggle,
                modifier = Modifier
                    .weight(1f)
                    .widthIn(max = PLAY_BUTTON_MAX_WIDTH)
            )
            if (onSleepTimer != null) {
                SleepTimerButton(selected = sleepTimer, onSelect = onSleepTimer)
            } else {
                Spacer(modifier = Modifier.size(SIDE_BUTTON_SIZE))
            }
        }
        state.sleepTimerLabel?.let { label ->
            Text(
                text = label,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(top = 8.dp),
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

/**
 * The screen's one primary action, in the primary colour so nothing else on the card can be
 * mistaken for it. Material 3 Expressive: a wide button whose corners tighten from a pill to
 * a rounded rectangle while something is playing or on its way, so its shape says "playing"
 * as well as its icon. The change is a spring from the theme's motion scheme, which the
 * system's "Remove animations" setting turns into a jump.
 */
@Composable
private fun PlayButton(action: TransportAction, state: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val corner by animateDpAsState(
        targetValue = if (action == TransportAction.PLAY) PLAY_BUTTON_HEIGHT / 2 else PLAY_BUTTON_ACTIVE_CORNER,
        animationSpec = MaterialTheme.motionScheme.fastSpatialSpec(),
        label = "playButtonCorner"
    )
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(corner),
        color = MaterialTheme.colorScheme.primary,
        contentColor = MaterialTheme.colorScheme.onPrimary,
        modifier = modifier
            .height(PLAY_BUTTON_HEIGHT)
            .semantics {
                role = Role.Button
                stateDescription = state
            }
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = action.icon,
                contentDescription = stringResource(action.labelRes),
                modifier = Modifier.size(36.dp)
            )
        }
    }
}

/**
 * The live level meter, a few bars beside the "Live" badge: a sign that sound is coming out,
 * not a second thing to look at. Only drawn while the stream is live, so it never sits there
 * as a row of dots, and it fades rather than taking space, so nothing moves when it goes.
 * Off when Settings hides it or the system removes animations.
 */
@Composable
private fun NowPlayingMeter(visible: Boolean, live: Boolean, levels: Flow<AudioLevels>) {
    if (!visible || rememberReduceMotion()) return
    AnimatedVisibility(visible = live, enter = fadeIn(), exit = fadeOut()) {
        LiveLevelMeter(
            active = live,
            levels = levels,
            modifier = Modifier.size(width = NOW_PLAYING_METER_WIDTH, height = NOW_PLAYING_METER_HEIGHT),
            displayBandCount = NOW_PLAYING_METER_BARS,
            showPeaks = false,
            barSpacing = 2.dp,
            minimumBarHeight = 2.dp
        )
    }
}

/** Compose UI test tags exposed by [ListenScreen]. */
object ListenScreenTestTags {
    const val GRID = "listen_grid"
}

private val NOW_PLAYING_METER_WIDTH = 44.dp
private val NOW_PLAYING_METER_HEIGHT = 18.dp
private const val NOW_PLAYING_METER_BARS = 9

/** At least this wide and the player sits beside "Your stations" instead of over them. */
private val TWO_PANE_MIN_WIDTH = 600.dp

/** The narrowest a station tile is laid out: two fit across a 360 dp phone. */
private val TILE_MIN_WIDTH = 156.dp
private val LARGE_TEXT_TILE_MIN_WIDTH = 280.dp

/** Two panes: below this height the player uses the compact layout. */
private val STACKED_MIN_HEIGHT = 480.dp

/** Two panes, stacked player: at most this share of the window height goes to the artwork. */
private const val ARTWORK_HEIGHT_FRACTION = 0.4f
private val MAX_STACKED_ARTWORK = 280.dp
private val PLAYER_MAX_WIDTH = 480.dp

/**
 * The compact card's artwork: as tall as the status row over two lines of name and two of
 * track at the default text size, so the text never makes the card taller than its picture.
 */
private val COMPACT_ARTWORK = 132.dp

/** With less of the card than this left on screen, most of its play button is cut off or gone. */
private val PLAYER_OFF_SCREEN_REMAINDER = 64.dp
private val LARGE_TEXT_ARTWORK = 64.dp
private val STATUS_ROW_MIN_HEIGHT = 28.dp
private val STATUS_INDICATOR_SIZE = 24.dp

/** Artwork at least this big gets the larger corner radius and the larger type under it. */
private val LARGE_ARTWORK_THRESHOLD = 200.dp
private val PLAY_BUTTON_HEIGHT = 72.dp
private val PLAY_BUTTON_ACTIVE_CORNER = 24.dp
private val PLAY_BUTTON_MAX_WIDTH = 280.dp
private val SIDE_BUTTON_SIZE = 56.dp
private const val FAILURE_MAX_LINES = 4

/** The lines the player card holds for the station's name, and for the track under it. */
private const val NAME_LINES = 2
private const val TRACK_LINES = 2
private val NAME_TRACK_GAP = 2.dp

/** Connecting… / Reconnecting… / Live / the failure's short text, or Paused when idle. */
@Composable
private fun StatusBadge(status: PlaybackStatus, failure: StreamFailure?) {
    val text = when (status) {
        PlaybackStatus.CONNECTING -> stringResource(R.string.status_connecting)
        PlaybackStatus.RECONNECTING -> stringResource(R.string.stream_reconnecting)
        PlaybackStatus.LIVE -> stringResource(R.string.status_live)
        PlaybackStatus.FAILED -> stringResource(playbackStateRes(status, failure))
        PlaybackStatus.IDLE -> stringResource(R.string.station_paused)
    }
    val colors = MaterialTheme.colorScheme
    val (container, content) = when (status) {
        PlaybackStatus.FAILED -> colors.errorContainer to colors.onErrorContainer

        // On the live card's primary container: the one filled badge, with the play button.
        PlaybackStatus.LIVE -> colors.primary to colors.onPrimary

        // The page colour, like the buttons beside the play button: quiet on the neutral card.
        PlaybackStatus.IDLE -> colors.surface to colors.onSurfaceVariant

        else -> colors.secondaryContainer to colors.onSecondaryContainer
    }
    Surface(
        shape = RoundedCornerShape(50),
        color = container,
        contentColor = content,
        // Announce state changes (connecting → live, live → error) without a focus move.
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
        )
    }
}

/** The favourite toggle for the current station; disabled for the app's own stream. */
@Composable
private fun FavoriteButton(isFavorite: Boolean, enabled: Boolean, onToggle: () -> Unit) {
    val stateText = stringResource(if (isFavorite) R.string.favorite_on else R.string.favorite_off)
    FilledTonalIconToggleButton(
        checked = isFavorite,
        onCheckedChange = { onToggle() },
        // Material 3 Expressive: the button's shape morphs between round and squared as the
        // station is saved and unsaved, and squeezes while pressed.
        shapes = IconButtonDefaults.toggleableShapes(),
        // The page colour saved or not, cut out of the card: the filled heart in the primary
        // colour says "saved", and the play button stays the only loud thing in the row.
        colors = IconButtonDefaults.filledTonalIconToggleButtonColors(
            containerColor = MaterialTheme.colorScheme.surfaceBright,
            contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
            checkedContainerColor = MaterialTheme.colorScheme.surfaceBright,
            checkedContentColor = MaterialTheme.colorScheme.primary
        ),
        enabled = enabled,
        modifier = Modifier
            .size(SIDE_BUTTON_SIZE)
            .semantics { stateDescription = stateText }
    ) {
        Icon(
            imageVector = if (isFavorite) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
            contentDescription = stringResource(R.string.favorite)
        )
    }
}

/**
 * The sleep timer, one tap from the play button: a menu of the same durations Settings offers,
 * with the current one ticked. The button is filled while a timer is running.
 */
@Composable
private fun SleepTimerButton(selected: SleepTimerDuration, onSelect: (SleepTimerDuration) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        FilledTonalIconButton(
            onClick = { expanded = true },
            // A running timer fills the button, in the tertiary colour: noticeable, and not a
            // second primary button beside Play.
            colors = if (selected.isActive) {
                IconButtonDefaults.filledTonalIconButtonColors(
                    containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                    contentColor = MaterialTheme.colorScheme.onTertiaryContainer
                )
            } else {
                IconButtonDefaults.filledTonalIconButtonColors(
                    containerColor = MaterialTheme.colorScheme.surfaceBright,
                    contentColor = MaterialTheme.colorScheme.onSurfaceVariant
                )
            },
            modifier = Modifier.size(SIDE_BUTTON_SIZE)
        ) {
            Icon(
                imageVector = Icons.Default.Bedtime,
                contentDescription = stringResource(R.string.sleep_timer)
            )
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            SleepTimerDuration.entries.forEach { duration ->
                DropdownMenuItem(
                    text = { Text(stringResource(duration.labelRes)) },
                    trailingIcon = {
                        if (duration == selected) Icon(Icons.Default.Check, contentDescription = null)
                    },
                    onClick = {
                        expanded = false
                        onSelect(duration)
                    }
                )
            }
        }
    }
}

/**
 * The app bar's overflow on the listen tab. Its only entry is "Open in Apple Music" —
 * ShoutKit's one external link — which is disabled until the album-art lookup has found the
 * track's page. The button itself is always there and always opens, so the actions beside it
 * do not move and it never looks broken.
 */
@Composable
internal fun NowPlayingOverflow(trackViewUrl: String?) {
    val context = LocalContext.current
    var expanded by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { expanded = true }) {
            Icon(
                imageVector = Icons.Default.MoreVert,
                contentDescription = stringResource(R.string.more_options)
            )
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.open_in_apple_music)) },
                enabled = trackViewUrl != null,
                onClick = {
                    expanded = false
                    try {
                        trackViewUrl?.let { context.startActivity(Intent(Intent.ACTION_VIEW, it.toUri())) }
                    } catch (_: ActivityNotFoundException) {
                        // No browser or Music app to handle it; nothing useful to do.
                    }
                }
            )
        }
    }
}

@Preview(showBackground = true, name = "Listen playing", widthDp = 400, heightDp = 800)
@Composable
private fun ListenScreenPlayingPreview() {
    SirTheme {
        ListenScreen(
            state = RadioUiState(
                isConnected = true,
                isPlaying = true,
                station = PreviewFixtures.kexp,
                trackTitle = "Sweet Home Alabama",
                artist = "Lynyrd Skynyrd",
                isFavorite = true
            ),
            onToggle = {}
        )
    }
}
