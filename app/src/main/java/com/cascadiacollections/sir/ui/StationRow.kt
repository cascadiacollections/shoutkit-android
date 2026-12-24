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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.cascadiacollections.sir.PlaybackStatus
import com.cascadiacollections.sir.R
import com.cascadiacollections.sir.RadioUiState
import com.cascadiacollections.sir.core.model.Station
import com.cascadiacollections.sir.core.playback.StreamFailure
import com.cascadiacollections.sir.displayedFailure
import com.cascadiacollections.sir.status
import com.cascadiacollections.sir.ui.theme.SirTheme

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
 * "Connecting…", "Reconnecting…", or "Paused" when nothing is sounding or on its way. After a
 * failure it reads what went wrong ("Stream error", "No connection"), from [failure], as the
 * play buttons do. [isPlaying] says which station is selected, not whether it is sounding.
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
    failure: StreamFailure? = null,
    trailing: @Composable (() -> Unit)? = null
) {
    val selectedLabel = playbackStateRes(playback, failure)
    ListItem(
        modifier = modifier.combinedClickable(
            enabled = station.isPlayable,
            onClickLabel = stringResource(R.string.play_station),
            onClick = onPlay,
            onLongClick = onLongClick
        ),
        supportingContent = when {
            isPlaying -> {
                {
                    Text(
                        text = stringResource(selectedLabel),
                        // A failure in the error colour, as on the player and its tile.
                        color = if (playback == PlaybackStatus.FAILED) {
                            MaterialTheme.colorScheme.error
                        } else {
                            Color.Unspecified
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            subtitle.isNullOrEmpty() -> null

            else -> {
                // Two lines, so "Genre · 128 kbps" is whole at large text sizes too.
                { Text(subtitle, maxLines = 2, overflow = TextOverflow.Ellipsis) }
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
        // Two lines at most: some directory entries are a paragraph of keywords, and one of
        // those used to take most of a screen.
        Text(
            text = station.name,
            color = if (isPlaying) MaterialTheme.colorScheme.primary else Color.Unspecified,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/**
 * What the selected station is doing, in a word or two: "Now playing", "Connecting…",
 * "Reconnecting…", or "Paused" when nothing is sounding or on its way. [playbackStateRes]
 * replaces "Paused" with the failure after one.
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
 * What playback is doing, as the selected station row's supporting line and the state TalkBack
 * reads on the play/pause buttons (whose own label names the action, "Pause"): [stateLabelRes],
 * except after a failure, where it is the failure's short text ("Stream error", "No connection")
 * that the status badge and mini player show, so neither the row nor "Retry" says "Paused".
 */
@StringRes
internal fun playbackStateRes(status: PlaybackStatus, failure: StreamFailure?): Int = when (status) {
    PlaybackStatus.FAILED -> failure?.displayMessageRes(short = true) ?: R.string.failure_stream_error_short
    else -> status.stateLabelRes
}

/** [playbackStateRes] for the current playback: the play/pause buttons' state description. */
@get:StringRes
internal val RadioUiState.transportStateRes: Int
    get() = playbackStateRes(status, displayedFailure)

@Composable
@ReadOnlyComposable
private fun defaultSubtitle(station: Station): String {
    val resources = LocalResources.current
    return station.browseSubtitle { resources.getString(R.string.bitrate_kbps, it) }
}

private val ARTWORK_SIZE = 40.dp
private val ARTWORK_CORNER = 8.dp

@Preview(showBackground = true, name = "Station row")
@Composable
private fun StationRowPreview() {
    SirTheme {
        StationRow(
            station = PreviewFixtures.kexp,
            isPlaying = false,
            onPlay = {}
        )
    }
}

@Preview(showBackground = true, name = "Station row playing")
@Composable
private fun StationRowPlayingPreview() {
    SirTheme {
        StationRow(
            station = PreviewFixtures.kexp,
            isPlaying = true,
            onPlay = {},
            playback = PlaybackStatus.LIVE
        )
    }
}
