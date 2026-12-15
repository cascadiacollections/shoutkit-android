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
 */
internal fun Player.rejoinLiveEdge() {
    if (playbackState != Player.STATE_IDLE) stop()
    seekToDefaultPosition()
    prepare()
}
