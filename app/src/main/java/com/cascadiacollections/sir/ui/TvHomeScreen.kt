package com.cascadiacollections.sir.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.cascadiacollections.android.audiolevels.AudioLevels
import com.cascadiacollections.sir.PlaybackStatus
import com.cascadiacollections.sir.R
import com.cascadiacollections.sir.RadioUiState
import com.cascadiacollections.sir.TransportAction
import com.cascadiacollections.sir.core.model.Station
import com.cascadiacollections.sir.displayedFailure
import com.cascadiacollections.sir.genreLabel
import com.cascadiacollections.sir.status
import com.cascadiacollections.sir.trackLine
import com.cascadiacollections.sir.transportAction
import com.cascadiacollections.sir.ui.icons.Pause
import com.cascadiacollections.sir.ui.icons.Stop
import com.cascadiacollections.sir.ui.theme.SirTheme
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow

/** The Popular shelf's load state. */
sealed interface TvPopular {
    /** Popular stations are currently being fetched. */
    data object Loading : TvPopular

    /** Popular stations failed to load with no cached entries to show. */
    data object Failed : TvPopular

    /** Popular [stations] loaded and ready to render in the TV shelf. */
    data class Loaded(val stations: List<Station>) : TvPopular
}

/** What the search row has to show under its field. */
sealed interface TvSearch {
    /** Nothing has been searched for yet. */
    data object Idle : TvSearch

    /** A search is in flight. */
    data object Loading : TvSearch

    /** The directory could not be reached. */
    data object Failed : TvSearch

    /** The search finished with [stations], which may be empty. */
    data class Loaded(val stations: List<Station>) : TvSearch
}

/**
 * ShoutKit's tvOS screen for Android TV: a now-playing banner over a search field and
 * horizontal station shelves (My Stations, Recently Played, Popular). Holding OK on a
 * station card saves it to My Stations or removes it. Built for the D-pad rather than
 * adapted from the phone — every control is a
 * focusable button or card, shelves scroll sideways and up/down moves between them — so
 * a remote reaches everything and focus is always visible.
 */
@Composable
fun TvHomeScreen(
    radio: RadioUiState,
    recents: List<Station>,
    popular: TvPopular,
    onStationSelected: (Station) -> Unit,
    onTogglePlayback: () -> Unit,
    onStop: () -> Unit,
    modifier: Modifier = Modifier,
    onRetryPopular: () -> Unit = {},
    audioLevels: Flow<AudioLevels> = emptyFlow(),
    saved: List<Station> = emptyList(),
    search: TvSearch = TvSearch.Idle,
    onSearch: (String) -> Unit = {},
    onToggleSave: (Station) -> Unit = {}
) {
    val savedIds = remember(saved) { saved.mapTo(HashSet()) { it.id } }
    val shelf = ShelfContext(
        currentId = radio.station?.id,
        currentStateRes = playbackStateRes(radio.status, radio.displayedFailure),
        savedIds = savedIds,
        onSelect = onStationSelected,
        onToggleSave = onToggleSave
    )
    Surface(modifier = modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        LazyColumn(
            contentPadding = PaddingValues(horizontal = 58.dp, vertical = 32.dp),
            verticalArrangement = Arrangement.spacedBy(36.dp)
        ) {
            item(key = "now-playing") {
                NowPlayingBanner(
                    radio = radio,
                    audioLevels = audioLevels,
                    isSaved = radio.station?.id in savedIds,
                    onTogglePlayback = onTogglePlayback,
                    onStop = onStop,
                    onToggleSave = onToggleSave
                )
            }
            item(key = "search") {
                SearchRow(search, shelf, onSearch)
            }
            // Always present, so the first save fills a shelf that is already there
            // rather than pushing the focused card down the screen.
            item(key = "saved") {
                val title = stringResource(R.string.saved_stations)
                if (saved.isEmpty()) {
                    ShelfMessage(title, stringResource(R.string.tv_hold_to_save))
                } else {
                    // Holding OK on a card here removes it from this very shelf.
                    Shelf(title, saved, shelf, holdRemovesCard = true)
                }
            }
            if (recents.isNotEmpty()) {
                item(key = "recents") {
                    Shelf(stringResource(R.string.recent_stations), recents, shelf)
                }
            }
            item(key = "popular") {
                PopularShelf(popular, shelf, onRetryPopular)
            }
        }
    }
}

/** The Popular shelf in each of its load states. */
@Composable
private fun PopularShelf(popular: TvPopular, context: ShelfContext, onRetryPopular: () -> Unit) {
    val title = stringResource(R.string.popular_stations)
    when (popular) {
        TvPopular.Loading -> ShelfMessage(title, stringResource(R.string.tv_loading_stations))

        TvPopular.Failed -> ShelfMessage(title, stringResource(R.string.tv_stations_unavailable)) {
            OutlinedButton(onClick = onRetryPopular, modifier = Modifier.focusScale()) {
                Icon(Icons.Default.Refresh, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.retry))
            }
        }

        is TvPopular.Loaded ->
            if (popular.stations.isEmpty()) {
                ShelfMessage(title, stringResource(R.string.tv_no_stations))
            } else {
                Shelf(title, popular.stations, context)
            }
    }
}

@Composable
private fun NowPlayingBanner(
    radio: RadioUiState,
    audioLevels: Flow<AudioLevels>,
    isSaved: Boolean,
    onTogglePlayback: () -> Unit,
    onStop: () -> Unit,
    onToggleSave: (Station) -> Unit
) {
    val stationName = radio.station?.name?.takeIf {
        it.isNotBlank()
    } ?: stringResource(R.string.station_name)
    Row(horizontalArrangement = Arrangement.spacedBy(32.dp), verticalAlignment = Alignment.Top) {
        StationArtworkImage(station = radio.station, stationName = stationName, size = 180.dp)
        Column(verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.weight(1f)) {
            Text(
                stationName,
                style = MaterialTheme.typography.displaySmall,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                radio.trackLine() ?: stringResource(R.string.tv_pick_a_station),
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            // What went wrong, as the phone's Listen screen says it under the track line.
            val failure = radio.displayedFailure
            if (failure != null && radio.status == PlaybackStatus.FAILED) {
                Text(
                    stringResource(failure.displayMessageRes(short = false)),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.error,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            // The same 24-band meter as the phone's Now Playing, sized for the ten-foot screen
            // as the tvOS banner's is. Only once a station is chosen, and not when the system
            // removes animations.
            if (radio.station != null && !rememberReduceMotion()) {
                LiveLevelMeter(
                    active = radio.status == PlaybackStatus.LIVE,
                    levels = audioLevels,
                    modifier = Modifier.size(width = 260.dp, height = 32.dp)
                )
            }
            TransportRow(radio, isSaved, onTogglePlayback, onStop, onToggleSave)
        }
    }
}

/** Play or pause, Stop, and saving the current station. */
@Composable
private fun TransportRow(
    radio: RadioUiState,
    isSaved: Boolean,
    onTogglePlayback: () -> Unit,
    onStop: () -> Unit,
    onToggleSave: (Station) -> Unit
) {
    val playFocus = remember { FocusRequester() }
    // Land on the transport so OK plays straight away, as the tvOS banner does.
    LaunchedEffect(Unit) { val _ = runCatching { playFocus.requestFocus() } }

    Row(horizontalArrangement = Arrangement.spacedBy(16.dp), modifier = Modifier.padding(top = 8.dp)) {
        val action = radio.transportAction
        // The label names the action ("Retry"); the state says what is happening, as on the
        // phone's play buttons ("No connection").
        val playbackState = stringResource(radio.transportStateRes)
        Button(
            onClick = onTogglePlayback,
            modifier = Modifier
                .focusRequester(playFocus)
                .focusScale()
                .semantics { stateDescription = playbackState }
        ) {
            Icon(
                when (action) {
                    TransportAction.PAUSE -> Icons.Default.Pause
                    TransportAction.RETRY -> Icons.Default.Refresh
                    TransportAction.CANCEL -> Icons.Default.Stop
                    TransportAction.PLAY -> Icons.Default.PlayArrow
                },
                contentDescription = null
            )
            Spacer(Modifier.width(8.dp))
            Text(
                stringResource(
                    when (action) {
                        TransportAction.PAUSE -> R.string.pause
                        TransportAction.RETRY -> R.string.retry
                        TransportAction.CANCEL -> R.string.tv_stop
                        TransportAction.PLAY -> R.string.play
                    }
                )
            )
        }
        OutlinedButton(onClick = onStop, modifier = Modifier.focusScale()) {
            Icon(Icons.Default.Stop, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.tv_stop))
        }
        // Only a directory station can be saved; the built-in stream has no id.
        radio.station?.takeIf { it.id.isNotBlank() }?.let { station ->
            SaveButton(isSaved, onClick = { onToggleSave(station) })
        }
    }
}

@Composable
private fun SaveButton(isSaved: Boolean, onClick: () -> Unit) {
    OutlinedButton(onClick = onClick, modifier = Modifier.focusScale()) {
        Icon(if (isSaved) Icons.Default.Favorite else Icons.Default.FavoriteBorder, contentDescription = null)
        Spacer(Modifier.width(8.dp))
        Text(stringResource(if (isSaved) R.string.remove_station else R.string.save_station))
    }
}

/**
 * The search field and, once something has been searched for, its results as a shelf.
 * The remote's OK opens the on-screen keyboard and its Search key runs the query; the
 * field keeps the text so the results stay labelled by what produced them.
 */
@Composable
private fun SearchRow(search: TvSearch, shelf: ShelfContext, onSearch: (String) -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            singleLine = true,
            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
            placeholder = { Text(stringResource(R.string.search_stations_hint)) },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(
                onSearch = {
                    // The keyboard covers the results on a TV, so it goes once it has done its job.
                    keyboard?.hide()
                    onSearch(query.trim())
                }
            ),
            modifier = Modifier
                .width(SEARCH_WIDTH)
                // A field holding text treats up and down as "move the cursor to the start
                // or end", which leaves the remote with no way out of it. On one line those
                // moves are worth nothing, so up and down always move focus instead.
                .onPreviewKeyEvent { event ->
                    val direction = when (event.key) {
                        Key.DirectionDown -> FocusDirection.Down
                        Key.DirectionUp -> FocusDirection.Up
                        else -> return@onPreviewKeyEvent false
                    }
                    if (event.type == KeyEventType.KeyDown) focusManager.moveFocus(direction)
                    true
                }
        )
        val title = stringResource(R.string.tv_search_results)
        when (search) {
            TvSearch.Idle -> Unit

            TvSearch.Loading -> ShelfMessage(title, stringResource(R.string.tv_searching))

            TvSearch.Failed -> ShelfMessage(title, stringResource(R.string.search_unavailable))

            is TvSearch.Loaded ->
                if (search.stations.isEmpty()) {
                    ShelfMessage(title, stringResource(R.string.search_no_results))
                } else {
                    Shelf(title, search.stations, shelf)
                }
        }
    }
}

/** What every shelf needs to draw and act on its cards. */
private class ShelfContext(
    val currentId: String?,
    /** What playback is doing, for the current station's card, as the phone's rows say it. */
    @param:StringRes val currentStateRes: Int,
    val savedIds: Set<String>,
    val onSelect: (Station) -> Unit,
    val onToggleSave: (Station) -> Unit
)

/**
 * A titled row of [StationCard]s. Focus stays somewhere visible as the row changes under it:
 * a focused card that moves (Recent puts the station just played first) is scrolled back
 * into view, and with [holdRemovesCard] (My Stations) holding OK first hands focus to a
 * neighbouring card, since the held one is about to disappear.
 */
@Composable
private fun Shelf(
    title: String,
    shelfStations: List<Station>,
    context: ShelfContext,
    holdRemovesCard: Boolean = false
) {
    // One card per station: cards are keyed by station, and a repeated key throws.
    val stations = remember(shelfStations) { shelfStations.distinctBy { it.shelfKey } }
    val listState = rememberLazyListState()
    val focusManager = LocalFocusManager.current
    val focus = remember { ShelfFocus() }
    LaunchedEffect(stations) { focus.keepInView(stations, listState) }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
        LazyRow(
            state = listState,
            horizontalArrangement = Arrangement.spacedBy(24.dp),
            // Room for the focused card to scale without clipping at the edges.
            contentPadding = PaddingValues(vertical = 12.dp, horizontal = 8.dp)
        ) {
            items(stations, key = { it.shelfKey }) { station ->
                val isCurrent = station.id == context.currentId
                StationCard(
                    station = station,
                    isCurrent = isCurrent,
                    stateLabel = if (isCurrent) stringResource(context.currentStateRes) else null,
                    isSaved = station.id in context.savedIds,
                    onClick = { context.onSelect(station) },
                    onLongClick = {
                        if (holdRemovesCard) focusManager.moveFocusOffRemovedCard()
                        context.onToggleSave(station)
                    },
                    onFocusChanged = { focused -> focus.onCardFocusChanged(station.shelfKey, focused) }
                )
            }
        }
    }
}

/** Which card of a shelf has focus, so a shelf that reorders can keep it on screen. */
private class ShelfFocus {
    private var focusedKey: String? = null

    fun onCardFocusChanged(key: String, focused: Boolean) {
        if (focused) {
            focusedKey = key
        } else if (focusedKey == key) {
            focusedKey = null
        }
    }

    /** Scrolls the focused card back into view if [stations] moved it off screen. */
    suspend fun keepInView(stations: List<Station>, listState: LazyListState) {
        val key = focusedKey ?: return
        val index = stations.indexOfFirst { it.shelfKey == key }
        if (index < 0) return
        // Once this change has been laid out: is the focused card still on screen?
        withFrameNanos { }
        if (listState.layoutInfo.visibleItemsInfo.none { it.index == index }) listState.scrollToItem(index)
    }
}

/** A card's identity on a shelf: its id, or its URL for a station without one. */
private val Station.shelfKey: String get() = id.ifBlank { url }

/**
 * Before a held card leaves its shelf: the next card takes focus, else the previous one,
 * else (it was the only card) the shelf below or the search field above. Otherwise focus
 * went with the removed card and the remote was left pointing at nothing.
 */
private fun FocusManager.moveFocusOffRemovedCard() {
    val _ = moveFocus(FocusDirection.Right) ||
        moveFocus(FocusDirection.Left) ||
        moveFocus(FocusDirection.Down) ||
        moveFocus(FocusDirection.Up)
}

/**
 * A station as a focusable card. OK plays it; holding OK saves it to My Stations or
 * removes it, the remote's stand-in for the phone's long-press menu. A saved station
 * carries a heart so the result of holding OK is visible on the card itself. The current
 * station's card reads [stateLabel] under its name instead of the genre, as the phone's
 * selected row does: "Now playing", "Connecting…", or what failed ("No connection").
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun StationCard(
    station: Station,
    isCurrent: Boolean,
    stateLabel: String?,
    isSaved: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onFocusChanged: (Boolean) -> Unit = {}
) {
    var focused by remember { mutableStateOf(false) }
    val saveLabel = stringResource(if (isSaved) R.string.remove_station else R.string.save_station)
    val hold = remember { OkHold() }
    Surface(
        shape = CardDefaults.shape,
        color = MaterialTheme.colorScheme.surfaceContainerHighest,
        border = when {
            focused -> BorderStroke(3.dp, MaterialTheme.colorScheme.primary)
            isCurrent -> BorderStroke(2.dp, MaterialTheme.colorScheme.outline)
            else -> null
        },
        modifier = Modifier
            .width(CARD_WIDTH)
            .onFocusChanged {
                if (it.isFocused != focused) onFocusChanged(it.isFocused)
                focused = it.isFocused
            }
            .scale(if (focused) FOCUSED_SCALE else 1f)
            .onPreviewKeyEvent(hold::onKey)
            .combinedClickable(
                role = Role.Button,
                onClickLabel = stringResource(R.string.play_station),
                onLongClickLabel = saveLabel,
                onLongClick = {
                    hold.onLongClick()
                    onLongClick()
                },
                onClick = onClick
            )
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Box {
                StationArtworkImage(station = station, stationName = station.name, size = CARD_WIDTH - 24.dp)
                if (isSaved) {
                    Icon(
                        Icons.Default.Favorite,
                        contentDescription = stringResource(R.string.favorite_on),
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.align(Alignment.TopEnd).padding(8.dp).size(24.dp)
                    )
                }
            }
            Text(
                station.name,
                style = MaterialTheme.typography.titleMedium,
                color = if (isCurrent) MaterialTheme.colorScheme.primary else Color.Unspecified,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                stateLabel ?: station.genreLabel().orEmpty(),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/**
 * Stops a held OK from also counting as a press. A remote's hold reaches the card as a
 * long click and then, when the button comes up, as a click as well, so saving a station
 * would also start playing it. This swallows the release that ends a hold.
 *
 * It also swallows the key repeats of a hold that began on another card. A held button
 * keeps sending repeats, and once a hold on My Stations moved focus to the next card,
 * those repeats started a new hold there, which removed that card too, and so on.
 */
private class OkHold {
    private var isDown = false
    private var swallowRelease = false

    fun onLongClick() {
        if (isDown) swallowRelease = true
    }

    fun onKey(event: KeyEvent): Boolean {
        if (event.key != Key.DirectionCenter && event.key != Key.Enter && event.key != Key.NumPadEnter) return false
        return when (event.type) {
            KeyEventType.KeyDown -> {
                val foreignRepeat = !isDown && event.nativeKeyEvent.repeatCount > 0
                if (!foreignRepeat) isDown = true
                foreignRepeat
            }

            KeyEventType.KeyUp -> {
                isDown = false
                swallowRelease.also { swallowRelease = false }
            }

            else -> false
        }
    }
}

@Composable
private fun ShelfMessage(title: String, message: String, action: (@Composable () -> Unit)? = null) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
        Text(message, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        action?.invoke()
    }
}

/**
 * Grows a focused control and rings it, so the remote's focus is obvious from the couch —
 * a Material button's own focus overlay is too faint at TV distance.
 */
@Composable
private fun Modifier.focusScale(): Modifier {
    var focused by remember { mutableStateOf(false) }
    val ring = MaterialTheme.colorScheme.primary
    return onFocusChanged { focused = it.isFocused }
        .scale(if (focused) FOCUSED_SCALE else 1f)
        .then(if (focused) Modifier.border(3.dp, ring, CircleShape) else Modifier)
}

private val CARD_WIDTH = 220.dp
private val SEARCH_WIDTH = 480.dp
private const val FOCUSED_SCALE = 1.08f

@Preview(showBackground = true, name = "TV home", device = "id:tv_1080p")
@Composable
private fun TvHomeScreenPreview() {
    SirTheme {
        TvHomeScreen(
            radio = RadioUiState(
                isConnected = true,
                isPlaying = true,
                station = PreviewFixtures.kexp,
                trackTitle = "Sweet Home Alabama",
                artist = "Lynyrd Skynyrd"
            ),
            recents = PreviewFixtures.stations.take(2),
            popular = TvPopular.Loaded(PreviewFixtures.stations),
            saved = listOf(PreviewFixtures.kexp),
            onStationSelected = {},
            onTogglePlayback = {},
            onStop = {}
        )
    }
}
