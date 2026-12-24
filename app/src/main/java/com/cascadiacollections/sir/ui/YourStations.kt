package com.cascadiacollections.sir.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.cascadiacollections.sir.PlaybackStatus
import com.cascadiacollections.sir.R
import com.cascadiacollections.sir.core.model.Station
import com.cascadiacollections.sir.core.playback.StreamFailure
import com.cascadiacollections.sir.ui.icons.GraphicEq
import com.cascadiacollections.sir.ui.icons.Pause
import com.cascadiacollections.sir.ui.theme.SirTheme

/**
 * One of the listener's own stations on the Listen tab: artwork and name in a tile a thumb
 * can hit without aiming. Tapping plays it.
 *
 * The selected station is outlined and carries a mark for what it is doing ([PlaybackBadge]),
 * so it is not told apart by a tint alone. TalkBack hears it in words ("Now playing",
 * "Paused", "Stream error") as the tile's state. The long-press menu's entries ([actions])
 * are offered again as custom accessibility actions, since a long-press menu cannot be found
 * from a screen reader.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun YourStationTile(
    station: Station,
    isSelected: Boolean,
    onPlay: () -> Unit,
    actions: List<TileAction>,
    modifier: Modifier = Modifier,
    playback: PlaybackStatus = PlaybackStatus.LIVE,
    failure: StreamFailure? = null
) {
    var menuOpen by remember { mutableStateOf(false) }
    val playLabel = stringResource(R.string.play_station)
    val state = stringResource(playbackStateRes(playback, failure))
    val shape = RoundedCornerShape(TILE_CORNER)
    val colors = MaterialTheme.colorScheme
    Box(modifier = modifier) {
        Surface(
            shape = shape,
            color = if (isSelected) colors.secondaryContainer else colors.surfaceContainer,
            // The same strong text on the selected tile: its container's own "on" colour is
            // paler, which made the station that is playing look like the disabled one.
            contentColor = colors.onSurface,
            border = BorderStroke(SELECTED_OUTLINE, colors.primary).takeIf { isSelected },
            modifier = Modifier
                .fillMaxWidth()
                .clip(shape)
                .combinedClickable(
                    enabled = station.isPlayable,
                    onClickLabel = playLabel,
                    onClick = onPlay,
                    onLongClick = { menuOpen = true }.takeIf { actions.isNotEmpty() }
                )
                .testTag(YourStationsTestTags.tile(station.id))
                .semantics(mergeDescendants = true) {
                    selected = isSelected
                    if (isSelected) stateDescription = state
                    customActions = actions.map { action ->
                        CustomAccessibilityAction(action.label) {
                            action.onClick()
                            true
                        }
                    }
                }
        ) {
            Row(
                modifier = Modifier.heightIn(min = TILE_ARTWORK_SIZE),
                verticalAlignment = Alignment.CenterVertically
            ) {
                TileArtwork(station = station, badge = playback.takeIf { isSelected })
                Text(
                    text = station.name,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 12.dp, vertical = 6.dp)
                )
            }
        }
        StationActionsMenu(expanded = menuOpen, onDismiss = { menuOpen = false }, actions = actions)
    }
}

/**
 * The artwork at the tile's leading edge. At large text sizes a tile is taller than its
 * artwork, which then sits inset with corners of its own instead of stuck to one edge.
 */
@Composable
private fun TileArtwork(station: Station, badge: PlaybackStatus?) {
    val inset = LocalDensity.current.fontScale >= LARGE_TEXT_FONT_SCALE
    Box {
        StationArtworkImage(
            station = station,
            stationName = station.name,
            size = if (inset) TILE_INSET_ARTWORK_SIZE else TILE_ARTWORK_SIZE,
            modifier = if (inset) {
                Modifier
                    .padding(start = 8.dp, top = 8.dp, bottom = 8.dp)
                    .clip(RoundedCornerShape(TILE_INSET_ARTWORK_CORNER))
            } else {
                Modifier
            }
        )
        if (badge != null) {
            // Half on the artwork's trailing edge, half on the gap before the name: on the
            // picture itself it covered the second letter of a monogram.
            PlaybackBadge(
                playback = badge,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .offset(x = PLAYBACK_BADGE_OVERHANG, y = -PLAYBACK_BADGE_INSET)
            )
        }
    }
}

/**
 * What the selected station is doing, as a glyph at the corner of its artwork: level bars
 * while live, a pause mark when nothing is sounding, a warning in the error colour after a
 * failure, dots while a stream is on its way. A shape as well as a colour, with a ring that
 * keeps it apart from artwork of its own colour; the words are on the player card, and in
 * the tile's state description for TalkBack. Not a line of text, so the station's name keeps
 * both its lines.
 */
@Composable
internal fun PlaybackBadge(playback: PlaybackStatus, modifier: Modifier = Modifier, size: Dp = PLAYBACK_BADGE_SIZE) {
    val colors = MaterialTheme.colorScheme
    val failed = playback == PlaybackStatus.FAILED
    val waiting = playback == PlaybackStatus.CONNECTING || playback == PlaybackStatus.RECONNECTING
    Surface(
        shape = CircleShape,
        color = if (failed) colors.error else colors.primary,
        contentColor = if (failed) colors.onError else colors.onPrimary,
        border = BorderStroke(2.dp, colors.surface),
        modifier = modifier.size(size)
    ) {
        Icon(
            imageVector = when (playback) {
                PlaybackStatus.LIVE -> Icons.Default.GraphicEq
                PlaybackStatus.FAILED -> Icons.Default.Warning
                PlaybackStatus.IDLE -> Icons.Default.Pause
                PlaybackStatus.CONNECTING, PlaybackStatus.RECONNECTING -> Icons.Default.MoreVert
            },
            // Decorative: the tile is announced as selected, with its state.
            contentDescription = null,
            modifier = Modifier
                .padding(size / PLAYBACK_BADGE_PADDING_DIVISOR)
                // The overflow dots on their side: an ellipsis for "on its way".
                .rotate(if (waiting) QUARTER_TURN else 0f)
        )
    }
}

/**
 * The long-press menu for a "Your stations" tile: save or unsave it, hide it from the recently
 * played lists when it is on them ([canHide]; a saved station stays on this screen but leaves
 * the lists of the TV, the car and the watch), and the automation actions every station row has.
 */
@Composable
internal fun yourStationActions(
    station: Station,
    isSaved: Boolean,
    canHide: Boolean,
    onSaveToggle: () -> Unit,
    onHide: () -> Unit
): List<TileAction> {
    val saveLabel =
        stringResource(if (isSaved) R.string.remove_from_my_stations else R.string.add_to_my_stations)
    val hideLabel = stringResource(R.string.hide_from_recently_played)
    return listOfNotNull(
        TileAction(saveLabel, onSaveToggle),
        TileAction(hideLabel, onHide).takeIf { canHide }
    ) + stationAutomationActions(station)
}

/** A suggested station's menu: save it, and the automation actions every station row has. */
@Composable
internal fun suggestionActions(station: Station, onSave: () -> Unit): List<TileAction> =
    listOf(TileAction(stringResource(R.string.add_to_my_stations), onSave)) + stationAutomationActions(station)

/**
 * Nothing saved and nothing played yet: say so. Suggestions and "Find stations" follow it.
 * [playedThisVisit]: the listener has just played or saved a suggestion, which stays where it
 * was tapped until the screen is next opened, so the sentence says when it will be here
 * instead of going on promising what has visibly not happened.
 */
@Composable
internal fun YourStationsEmpty(modifier: Modifier = Modifier, playedThisVisit: Boolean = false) {
    Text(
        text = stringResource(if (playedThisVisit) R.string.your_stations_next_visit else R.string.library_empty),
        style = MaterialTheme.typography.bodyLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier
            .fillMaxWidth()
            .padding(top = 24.dp, bottom = 8.dp)
            .testTag(YourStationsTestTags.EMPTY)
    )
}

/** "Find stations": to the Browse tab and its search field, from the end of the Listen page. */
@Composable
internal fun FindStationsButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    FilledTonalButton(
        onClick = onClick,
        contentPadding = ButtonDefaults.ButtonWithIconContentPadding,
        modifier = modifier.testTag(YourStationsTestTags.FIND_STATIONS)
    ) {
        Icon(
            imageVector = Icons.Default.Search,
            contentDescription = null,
            modifier = Modifier.size(ButtonDefaults.IconSize)
        )
        Text(
            text = stringResource(R.string.find_stations),
            modifier = Modifier.padding(start = ButtonDefaults.IconSpacing)
        )
    }
}

/** Compose UI test tags exposed by the Listen tab's "Your stations". */
object YourStationsTestTags {
    const val EMPTY = "your_stations_empty"
    const val FIND_STATIONS = "your_stations_find"

    /** Returns the test tag for the tile of the station with [id]. */
    fun tile(id: String) = "your_station_$id"
}

private val TILE_CORNER = 16.dp
private val PLAYBACK_BADGE_SIZE = 24.dp
private val PLAYBACK_BADGE_OVERHANG = 10.dp
private val PLAYBACK_BADGE_INSET = 4.dp
private const val PLAYBACK_BADGE_PADDING_DIVISOR = 5
private const val QUARTER_TURN = 90f

private val TILE_ARTWORK_SIZE = 64.dp
private val TILE_INSET_ARTWORK_SIZE = 56.dp
private val TILE_INSET_ARTWORK_CORNER = 12.dp
private val SELECTED_OUTLINE = 2.dp

@Preview(showBackground = true, name = "Your station tile", widthDp = 190)
@Composable
private fun YourStationTilePreview() {
    SirTheme {
        YourStationTile(station = PreviewFixtures.kexp, isSelected = false, onPlay = {}, actions = emptyList())
    }
}

@Preview(showBackground = true, name = "Your station tile, playing", widthDp = 190)
@Composable
private fun YourStationTilePlayingPreview() {
    SirTheme {
        YourStationTile(station = PreviewFixtures.kexp, isSelected = true, onPlay = {}, actions = emptyList())
    }
}

@Preview(showBackground = true, name = "Your stations, empty")
@Composable
private fun YourStationsEmptyPreview() {
    SirTheme {
        YourStationsEmpty()
    }
}
