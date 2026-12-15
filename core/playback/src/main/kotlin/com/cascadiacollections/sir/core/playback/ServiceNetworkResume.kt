package com.cascadiacollections.sir.core.playback

import android.content.Context
import android.media.AudioManager
import android.os.Handler
import android.os.SystemClock
import android.util.Log

/**
 * [NetworkResume] wired into a playback service, shared by the phone's `RadioPlaybackService`
 * and the watch's `WearPlaybackService`: the default-network watch, the "is something else
 * playing" check, and the expiry check posted on the service's [handler].
 *
 * Everything runs on [handler]'s thread. [onResume] runs when a new validated network appears
 * while waiting, with the watch already unregistered and the expiry check cancelled; the
 * caller re-prepares if the listener still wants the stream.
 */
class ServiceNetworkResume(
    private val handler: Handler,
    watch: NetworkWatch,
    otherAudioActive: () -> Boolean,
    onResume: () -> Unit,
    clock: () -> Long = SystemClock::elapsedRealtime,
    recheckOnGiveUp: Boolean = false,
    private val logTag: String = TAG
) {
    private val expiry = Runnable { onExpiry() }

    private val policy = NetworkResume(
        clock = clock,
        watch = watch,
        otherAudioActive = otherAudioActive,
        onResume = {
            cancelExpiry()
            Log.i(logTag, "Network is back: resuming")
            onResume()
        },
        recheckOnGiveUp = recheckOnGiveUp
    )

    /** Whether the network is being watched for a resume. */
    val isWaiting: Boolean get() = policy.isWaiting

    /**
     * The reconnect budget gave up on [failure]. Waits for the network if the failure could be
     * the connection and [playbackWanted]; see [NetworkResume.onGaveUp]. Returns whether it
     * is waiting.
     */
    fun waitForNetwork(failure: StreamFailure, playbackWanted: Boolean): Boolean {
        cancelExpiry()
        val windowMs = policy.onGaveUp(failure, playbackWanted) ?: return false
        Log.i(logTag, "Waiting up to ${windowMs / MS_PER_MINUTE} minutes for the network")
        handler.postDelayed(expiry, windowMs)
        return true
    }

    /**
     * Stops waiting and restores every resume: a pause, Stop, the listener's Retry, a new
     * station, audio playing again, or the service going away. See [NetworkResume.reset].
     */
    fun reset() {
        cancelExpiry()
        policy.reset()
    }

    private fun onExpiry() {
        if (!policy.isWaiting) return
        // Handler delays stop in deep sleep, so the check can come early; it says how long is left.
        val remainingMs = policy.onExpiryCheck()
        if (remainingMs != null) {
            handler.postDelayed(expiry, remainingMs)
        } else {
            Log.i(logTag, "Stopped waiting for the network")
        }
    }

    private fun cancelExpiry() {
        handler.removeCallbacks(expiry)
    }

    companion object {
        private const val TAG = "NetworkResume"
        private const val MS_PER_MINUTE = 60_000L

        /** The service's wiring: [DefaultNetworkWatch] on [handler] and [AudioManager.isOtherAudioActive]. */
        fun create(
            context: Context,
            handler: Handler,
            onResume: () -> Unit,
            recheckOnGiveUp: Boolean = false,
            logTag: String = TAG
        ): ServiceNetworkResume {
            val audioManager = context.getSystemService(AudioManager::class.java)
            return ServiceNetworkResume(
                handler = handler,
                watch = DefaultNetworkWatch(context, handler),
                otherAudioActive = { audioManager?.isOtherAudioActive() == true },
                onResume = onResume,
                recheckOnGiveUp = recheckOnGiveUp,
                logTag = logTag
            )
        }
    }
}

/**
 * Whether starting our stream now would talk over something: another app playing media, or a
 * call. Our own player is idle while it waits for the network, so any music playing is someone
 * else's, and ExoPlayer would take audio focus from it the moment it started.
 */
fun AudioManager.isOtherAudioActive(): Boolean = mode != AudioManager.MODE_NORMAL || isMusicActive
