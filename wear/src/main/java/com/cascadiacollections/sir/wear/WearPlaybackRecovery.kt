package com.cascadiacollections.sir.wear

import android.os.Handler
import android.util.Log
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import com.cascadiacollections.sir.core.playback.RecoveryDecision
import com.cascadiacollections.sir.core.playback.ServiceNetworkResume
import com.cascadiacollections.sir.core.playback.StreamRecovery

/**
 * Everything the watch does about a stream that drops, as a [Player.Listener] on the service's
 * player. The same policy as the phone's `RadioPlaybackService`, from `:core:playback`:
 * - [StreamRecovery]'s budget: 3 reconnects at 2 s, 4 s and 8 s, for retryable failures of
 *   playback someone asked for;
 * - then [ServiceNetworkResume]: up to ten minutes waiting on the default network, resuming
 *   once a new validated network appears.
 *
 * A pause (the listener's, a permanent audio focus loss, headphones disconnecting), a new
 * station, Stop, the listener's own Retry and audio playing again all end the wait.
 *
 * [networkResume] builds the wait around this class's resume; the service passes
 * [ServiceNetworkResume.create], tests a fake network and clock.
 */
internal class WearPlaybackRecovery(
    private val player: Player,
    private val handler: Handler,
    networkResume: (onResume: () -> Unit) -> ServiceNetworkResume
) : Player.Listener {

    private val recovery = StreamRecovery()
    private val networkResume = networkResume(::resumeAfterNetworkReturn)
    private val reconnect = Runnable { prepareOurselves() }

    // Set while a prepare of ours (a reconnect or a resume) puts the player into buffering.
    // Any other buffering from idle is the listener pressing play: a Retry.
    private var preparing = false

    /** Whether the network is being watched for a resume. */
    val isWaitingForNetwork: Boolean get() = networkResume.isWaiting

    override fun onPlaybackStateChanged(playbackState: Int) {
        when (playbackState) {
            Player.STATE_READY -> {
                recovery.onRecovered()
                networkResume.reset()
            }

            Player.STATE_BUFFERING -> if (!preparing) {
                // The listener retrying a failure we had given up on: the wait is over, and
                // every resume is available again.
                handler.removeCallbacks(reconnect)
                networkResume.reset()
            }

            else -> Unit
        }
        preparing = false
    }

    override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
        if (playWhenReady) return
        // A paused stream never reconnects or resumes by itself.
        handler.removeCallbacks(reconnect)
        networkResume.reset()
    }

    override fun onPlayerError(error: PlaybackException) {
        val failure = error.toWearStreamFailure()
        Log.e(TAG, "Player error (attempt ${recovery.attemptLabel}, $failure)", error)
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

    private fun resumeAfterNetworkReturn() {
        if (player.playbackState != Player.STATE_IDLE) return
        player.seekToDefaultPosition()
        prepareOurselves()
    }

    private fun prepareOurselves() {
        if (!player.playWhenReady) return
        preparing = true
        player.prepare()
        // A player that was not idle does not report a state change; don't let the flag linger.
        preparing = false
    }

    private companion object {
        const val TAG = "WearPlaybackService"
    }
}
