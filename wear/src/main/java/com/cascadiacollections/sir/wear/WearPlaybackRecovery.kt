package com.cascadiacollections.sir.wear

import android.os.Handler
import android.util.Log
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import com.cascadiacollections.sir.core.playback.EndOfStreamAction
import com.cascadiacollections.sir.core.playback.FinishedBroadcastPolicy
import com.cascadiacollections.sir.core.playback.RecoveryDecision
import com.cascadiacollections.sir.core.playback.ServiceNetworkResume
import com.cascadiacollections.sir.core.playback.StreamFailure
import com.cascadiacollections.sir.core.playback.StreamRecovery

/**
 * Everything the watch does about a stream that drops, as a [Player.Listener] on the service's
 * player. The same policy as the phone's `RadioPlaybackService`, from `:core:playback`:
 * - [StreamRecovery]'s budget: 3 reconnects at 2 s, 4 s and 8 s, for retryable failures of
 *   playback someone asked for, and for a live stream that ends (the server closed it), as
 *   [FinishedBroadcastPolicy.LIVE_END_FAILURE];
 * - then [ServiceNetworkResume]: up to ten minutes waiting on the default network, resuming
 *   once a new validated network appears.
 *
 * A pause (the listener's, a permanent audio focus loss, headphones disconnecting), a new
 * station, Stop, the listener's own Retry and audio playing again all end the wait.
 *
 * Before any of that, [failOver] gets the first say on an error of playback someone asked
 * for: the service tries the station playlist's next entry there, as the phone does, and
 * returns true when it did.
 *
 * [networkResume] builds the wait around this class's resume; the service passes
 * [ServiceNetworkResume.create], tests a fake network and clock.
 */
internal class WearPlaybackRecovery(
    private val player: Player,
    private val handler: Handler,
    private val failOver: () -> Boolean = { false },
    networkResume: (onResume: () -> Unit) -> ServiceNetworkResume
) : Player.Listener {

    private val recovery = StreamRecovery()
    private val networkResume = networkResume(::resumeAfterNetworkReturn)
    private val reconnect = Runnable { rejoin() }

    // Set while a prepare of ours (a reconnect or a resume) puts the player into buffering.
    // Any other buffering from idle is the listener pressing play: a Retry.
    private var preparing = false

    /** Whether the network is being watched for a resume. */
    val isWaitingForNetwork: Boolean get() = networkResume.isWaiting

    override fun onPlaybackStateChanged(playbackState: Int) {
        when (playbackState) {
            Player.STATE_READY -> {
                recovery.onReady()
                networkResume.reset()
            }

            Player.STATE_BUFFERING -> if (!preparing) {
                // The listener retrying a failure we had given up on: the wait is over, and
                // every resume is available again.
                handler.removeCallbacks(reconnect)
                networkResume.reset()
            }

            Player.STATE_ENDED -> onEnded()

            else -> Unit
        }
        preparing = false
    }

    override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
        if (playWhenReady) {
            // Failed while nobody was listening, stopped, or ended when a live stream's server
            // closed the connection: a plain play() from any route (watch UI, notification,
            // Bluetooth) has to rejoin rather than sit silent in IDLE or ENDED.
            val state = player.playbackState
            if (state == Player.STATE_IDLE || state == Player.STATE_ENDED) {
                handler.removeCallbacks(reconnect)
                networkResume.reset()
                rejoin()
            }
            return
        }
        // A paused stream never reconnects or resumes by itself.
        handler.removeCallbacks(reconnect)
        networkResume.reset()
    }

    override fun onPlayerError(error: PlaybackException) {
        val failure = error.toWearStreamFailure()
        Log.e(TAG, "Player error (attempt ${recovery.attemptLabel}, $failure)", error)
        if (player.playWhenReady && failOver()) return
        recover(failure)
    }

    /**
     * `STATE_ENDED`: a live stream whose server closed the connection, which arrives without an
     * error, or a finite broadcast that finished. A live end goes through the same budget as an
     * error, and then the same wait for the network, as on the phone. A finished broadcast
     * stops at its start, paused, so play replays it (the watch has no "Loop finished
     * broadcasts" setting).
     */
    private fun onEnded() {
        if (!player.playWhenReady) return
        when (FinishedBroadcastPolicy.onEnded(isCurrentItemFinite(), loopFinishedBroadcasts = false)) {
            EndOfStreamAction.REJOIN -> {
                recovery.onLiveEnd()
                Log.w(TAG, "Live stream ended unexpectedly (attempt ${recovery.attemptLabel})")
                recover(FinishedBroadcastPolicy.LIVE_END_FAILURE)
            }

            EndOfStreamAction.LOOP -> player.seekToDefaultPosition()

            EndOfStreamAction.STOP -> {
                player.pause()
                player.seekToDefaultPosition()
            }
        }
    }

    private fun isCurrentItemFinite(): Boolean = !player.currentTimeline.isEmpty && FinishedBroadcastPolicy.isFinite(
        isLive = player.isCurrentMediaItemLive,
        isDynamic = player.isCurrentMediaItemDynamic,
        durationMs = player.duration.takeIf { it != C.TIME_UNSET }
    )

    private fun recover(failure: StreamFailure) {
        // The paused prepare in the service's onCreate fails too when the stream is down;
        // only playback someone asked for is retried.
        when (val decision = recovery.onFailure(failure, playbackWanted = player.playWhenReady)) {
            is RecoveryDecision.Reconnect -> handler.postDelayed(reconnect, decision.delayMs)

            is RecoveryDecision.Fail -> {
                Log.e(TAG, "Gave up: ${decision.failure}")
                networkResume.waitForNetwork(decision.failure, playbackWanted = player.playWhenReady)
            }

            RecoveryDecision.Ignore -> Unit
        }
    }

    /** A station is about to play (or Stop was pressed): a fresh budget, and no reconnect or wait. */
    fun reset() {
        handler.removeCallbacks(reconnect)
        recovery.onRecovered()
        networkResume.reset()
    }

    /**
     * The network is back. The player is idle after an error, or ended if the budget's last try
     * was a live stream the server closed; a player already buffering or ready is left alone.
     */
    private fun resumeAfterNetworkReturn() {
        val state = player.playbackState
        if (state == Player.STATE_IDLE || state == Player.STATE_ENDED) rejoin()
    }

    /**
     * Starts the stream again at the live edge, for playback the listener still wants. An ended
     * player ignores `prepare()`, so it is stopped first. The item is set again, as on the phone
     * (`rejoinLiveEdge`), so the player builds a new media source: a re-prepared progressive
     * source keeps the length its last connection had when the server closed it, and the live
     * stream then failed as "stuck playing without ending" a minute past that length.
     */
    private fun rejoin() {
        if (!player.playWhenReady) return
        if (player.playbackState != Player.STATE_IDLE) player.stop()
        val item = player.currentMediaItem
        // true: reset the position (to the live edge).
        if (item != null) player.setMediaItem(item, true) else player.seekToDefaultPosition()
        preparing = true
        player.prepare()
        // A player that was not idle does not report a state change; don't let the flag linger.
        preparing = false
    }

    private companion object {
        const val TAG = "WearPlaybackService"
    }
}
