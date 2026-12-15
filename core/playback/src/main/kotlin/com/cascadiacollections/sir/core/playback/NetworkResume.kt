package com.cascadiacollections.sir.core.playback

/**
 * The device's default network, reduced to what [NetworkResume] needs: an opaque handle per
 * network, and a callback that is registered only while someone is waiting on it.
 *
 * [DefaultNetworkWatch] implements it with `ConnectivityManager.registerDefaultNetworkCallback`;
 * tests use a fake, so the policy is exercised without a device.
 */
interface NetworkWatch {

    /** Hears about the default network while registered. Called on the main thread. */
    interface Listener {
        /** [network] is the default network and has validated internet access. */
        fun onValidated(network: Long)

        /** [network] went away, or stopped being validated. */
        fun onLost(network: Long)
    }

    /** The current default network if it has validated internet access, else null. */
    fun validatedDefaultNetwork(): Long?

    /** Starts listening. A second call while registered is ignored. */
    fun register(listener: Listener)

    /** Stops listening. Safe to call when not registered. */
    fun unregister()

    /**
     * Tells the system that [network] failed us, so it tests the network again. If that test
     * fails, the network stops being validated ([Listener.onLost]) and validates again
     * ([Listener.onValidated]) once internet access is back.
     */
    fun recheck(network: Long) = Unit
}

/**
 * Resumes a stream that gave up because the connection dropped, once the network is back.
 *
 * [StreamRecovery] spends three reconnects (2 s, 4 s, 8 s) and then shows the failure with
 * Retry. That budget is right for a blip, but a tunnel, an elevator or a Wi-Fi handover can
 * outlast it, and the listener then had to tap Retry by hand. Now, after the budget is spent
 * on a failure that could be the connection ([StreamFailure.NoNetwork],
 * [StreamFailure.Transient], [StreamFailure.Stalled]), this waits on the default network and
 * starts the stream again, with a fresh budget, when a validated network appears.
 *
 * It only waits:
 * - for playback the listener still wants. A pause, a cancel, Stop or the sleep timer all end
 *   in a pause, and the caller calls [reset] then.
 * - for [windowMs] after giving up. Audio starting by itself much later would surprise.
 * - for a network that is *new*: a different one from the network that was up when it gave up,
 *   or one that comes back after being lost. If the network was fine and the station failed
 *   anyway (a 502 all day), the network callback's first report is that same network, and
 *   nothing happens. So a station that is down never turns into a retry loop.
 * - for [maxResumes] resumes in a row that don't reach audio. A network that keeps flapping
 *   costs at most that many budgets; the listener's own Retry starts the count again.
 *
 * It does not resume over another app: if something else is playing when the network comes
 * back (or a call is in progress), it stops waiting and leaves Retry on screen.
 *
 * The [watch] is registered only while waiting and unregistered on every way out, so nothing
 * listens while playback is healthy, paused or stopped. The caller schedules its own expiry
 * check from [onGaveUp]'s delay (like [PausedRelease]) and calls [onExpiryCheck] when it fires.
 * [onResume] runs at most once per give-up, after the watch is unregistered.
 *
 * [clock] is monotonic milliseconds (`elapsedRealtime` in the service).
 *
 * With [recheckOnGiveUp], giving up also asks the system to [NetworkWatch.recheck] the network
 * that was up. The watch needs it: its default network is usually the phone's Bluetooth
 * proxy, which stays connected and validated while the phone itself has no signal, so without
 * a recheck that network would never be "new" when the phone's signal returns.
 */
class NetworkResume(
    private val clock: () -> Long,
    private val watch: NetworkWatch,
    private val otherAudioActive: () -> Boolean,
    private val onResume: () -> Unit,
    private val windowMs: Long = WINDOW_MS,
    private val maxResumes: Int = MAX_RESUMES,
    private val recheckOnGiveUp: Boolean = false
) {
    init {
        require(windowMs > 0) { "windowMs must be positive" }
        require(maxResumes > 0) { "maxResumes must be positive" }
    }

    private var gaveUpAtMs: Long? = null

    // The validated network that was up when playback gave up; it seeing the stream fail is
    // why it isn't a reason to try again. Cleared when it is lost, so its return counts.
    private var baseline: Long? = null

    // Resumes since audio last played or the listener last pressed play; see reset.
    private var resumes = 0

    /** Whether the network is being watched for a resume. */
    val isWaiting: Boolean get() = gaveUpAtMs != null

    private val listener = object : NetworkWatch.Listener {
        override fun onValidated(network: Long) = onNetworkValidated(network)

        override fun onLost(network: Long) {
            if (network == baseline) baseline = null
        }
    }

    /**
     * Playback gave up on [failure]. Starts waiting for the network if [playbackWanted] and
     * the failure could be the connection, and returns how long until the caller should call
     * [onExpiryCheck]; null when not waiting.
     */
    fun onGaveUp(failure: StreamFailure, playbackWanted: Boolean): Long? {
        if (!playbackWanted || !failure.mayBeTheConnection || resumes >= maxResumes) {
            stopWaiting()
            return null
        }
        gaveUpAtMs = clock()
        baseline = watch.validatedDefaultNetwork()
        watch.register(listener)
        if (recheckOnGiveUp) baseline?.let(watch::recheck)
        return windowMs
    }

    /**
     * The caller's expiry check fired. Stops waiting once the window has passed, otherwise
     * returns the time left (handler delays don't advance in deep sleep, so it can fire early).
     */
    fun onExpiryCheck(): Long? {
        val remaining = remainingMs()
        if (remaining != null && remaining <= 0) stopWaiting()
        return remaining?.takeIf { it > 0 }
    }

    /**
     * Nothing to wait for any more: the listener paused, stopped or pressed Retry, a new
     * station started, audio is playing again, or the service is going away. The next give-up
     * starts with every resume available.
     */
    fun reset() {
        stopWaiting()
        resumes = 0
    }

    private fun stopWaiting() {
        if (gaveUpAtMs == null) return
        gaveUpAtMs = null
        baseline = null
        watch.unregister()
    }

    private fun onNetworkValidated(network: Long) {
        val remaining = remainingMs() ?: return
        when {
            remaining <= 0 -> stopWaiting()

            network == baseline -> Unit

            otherAudioActive() -> stopWaiting()

            else -> {
                stopWaiting()
                resumes++
                onResume()
            }
        }
    }

    private fun remainingMs(): Long? = gaveUpAtMs?.let { windowMs - (clock() - it) }

    companion object {
        /**
         * Ten minutes, the same as [PausedRelease]'s: a dead zone on a commute (a tunnel, an
         * elevator, a stretch between subway stations, a Wi-Fi handover) is seconds to a few
         * minutes. Past ten minutes the listener has likely put the phone away or moved on,
         * and the stream would have been released by now had they paused it themselves.
         */
        const val WINDOW_MS: Long = 10 * 60 * 1_000L

        /** Resumes in a row that never reach audio before giving up until the next play. */
        const val MAX_RESUMES: Int = 3

        private val StreamFailure.mayBeTheConnection: Boolean
            get() = this == StreamFailure.NoNetwork || this == StreamFailure.Transient || this == StreamFailure.Stalled
    }
}
