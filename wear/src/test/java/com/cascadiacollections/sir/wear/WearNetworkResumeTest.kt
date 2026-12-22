package com.cascadiacollections.sir.wear

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.isEqualTo
import assertk.assertions.isFalse
import assertk.assertions.isTrue
import com.cascadiacollections.sir.core.playback.NetworkResume
import com.cascadiacollections.sir.core.playback.NetworkWatch
import com.cascadiacollections.sir.core.playback.ReconnectBudget
import com.cascadiacollections.sir.core.playback.ServiceNetworkResume
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import java.io.IOException
import java.time.Duration
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * The watch's wiring of `:core:playback`'s `NetworkResume` (see `NetworkResumeTest`), driven
 * through [WearPlaybackRecovery] as the player would: errors, state changes and pauses.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class WearNetworkResumeTest {

    /** Stands in for `ConnectivityManager`'s default-network callback. */
    private class FakeNetworkWatch : NetworkWatch {
        var current: Long? = null
        var listener: NetworkWatch.Listener? = null
        var registrations = 0
        val rechecks = mutableListOf<Long>()

        val isRegistered: Boolean get() = listener != null

        override fun validatedDefaultNetwork(): Long? = current

        override fun register(listener: NetworkWatch.Listener) {
            if (this.listener != null) return
            this.listener = listener
            registrations++
            current?.let(listener::onValidated)
        }

        override fun unregister() {
            listener = null
        }

        override fun recheck(network: Long) {
            rechecks += network
        }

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

    private val looper = shadowOf(Looper.getMainLooper())
    private val handler = Handler(Looper.getMainLooper())
    private val watch = FakeNetworkWatch()
    private var otherAudio = false

    private var playWhenReady = false
    private var state = Player.STATE_IDLE
    private var prepares = 0
    private var stops = 0
    private val player = mockk<Player>(relaxed = true)
    private val liveItem = MediaItem.fromUri("http://127.0.0.1:1/live.mp3")

    private val recovery = WearPlaybackRecovery(player, handler) { onResume ->
        ServiceNetworkResume(
            handler = handler,
            watch = watch,
            otherAudioActive = { otherAudio },
            onResume = onResume,
            clock = SystemClock::elapsedRealtime,
            recheckOnGiveUp = true
        )
    }

    init {
        every { player.playWhenReady } answers { playWhenReady }
        every { player.playbackState } answers { state }
        // Like ExoPlayer: prepare() from idle reports buffering before it returns.
        every { player.prepare() } answers {
            prepares++
            if (state == Player.STATE_IDLE) setState(Player.STATE_BUFFERING)
        }
        // Like ExoPlayer: stop() reports idle before it returns, and keeps playWhenReady.
        every { player.stop() } answers {
            stops++
            if (state != Player.STATE_IDLE) setState(Player.STATE_IDLE)
        }
        every { player.currentMediaItem } returns liveItem
        // A live stream: no known duration.
        every { player.currentTimeline } returns mockk<Timeline> { every { isEmpty } returns false }
        every { player.duration } returns C.TIME_UNSET
    }

    @Test
    fun `after the three reconnects it waits, and resumes when the network is back`() {
        listenerPressesPlay()
        dropAndSpendTheBudget()

        assertThat(prepares).isEqualTo(1 + RECONNECTS)
        assertThat(recovery.isWaitingForNetwork).isTrue()
        assertThat(watch.isRegistered).isTrue()

        watch.goOffline()
        advance(30_000L)
        watch.connect(WIFI)

        assertThat(prepares).isEqualTo(2 + RECONNECTS)
        // The item again, so the player builds a new source (at its live edge).
        verify { player.setMediaItem(liveItem, true) }
        assertThat(recovery.isWaitingForNetwork).isFalse()
        assertThat(watch.isRegistered).isFalse()
    }

    @Test
    fun `a dead station gives up without waiting`() {
        listenerPressesPlay()

        fail(httpError(404))

        assertThat(watch.registrations).isEqualTo(0)
        assertThat(recovery.isWaitingForNetwork).isFalse()
    }

    @Test
    fun `the paused prepare at service start never waits`() {
        recovery.onPlaybackStateChanged(Player.STATE_BUFFERING)
        fail(networkError())

        advance(NetworkResume.WINDOW_MS)
        assertThat(watch.registrations).isEqualTo(0)
        assertThat(prepares).isEqualTo(0)
    }

    @Test
    fun `a pause while waiting ends the wait`() {
        listenerPressesPlay()
        dropAndSpendTheBudget()

        pause()
        watch.goOffline()
        watch.connect(WIFI)

        assertThat(watch.isRegistered).isFalse()
        assertThat(prepares).isEqualTo(1 + RECONNECTS)
    }

    @Test
    fun `a pause cancels a reconnect waiting on its backoff`() {
        listenerPressesPlay()
        fail(networkError())

        pause()
        advance(BACKOFF_MS.sum())

        assertThat(prepares).isEqualTo(1)
    }

    @Test
    fun `a new station or Stop unregisters the callback`() {
        listenerPressesPlay()
        dropAndSpendTheBudget()

        recovery.reset()

        assertThat(watch.isRegistered).isFalse()
        assertThat(recovery.isWaitingForNetwork).isFalse()
    }

    @Test
    fun `stops listening when the ten minutes are up`() {
        listenerPressesPlay()
        dropAndSpendTheBudget()

        advance(NetworkResume.WINDOW_MS)
        watch.connect(WIFI)

        assertThat(watch.isRegistered).isFalse()
        assertThat(prepares).isEqualTo(1 + RECONNECTS)
    }

    @Test
    fun `does not resume over another app's audio or a call`() {
        listenerPressesPlay()
        dropAndSpendTheBudget()

        otherAudio = true
        watch.connect(WIFI)

        assertThat(prepares).isEqualTo(1 + RECONNECTS)
        assertThat(watch.isRegistered).isFalse()
    }

    @Test
    fun `the phone's Bluetooth proxy is rechecked, and resumes once the phone is back online`() {
        // The phone loses signal but stays paired: the watch's default network stays up.
        watch.current = BLUETOOTH_PROXY
        listenerPressesPlay()
        dropAndSpendTheBudget()

        assertThat(watch.rechecks).containsExactly(BLUETOOTH_PROXY)
        assertThat(prepares).isEqualTo(1 + RECONNECTS)

        // The recheck fails (no VALIDATED), then a later probe passes when the phone is back.
        watch.loseValidation()
        watch.connect(BLUETOOTH_PROXY)

        assertThat(prepares).isEqualTo(2 + RECONNECTS)
    }

    @Test
    fun `a station that fails on a working network is not retried in a loop`() {
        watch.current = WIFI
        listenerPressesPlay()
        dropAndSpendTheBudget(httpError(502))

        // The recheck passes: the same network, validated, is no reason to try again.
        watch.connect(WIFI)

        assertThat(prepares).isEqualTo(1 + RECONNECTS)
        assertThat(recovery.isWaitingForNetwork).isTrue()
    }

    @Test
    fun `a flapping network is capped until audio plays, and the listener's Retry restores it`() {
        listenerPressesPlay()
        repeat(NetworkResume.MAX_RESUMES + 1) {
            dropAndSpendTheBudget()
            watch.goOffline()
            watch.connect(WIFI)
        }
        // Three resumes, then the fourth give-up does not wait.
        assertThat(watch.registrations).isEqualTo(NetworkResume.MAX_RESUMES)
        assertThat(watch.isRegistered).isFalse()

        // The listener presses Retry: a buffering from idle that is not ours.
        setState(Player.STATE_IDLE)
        player.prepare()
        dropAndSpendTheBudget()
        assertThat(watch.isRegistered).isTrue()
    }

    @Test
    fun `audio playing again restores every resume`() {
        listenerPressesPlay()
        repeat(NetworkResume.MAX_RESUMES) {
            dropAndSpendTheBudget()
            watch.goOffline()
            watch.connect(WIFI)
        }
        setState(Player.STATE_READY)

        dropAndSpendTheBudget()

        assertThat(recovery.isWaitingForNetwork).isTrue()
        assertThat(watch.registrations).isEqualTo(NetworkResume.MAX_RESUMES + 1)
    }

    @Test
    fun `a live stream that ends is rejoined through the reconnect budget`() {
        listenerPressesPlay()
        setState(Player.STATE_READY)

        // The server closes the stream: no error, just the end.
        setState(Player.STATE_ENDED)
        assertThat(prepares).isEqualTo(1)

        advance(BACKOFF_MS.first())

        // An ended player ignores prepare(), so the reconnect stops it first.
        assertThat(stops).isEqualTo(1)
        assertThat(prepares).isEqualTo(2)
        assertThat(state).isEqualTo(Player.STATE_BUFFERING)
        // A new source: the closed connection's length must not carry over to the next one.
        verify { player.setMediaItem(liveItem, true) }
    }

    @Test
    fun `a live stream that ends on every reconnect waits for the network, and rejoins when it is back`() {
        watch.current = WIFI
        listenerPressesPlay()
        endOnEveryTry()

        assertThat(prepares).isEqualTo(1 + RECONNECTS)
        assertThat(state).isEqualTo(Player.STATE_ENDED)
        assertThat(recovery.isWaitingForNetwork).isTrue()

        // The Wi-Fi had gone, and comes back.
        watch.goOffline()
        watch.connect(WIFI)

        assertThat(prepares).isEqualTo(2 + RECONNECTS)
        assertThat(state).isEqualTo(Player.STATE_BUFFERING)
        assertThat(recovery.isWaitingForNetwork).isFalse()
    }

    @Test
    fun `a live stream that keeps ending on a working network is not rejoined in a loop`() {
        watch.current = WIFI
        listenerPressesPlay()
        endOnEveryTry()

        // The recheck passes: the network that saw the stream end is no reason to try again.
        watch.connect(WIFI)
        advance(NetworkResume.WINDOW_MS)

        assertThat(prepares).isEqualTo(1 + RECONNECTS)
        assertThat(state).isEqualTo(Player.STATE_ENDED)
        assertThat(watch.isRegistered).isFalse()
    }

    @Test
    fun `a station that hangs up right after every rejoin gives up after one budget`() {
        watch.current = WIFI
        listenerPressesPlay()

        // Every connection plays a few seconds, then the server closes it.
        setState(Player.STATE_READY)
        advance(3_000L)
        setState(Player.STATE_ENDED)
        BACKOFF_MS.forEach { delayMs ->
            advance(delayMs)
            setState(Player.STATE_READY)
            advance(3_000L)
            setState(Player.STATE_ENDED)
        }

        assertThat(prepares).isEqualTo(1 + RECONNECTS)
        assertThat(recovery.isWaitingForNetwork).isTrue()

        // The network never went: no rejoin.
        watch.connect(WIFI)
        advance(NetworkResume.WINDOW_MS)
        assertThat(prepares).isEqualTo(1 + RECONNECTS)
    }

    @Test
    fun `a live stream that ends after playing a while is rejoined every time`() {
        listenerPressesPlay()

        repeat(RECONNECTS + 2) {
            setState(Player.STATE_READY)
            advance(ReconnectBudget.STABLE_PLAYBACK_MS)
            setState(Player.STATE_ENDED)
            advance(BACKOFF_MS.first())
        }

        assertThat(prepares).isEqualTo(1 + RECONNECTS + 2)
        assertThat(watch.registrations).isEqualTo(0)
    }

    @Test
    fun `a finished broadcast stops at its start instead of being rejoined`() {
        every { player.duration } returns 300_000L
        listenerPressesPlay()
        setState(Player.STATE_READY)

        setState(Player.STATE_ENDED)
        advance(BACKOFF_MS.sum())

        verify { player.pause() }
        verify { player.seekToDefaultPosition() }
        assertThat(prepares).isEqualTo(1)
        assertThat(watch.registrations).isEqualTo(0)
    }

    @Test
    fun `an end nobody is listening to is left alone`() {
        setState(Player.STATE_ENDED)
        advance(BACKOFF_MS.sum())

        assertThat(prepares).isEqualTo(0)
        assertThat(stops).isEqualTo(0)
    }

    @Test
    fun `plain play from idle rejoins live stream`() {
        // Player is idle after Stop or an offline cold-start failure; a plain play() from
        // Bluetooth, the media notification, or a controller flips playWhenReady without
        // calling prepare() itself.
        playWhenReady = true
        recovery.onPlayWhenReadyChanged(true, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)

        assertThat(prepares).isEqualTo(1)
        assertThat(state).isEqualTo(Player.STATE_BUFFERING)
        verify { player.setMediaItem(liveItem, true) }
    }

    @Test
    fun `plain play from ended stops and rejoins live stream`() {
        setState(Player.STATE_ENDED)
        playWhenReady = true
        recovery.onPlayWhenReadyChanged(true, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)

        assertThat(stops).isEqualTo(1)
        assertThat(prepares).isEqualTo(1)
        assertThat(state).isEqualTo(Player.STATE_BUFFERING)
        verify { player.setMediaItem(liveItem, true) }
    }

    private fun listenerPressesPlay() {
        playWhenReady = true
        recovery.onPlayWhenReadyChanged(true, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
        if (state == Player.STATE_IDLE) player.prepare()
    }

    private fun pause() {
        playWhenReady = false
        recovery.onPlayWhenReadyChanged(false, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
    }

    /** One drop: the first failure and every reconnect fail, until the budget gives up. */
    private fun dropAndSpendTheBudget(error: PlaybackException = networkError()) {
        fail(error)
        BACKOFF_MS.forEach { delayMs ->
            advance(delayMs)
            fail(error)
        }
    }

    /** The server closes a live stream on the first try and on every reconnect. */
    private fun endOnEveryTry() {
        setState(Player.STATE_ENDED)
        BACKOFF_MS.forEach { delayMs ->
            advance(delayMs)
            setState(Player.STATE_ENDED)
        }
    }

    private fun fail(error: PlaybackException) {
        state = Player.STATE_IDLE
        recovery.onPlayerError(error)
    }

    private fun setState(newState: Int) {
        state = newState
        recovery.onPlaybackStateChanged(newState)
    }

    private fun advance(ms: Long) {
        looper.idleFor(Duration.ofMillis(ms))
    }

    private fun networkError() = PlaybackException(
        "Connection failed",
        IOException("offline"),
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED
    )

    private fun httpError(code: Int) = PlaybackException(
        "Source error",
        HttpDataSource.InvalidResponseCodeException(
            code,
            null,
            null,
            emptyMap(),
            DataSpec.Builder().setUri("https://example.com/stream").build(),
            ByteArray(0)
        ),
        PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS
    )

    private companion object {
        val BACKOFF_MS = listOf(2_000L, 4_000L, 8_000L)
        const val RECONNECTS = 3
        const val WIFI = 100L
        const val BLUETOOTH_PROXY = 102L
    }
}
