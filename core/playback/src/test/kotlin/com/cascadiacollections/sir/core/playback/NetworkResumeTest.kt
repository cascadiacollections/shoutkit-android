package com.cascadiacollections.sir.core.playback

import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import assertk.assertions.isFalse
import assertk.assertions.isNull
import assertk.assertions.isTrue
import org.junit.Test

class NetworkResumeTest {

    /** Stands in for `ConnectivityManager`'s default-network callback. */
    private class FakeNetworkWatch : NetworkWatch {
        var current: Long? = null
        var listener: NetworkWatch.Listener? = null
        var registrations = 0
        var unregistrations = 0
        val rechecks = mutableListOf<Long>()

        val isRegistered: Boolean get() = listener != null

        override fun validatedDefaultNetwork(): Long? = current

        override fun register(listener: NetworkWatch.Listener) {
            if (this.listener != null) return
            this.listener = listener
            registrations++
            // Like the platform: a callback first hears about the network that is up now.
            current?.let(listener::onValidated)
        }

        override fun unregister() {
            if (listener == null) return
            listener = null
            unregistrations++
        }

        override fun recheck(network: Long) {
            rechecks += network
        }

        /** The network stays connected but fails a probe: the platform drops VALIDATED. */
        fun loseValidation() {
            current?.let { listener?.onLost(it) }
        }

        fun goOffline() {
            current?.let { listener?.onLost(it) }
            current = null
        }

        fun connect(network: Long) {
            current = network
            listener?.onValidated(network)
        }
    }

    private var now = 0L
    private var otherAudio = false
    private var resumed = 0
    private val watch = FakeNetworkWatch()
    private val resume = NetworkResume(
        clock = { now },
        watch = watch,
        otherAudioActive = { otherAudio },
        onResume = { resumed++ }
    )

    @Test
    fun `resumes when the network comes back after a drop`() {
        val expiryDelay = resume.onGaveUp(StreamFailure.NoNetwork, playbackWanted = true)

        assertThat(expiryDelay).isEqualTo(NetworkResume.WINDOW_MS)
        assertThat(watch.isRegistered).isTrue()
        assertThat(resumed).isEqualTo(0)

        now += 30_000L
        watch.connect(WIFI)

        assertThat(resumed).isEqualTo(1)
        assertThat(resume.isWaiting).isFalse()
        assertThat(watch.isRegistered).isFalse()
    }

    @Test
    fun `a stall or a transient failure waits too, a dead station does not`() {
        listOf(StreamFailure.Transient, StreamFailure.Stalled).forEach { failure ->
            assertThat(resume.onGaveUp(failure, playbackWanted = true)).isEqualTo(NetworkResume.WINDOW_MS)
            resume.reset()
        }
        listOf(StreamFailure.StationUnavailable(404), StreamFailure.Unplayable).forEach { failure ->
            assertThat(resume.onGaveUp(failure, playbackWanted = true)).isNull()
            assertThat(watch.isRegistered).isFalse()
        }
    }

    @Test
    fun `does not resume after the listener paused`() {
        // A pause before the drop: the failure arrives with playback not wanted.
        assertThat(resume.onGaveUp(StreamFailure.NoNetwork, playbackWanted = false)).isNull()
        watch.connect(WIFI)
        assertThat(resumed).isEqualTo(0)
        assertThat(watch.registrations).isEqualTo(0)

        // A pause while waiting: the service resets.
        resume.onGaveUp(StreamFailure.NoNetwork, playbackWanted = true)
        watch.goOffline()
        resume.reset()
        watch.connect(CELLULAR)

        assertThat(resumed).isEqualTo(0)
        assertThat(watch.isRegistered).isFalse()
    }

    @Test
    fun `does not resume once the window has passed`() {
        resume.onGaveUp(StreamFailure.NoNetwork, playbackWanted = true)

        now += NetworkResume.WINDOW_MS
        watch.connect(WIFI)

        assertThat(resumed).isEqualTo(0)
        assertThat(watch.isRegistered).isFalse()
    }

    @Test
    fun `the expiry check unregisters, and reschedules if it fires early`() {
        resume.onGaveUp(StreamFailure.NoNetwork, playbackWanted = true)

        now += 60_000L
        assertThat(resume.onExpiryCheck()).isEqualTo(NetworkResume.WINDOW_MS - 60_000L)
        assertThat(watch.isRegistered).isTrue()

        now = NetworkResume.WINDOW_MS
        assertThat(resume.onExpiryCheck()).isNull()
        assertThat(watch.isRegistered).isFalse()
        assertThat(watch.unregistrations).isEqualTo(1)
    }

    @Test
    fun `registers only while waiting and unregisters on every way out`() {
        assertThat(watch.registrations).isEqualTo(0)

        resume.onGaveUp(StreamFailure.NoNetwork, playbackWanted = true)
        resume.reset()
        resume.onGaveUp(StreamFailure.NoNetwork, playbackWanted = true)
        watch.connect(WIFI) // resumes
        resume.onGaveUp(StreamFailure.NoNetwork, playbackWanted = true)
        resume.onGaveUp(StreamFailure.StationUnavailable(404), playbackWanted = true)

        assertThat(watch.registrations).isEqualTo(3)
        assertThat(watch.unregistrations).isEqualTo(3)
        assertThat(watch.isRegistered).isFalse()

        // Nothing to undo: resetting again is a no-op.
        resume.reset()
        assertThat(watch.unregistrations).isEqualTo(3)
    }

    @Test
    fun `does not resume over another app that is playing`() {
        resume.onGaveUp(StreamFailure.NoNetwork, playbackWanted = true)

        otherAudio = true
        watch.connect(WIFI)

        assertThat(resumed).isEqualTo(0)
        assertThat(resume.isWaiting).isFalse()
        assertThat(watch.isRegistered).isFalse()
    }

    @Test
    fun `a station that fails on a working network is not retried in a loop`() {
        // Online the whole time, the station answering 502: the callback's first report is
        // the network that was up when playback gave up, which is no reason to try again.
        watch.current = WIFI
        resume.onGaveUp(StreamFailure.Transient, playbackWanted = true)

        assertThat(resumed).isEqualTo(0)
        assertThat(resume.isWaiting).isTrue()

        // A handover to another network is worth a try, though.
        watch.connect(CELLULAR)
        assertThat(resumed).isEqualTo(1)
    }

    @Test
    fun `a live stream that ended waits for a network that dropped`() {
        // The server closed the stream on the budget's last try, and the Wi-Fi went with it.
        watch.current = WIFI
        assertThat(resume.onGaveUp(FinishedBroadcastPolicy.LIVE_END_FAILURE, playbackWanted = true))
            .isEqualTo(NetworkResume.WINDOW_MS)

        watch.goOffline()
        watch.connect(WIFI)

        assertThat(resumed).isEqualTo(1)
    }

    @Test
    fun `a live stream that ended on a healthy network is not rejoined in a loop`() {
        // The station keeps hanging up while the network stays up.
        watch.current = WIFI
        resume.onGaveUp(FinishedBroadcastPolicy.LIVE_END_FAILURE, playbackWanted = true)
        now += NetworkResume.WINDOW_MS / 2
        watch.connect(WIFI)

        assertThat(resumed).isEqualTo(0)
        assertThat(resume.isWaiting).isTrue()
        assertThat(watch.registrations).isEqualTo(1)
    }

    @Test
    fun `the same network counts once it was lost and came back`() {
        watch.current = WIFI
        resume.onGaveUp(StreamFailure.NoNetwork, playbackWanted = true)

        watch.goOffline()
        assertThat(resumed).isEqualTo(0)
        watch.connect(WIFI)

        assertThat(resumed).isEqualTo(1)
    }

    @Test
    fun `staying offline costs nothing until the window ends`() {
        resume.onGaveUp(StreamFailure.NoNetwork, playbackWanted = true)

        repeat(10) {
            now += 60_000L
            watch.goOffline()
        }

        assertThat(resumed).isEqualTo(0)
        assertThat(watch.registrations).isEqualTo(1)
        assertThat(resume.onExpiryCheck()).isNull()
        assertThat(watch.isRegistered).isFalse()
    }

    @Test
    fun `a flapping network gets a bounded number of resumes until audio plays`() {
        repeat(NetworkResume.MAX_RESUMES + 2) {
            resume.onGaveUp(StreamFailure.NoNetwork, playbackWanted = true)
            watch.goOffline()
            watch.connect(WIFI)
        }
        assertThat(resumed).isEqualTo(NetworkResume.MAX_RESUMES)
        assertThat(watch.isRegistered).isFalse()

        // Audio played (or the listener pressed Retry): the next drop is resumed again.
        resume.reset()
        resume.onGaveUp(StreamFailure.NoNetwork, playbackWanted = true)
        watch.goOffline()
        watch.connect(WIFI)
        assertThat(resumed).isEqualTo(NetworkResume.MAX_RESUMES + 1)
    }

    @Test
    fun `asks for no recheck unless told to`() {
        watch.current = WIFI
        resume.onGaveUp(StreamFailure.NoNetwork, playbackWanted = true)

        assertThat(watch.rechecks).isEmpty()
    }

    @Test
    fun `a proxied network that stays up is rechecked, and resumes once it validates again`() {
        // The watch: its network is the phone's Bluetooth proxy, which stays connected while
        // the phone has no signal. The recheck makes the platform probe it; the probe fails
        // (no VALIDATED), and the next passing probe brings it back as validated.
        val watchResume = NetworkResume(
            clock = { now },
            watch = watch,
            otherAudioActive = { otherAudio },
            onResume = { resumed++ },
            recheckOnGiveUp = true
        )
        watch.current = BLUETOOTH_PROXY

        watchResume.onGaveUp(StreamFailure.NoNetwork, playbackWanted = true)
        assertThat(watch.rechecks).containsExactly(BLUETOOTH_PROXY)
        assertThat(resumed).isEqualTo(0)

        watch.loseValidation()
        watch.connect(BLUETOOTH_PROXY)

        assertThat(resumed).isEqualTo(1)
        assertThat(watch.isRegistered).isFalse()
    }

    @Test
    fun `a recheck that passes leaves a station that is down alone`() {
        val watchResume = NetworkResume(
            clock = { now },
            watch = watch,
            otherAudioActive = { otherAudio },
            onResume = { resumed++ },
            recheckOnGiveUp = true
        )
        watch.current = BLUETOOTH_PROXY

        watchResume.onGaveUp(StreamFailure.Transient, playbackWanted = true)
        // The probe passes: the platform reports the same validated network again.
        watch.connect(BLUETOOTH_PROXY)

        assertThat(resumed).isEqualTo(0)
        assertThat(watchResume.isWaiting).isTrue()
    }

    @Test
    fun `nothing to recheck while offline, and nothing for a dead station`() {
        val watchResume = NetworkResume(
            clock = { now },
            watch = watch,
            otherAudioActive = { otherAudio },
            onResume = { resumed++ },
            recheckOnGiveUp = true
        )

        watchResume.onGaveUp(StreamFailure.NoNetwork, playbackWanted = true)
        watchResume.reset()
        watch.current = BLUETOOTH_PROXY
        watchResume.onGaveUp(StreamFailure.StationUnavailable(404), playbackWanted = true)

        assertThat(watch.rechecks).isEmpty()
    }

    private companion object {
        const val BLUETOOTH_PROXY = 102L
        const val WIFI = 100L
        const val CELLULAR = 101L
    }
}
