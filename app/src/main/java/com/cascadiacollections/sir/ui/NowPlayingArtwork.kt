package com.cascadiacollections.sir.ui

import androidx.annotation.StringRes
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import com.cascadiacollections.sir.R
import com.cascadiacollections.sir.TransportAction
import com.cascadiacollections.sir.core.artwork.StationMonogram
import com.cascadiacollections.sir.core.model.Station
import com.cascadiacollections.sir.core.playback.StreamFailure
import com.cascadiacollections.sir.ui.icons.Pause
import com.cascadiacollections.sir.ui.icons.Stop

/**
 * Album art when the iTunes lookup found some, otherwise the station's own artwork,
 * crossfading between the two as tracks change.
 *
 * Decorative for accessibility: the station and track are announced by the text beside it.
 */
@Composable
internal fun NowPlayingArtwork(
    albumArtUrl: String?,
    station: Station?,
    stationName: String,
    size: Dp,
    shape: Shape,
    modifier: Modifier = Modifier
) {
    Box(modifier = modifier.size(size).clip(shape)) {
        // The station's artwork is always underneath, so while a track's art is on its way
        // (or the system has turned the crossfade off) the square is never empty.
        StationArtworkImage(station = station, stationName = stationName, size = size)
        Crossfade(targetState = albumArtUrl, label = "nowPlayingArtwork") { url ->
            var albumFailed by remember(url) { mutableStateOf(false) }
            if (url != null && !albumFailed) {
                AsyncImage(
                    model = sizedRequest(url, size),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    onError = { albumFailed = true },
                    modifier = Modifier.size(size)
                )
            }
        }
    }
}

/**
 * The station's favicon, decoded at the size it is shown rather than at whatever size the
 * station uploaded; when it is missing or fails to load, a monogram tile in the station's
 * own colour.
 */
@Composable
internal fun StationArtworkImage(station: Station?, stationName: String, size: Dp, modifier: Modifier = Modifier) {
    val favicon = station?.favicon?.takeIf { it.isNotBlank() }
    var faviconFailed by remember(station?.id, favicon) { mutableStateOf(false) }
    var faviconLoaded by remember(station?.id, favicon) { mutableStateOf(false) }
    val monogram: @Composable (Modifier) -> Unit = { monogramModifier ->
        StationMonogramTile(
            monogram = StationMonogram.of(station?.id, station?.name?.takeIf { it.isNotBlank() } ?: stationName),
            size = size,
            modifier = monogramModifier
        )
    }
    if (favicon == null || faviconFailed) {
        monogram(modifier)
        return
    }
    Box(modifier = modifier.size(size)) {
        // Until the logo has arrived the station is its monogram, never an empty square.
        if (!faviconLoaded) monogram(Modifier)
        AsyncImage(
            model = sizedRequest(favicon, size),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            onSuccess = { faviconLoaded = true },
            onError = { faviconFailed = true },
            // A logo with a transparent background sits on a tile like every other station's
            // instead of floating on the page.
            modifier = Modifier
                .size(size)
                .then(
                    if (faviconLoaded) {
                        Modifier.background(MaterialTheme.colorScheme.surfaceContainerHighest)
                    } else {
                        Modifier
                    }
                )
        )
    }
}

/**
 * A generated placeholder: the station's initials on a colour derived from its identity.
 * Hidden from accessibility services, like the favicon it replaces.
 */
@Composable
internal fun StationMonogramTile(monogram: StationMonogram, size: Dp, modifier: Modifier = Modifier) {
    val fill = remember(monogram.hue) { monogramFill(monogram.hue) }
    BoxWithConstraints(
        modifier = modifier
            .size(size)
            .background(fill)
            // Decorative like the favicon it stands in for: the station's name is always
            // beside it, and TalkBack read the initials ("C F, Christmas FM") ahead of it.
            .clearAndSetSemantics { testTag = STATION_MONOGRAM_TAG },
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = monogram.initials,
            color = Color.White,
            fontWeight = FontWeight.SemiBold,
            fontSize = (maxWidth.value * MONOGRAM_TEXT_SCALE).sp,
            maxLines = 1
        )
    }
}

@Composable
@ReadOnlyComposable
private fun sizedRequest(url: String, size: Dp): ImageRequest {
    val px = with(LocalDensity.current) { size.roundToPx() }
    return ImageRequest.Builder(LocalPlatformContext.current)
        .data(url)
        .size(px)
        .build()
}

/** Test tag on [StationMonogramTile], whose initials are hidden from the semantics tree. */
internal const val STATION_MONOGRAM_TAG = "station_monogram"

/**
 * The fill of a monogram tile for a station's [hue]: the usual lightness where white initials
 * already stand out by [MONOGRAM_MIN_CONTRAST], and as much darker as it takes where they do
 * not. Yellows, greens and cyans are bright at a lightness where blues and reds are dark: at
 * the usual one, white on hue 60 was 3.2:1, and in a 40 dp row the initials are small text.
 */
internal fun monogramFill(hue: Float): Color {
    var lightness = MONOGRAM_LIGHTNESS
    var fill = Color.hsl(hue, MONOGRAM_SATURATION, lightness)
    while (fill.contrastWithWhite() < MONOGRAM_MIN_CONTRAST && lightness > MONOGRAM_DARKEST) {
        lightness -= MONOGRAM_LIGHTNESS_STEP
        fill = Color.hsl(hue, MONOGRAM_SATURATION, lightness)
    }
    return fill
}

/** The WCAG contrast ratio of white text on this colour. */
internal fun Color.contrastWithWhite(): Float = (1f + CONTRAST_FLARE) / (luminance() + CONTRAST_FLARE)

private const val MONOGRAM_SATURATION = 0.45f
private const val MONOGRAM_LIGHTNESS = 0.40f
private const val MONOGRAM_DARKEST = 0.25f
private const val MONOGRAM_LIGHTNESS_STEP = 0.01f

/** What small text needs against its background. */
internal const val MONOGRAM_MIN_CONTRAST = 4.5f
private const val CONTRAST_FLARE = 0.05f
private const val MONOGRAM_TEXT_SCALE = 0.36f

/** ShoutKit's copy for a failure: the long form on Listen, the short one on the mini-player. */
@StringRes
internal fun StreamFailure.displayMessageRes(short: Boolean): Int = when (this) {
    StreamFailure.NoNetwork ->
        if (short) R.string.failure_no_network_short else R.string.failure_no_network

    is StreamFailure.StationUnavailable ->
        if (short) R.string.failure_station_unavailable_short else R.string.failure_station_unavailable

    StreamFailure.Unplayable, StreamFailure.Transient ->
        if (short) R.string.failure_stream_error_short else R.string.failure_stream_error

    StreamFailure.Stalled ->
        if (short) R.string.failure_stalled_short else R.string.failure_stalled
}

/** Material icon representing this [TransportAction] in the play/pause/retry control. */
internal val TransportAction.icon: ImageVector
    get() = when (this) {
        TransportAction.PLAY -> Icons.Default.PlayArrow

        TransportAction.PAUSE -> Icons.Default.Pause

        // Stop, not a cross: it stops the attempt, it does not dismiss anything.
        TransportAction.CANCEL -> Icons.Default.Stop

        TransportAction.RETRY -> Icons.Default.Refresh
    }

/** String resource ID describing this [TransportAction] for accessibility labels. */
@get:StringRes
internal val TransportAction.labelRes: Int
    get() = when (this) {
        TransportAction.PLAY -> R.string.play
        TransportAction.PAUSE -> R.string.pause
        TransportAction.CANCEL -> R.string.cancel_connection
        TransportAction.RETRY -> R.string.retry
    }
