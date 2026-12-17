package com.cascadiacollections.sir

import androidx.media3.common.Player

/**
 * Whether a stream the listener still wants has stopped and needs starting again: idle after
 * an error or a stall, or ended because the server closed a live stream. A player that is
 * already buffering or ready is on its way back (the listener pressed Retry), and is left alone.
 */
internal val Player.needsRejoin: Boolean
    get() = playWhenReady && (playbackState == Player.STATE_IDLE || playbackState == Player.STATE_ENDED)

/**
 * Starts the current item again at the live edge, keeping the item and the last track shown on
 * it. An ended player ignores `prepare()`, so anything not idle is stopped first.
 *
 * The item is set again rather than only re-prepared, so the player builds a new media source
 * for it. A progressive source keeps the duration it learned when a server closed the last
 * connection (Media3's `ProgressiveMediaSource` reuses it whenever a new connection reports
 * none), so a re-prepared live stream became a finite item as long as that connection. Once
 * playback passed that length, Media3's stuck-player check failed the stream ("stuck playing
 * without ending") a minute later, and every reconnect after that kept the same length: a
 * drop-out and a "Reconnecting…" every few minutes until the station was changed.
 */
internal fun Player.rejoinLiveEdge() {
    if (playbackState != Player.STATE_IDLE) stop()
    val item = currentMediaItem
    // true: reset the position (to the live edge).
    if (item != null) setMediaItem(item, true) else seekToDefaultPosition()
    prepare()
}
