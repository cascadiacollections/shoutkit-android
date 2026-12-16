package com.cascadiacollections.sir.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.cascadiacollections.sir.PlaybackStatus
import com.cascadiacollections.sir.R
import com.cascadiacollections.sir.RadioUiState
import com.cascadiacollections.sir.core.model.Station
import com.cascadiacollections.sir.displayedFailure
import com.cascadiacollections.sir.status

/**
 * A single station row, shared by the browse and library tabs.
 *
 * Tapping anywhere on the row starts playback, which leaves the trailing slot free for
 * the list-specific action (save, remove, ...). [onLongClick] is opt-in per call site
 * (the library's saved-stations section opens the edit sheet; browse results open the
 * automation menu). [subtitle] defaults to "Genre · 128 kbps", the same line the browse
 * results show; null or empty omits the supporting line. The station's name is the headline,
 * so the subtitle never repeats it.
 *
 * The artwork is the same tile the mini player and Now Playing use: the station's favicon,
 * or its monogram when there is none. The station that is selected keeps its artwork and is
 * marked by its name in the primary colour over what [playback] says it is doing: "Now playing",
 * "Connecting…", "Reconnecting…", or "Paused" when nothing is sounding or on its way.
 * [isPlaying] says which station is selected, not whether it is sounding.
 */
@Composable
fun StationRow(
    station: Station,
    isPlaying: Boolean,
    onPlay: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    subtitle: String? = defaultSubtitle(station),
    playback: PlaybackStatus = PlaybackStatus.LIVE,
    trailing: @Composable (() -> Unit)? = null
) {
    val selectedLabel = playback.stateLabelRes
    ListItem(
        modifier = modifier.combinedClickable(
            enabled = station.isPlayable,
            onClickLabel = stringResource(R.string.play_station),
            onClick = onPlay,
            onLongClick = onLongClick
        ),
        supportingContent = when {
            isPlaying -> {
                { Text(stringResource(selectedLabel)) }
            }

            subtitle.isNullOrEmpty() -> null

            else -> {
                { Text(subtitle) }
            }
        },
        leadingContent = {
            // Decorative: the row's click label already says "Play station".
            StationArtworkImage(
                station = station,
                stationName = station.name,
                size = ARTWORK_SIZE,
                modifier = Modifier.clip(RoundedCornerShape(ARTWORK_CORNER))
            )
        },
        trailingContent = trailing
    ) {
        Text(
            text = station.name,
            color = if (isPlaying) MaterialTheme.colorScheme.primary else Color.Unspecified
        )
    }
}

/**
 * What the selected station is doing, in a word or two: "Now playing", "Connecting…",
 * "Reconnecting…", or "Paused" when nothing is sounding or on its way. The selected row's
 * supporting line, and (through [transportStateRes]) the state TalkBack reads on the
 * play/pause buttons, whose own label names the action ("Pause") rather than the state.
 */
@get:StringRes
internal val PlaybackStatus.stateLabelRes: Int
    // A station just tapped is on its way, not paused.
    get() = when (this) {
        PlaybackStatus.LIVE -> R.string.station_now_playing
        PlaybackStatus.CONNECTING -> R.string.status_connecting
        PlaybackStatus.RECONNECTING -> R.string.stream_reconnecting
        PlaybackStatus.FAILED, PlaybackStatus.IDLE -> R.string.station_paused
    }

/**
 * The state TalkBack reads on the play/pause buttons: [stateLabelRes], except after a failure,
 * where it is the failure's short text ("Stream error", "No connection") that the status badge
 * and mini player show, so "Retry" is not paired with "Paused".
 */
@get:StringRes
internal val RadioUiState.transportStateRes: Int
    get() = when (status) {
        PlaybackStatus.FAILED ->
            displayedFailure?.displayMessageRes(short = true) ?: R.string.failure_stream_error_short

        else -> status.stateLabelRes
    }

@Composable
@ReadOnlyComposable
private fun defaultSubtitle(station: Station): String {
    val resources = LocalResources.current
    return station.browseSubtitle { resources.getString(R.string.bitrate_kbps, it) }
}

private val ARTWORK_SIZE = 40.dp
private val ARTWORK_CORNER = 8.dp
