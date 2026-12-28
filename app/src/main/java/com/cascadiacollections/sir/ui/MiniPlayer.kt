@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package com.cascadiacollections.sir.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.cascadiacollections.android.audiolevels.AudioLevels
import com.cascadiacollections.sir.PlaybackStatus
import com.cascadiacollections.sir.R
import com.cascadiacollections.sir.RadioUiState
import com.cascadiacollections.sir.displayedFailure
import com.cascadiacollections.sir.status
import com.cascadiacollections.sir.trackLine
import com.cascadiacollections.sir.transportAction
import com.cascadiacollections.sir.ui.theme.SirTheme
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow

/**
 * Compact now-playing bar shown above the navigation bar on every tab except listen,
 * so playback stays reachable while browsing.
 *
 * Always mounted at a fixed height (rather than conditionally composed) so switching tabs
 * never shifts the navigation chrome above it. Until the controller connects the row is an
 * idle placeholder; interactivity is gated on that, not on whether a track is known — a
 * stream can be actively playing with no ICY title.
 *
 * Shows the station's artwork (or the track's album art) and name over the track line, or
 * the short form of a failure. Tapping the bar returns to the listen tab; only the
 * transport button is a separate target, which keeps the touch target for "go back to what
 * I'm hearing" large.
 */
@Composable
fun MiniPlayer(
    state: RadioUiState,
    onToggle: () -> Unit,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    showVisualizer: Boolean = false,
    audioLevels: Flow<AudioLevels> = emptyFlow()
) {
    val isIdle = !state.isConnected
    val stationName = state.station?.name?.takeIf { it.isNotBlank() }
        ?: stringResource(R.string.station_name)
    val subtitle = miniPlayerSubtitle(state)
    val action = state.transportAction

    Surface(
        modifier = modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        tonalElevation = 3.dp
    ) {
        Box {
            Row(
                modifier = Modifier
                    .clickable(onClick = onClick, enabled = !isIdle)
                    .fillMaxWidth()
                    .padding(start = 12.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                NowPlayingArtwork(
                    albumArtUrl = state.albumArtUrl,
                    station = state.station,
                    stationName = stationName,
                    size = 48.dp,
                    shape = RoundedCornerShape(12.dp)
                )
                // One accessibility element: "<station>, <track or status>".
                Column(
                    modifier = Modifier
                        .weight(1f)
                        // The end gap keeps a long track line off the level bars beside it.
                        .padding(start = 12.dp, end = 8.dp)
                        .semantics(mergeDescendants = true) {}
                ) {
                    Text(
                        text = stationName,
                        style = MaterialTheme.typography.titleSmall,
                        color = if (isIdle) {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (state.status == PlaybackStatus.FAILED) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (showVisualizer && state.status == PlaybackStatus.LIVE) MiniMeter(audioLevels)
                // The label names the action ("Pause"); the state says what is happening now.
                val playbackState = stringResource(state.transportStateRes)
                // Filled in the primary colour: the bar's one action, as on the Listen tab.
                FilledIconButton(
                    onClick = onToggle,
                    enabled = !isIdle,
                    modifier = Modifier
                        .padding(start = 8.dp, end = 12.dp)
                        .semantics {
                            if (!isIdle) stateDescription = playbackState
                        }
                ) {
                    Icon(
                        imageVector = action.icon,
                        contentDescription = stringResource(action.labelRes)
                    )
                }
            }
            // Over the top edge, so the bar does not make the mini player taller (and move
            // the screen above it) while a stream connects.
            if (state.isBuffering) {
                LinearWavyProgressIndicator(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.TopCenter)
                )
            }
        }
    }
}

/** What the mini player says under the station's name: the state when there is one to tell, else the track. */
@Composable
@ReadOnlyComposable
private fun miniPlayerSubtitle(state: RadioUiState): String {
    val status = when (state.status) {
        PlaybackStatus.FAILED -> state.displayedFailure?.let { stringResource(it.displayMessageRes(short = true)) }

        PlaybackStatus.RECONNECTING -> stringResource(R.string.stream_reconnecting)

        // In words too: the bar along the top edge is thin, and still when animations are off.
        PlaybackStatus.CONNECTING -> stringResource(R.string.status_connecting).takeIf { state.isConnected }

        else -> null
    }
    if (status != null) return status
    return if (state.isAdBreakMuted) {
        stringResource(R.string.ad_break_muted)
    } else {
        state.trackLine() ?: stringResource(R.string.track_live_radio)
    }
}

/**
 * Five bars folded from the same 24-band stream Now Playing draws (spec, "Compact meters"),
 * shown only while there is sound: at rest they were a row of dots that read as a loading mark.
 * Left out when the system removes animations, and at large text sizes, where the station
 * name needs the width.
 */
@Composable
private fun MiniMeter(audioLevels: Flow<AudioLevels>) {
    val reduceMotion = rememberReduceMotion()
    val largeText = LocalDensity.current.fontScale >= LARGE_TEXT_FONT_SCALE
    if (reduceMotion || largeText) return
    LiveLevelMeter(
        active = true,
        levels = audioLevels,
        modifier = Modifier.size(width = 22.dp, height = 16.dp),
        displayBandCount = MINI_METER_BARS,
        showPeaks = false,
        barSpacing = 2.dp,
        minimumBarHeight = 2.dp
    )
}

/** The mini player's bar count, as on iOS. */
private const val MINI_METER_BARS = 5

@Preview(showBackground = true, name = "Mini player idle")
@Composable
private fun MiniPlayerIdlePreview() {
    SirTheme {
        MiniPlayer(
            state = RadioUiState(),
            onToggle = {},
            onClick = {}
        )
    }
}

@Preview(showBackground = true, name = "Mini player playing")
@Composable
private fun MiniPlayerPlayingPreview() {
    SirTheme {
        MiniPlayer(
            state = RadioUiState(
                isConnected = true,
                isPlaying = true,
                station = PreviewFixtures.kexp,
                trackTitle = "Sweet Home Alabama",
                artist = "Lynyrd Skynyrd"
            ),
            onToggle = {},
            onClick = {}
        )
    }
}
