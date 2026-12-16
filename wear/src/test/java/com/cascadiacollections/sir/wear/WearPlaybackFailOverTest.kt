package com.cascadiacollections.sir.wear

import android.os.Handler
import android.os.Looper
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import assertk.assertThat
import assertk.assertions.isEqualTo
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
 * [WearPlaybackRecovery] lets the service try a station playlist's next entry before it spends
 * the reconnect budget, as the phone does.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class WearPlaybackFailOverTest {

    private val looper = shadowOf(Looper.getMainLooper())
    private val handler = Handler(Looper.getMainLooper())
    private val player = mockk<Player>(relaxed = true)
    private var playWhenReady = true
    private var entriesLeft = 2
    private var failOvers = 0

    private val recovery = WearPlaybackRecovery(
        player,
        handler,
        failOver = {
            failOvers++
            (entriesLeft > 0).also { if (it) entriesLeft-- }
        }
    ) { _ -> mockk<ServiceNetworkResume>(relaxed = true) }

    init {
        every { player.playWhenReady } answers { playWhenReady }
        every { player.playbackState } returns Player.STATE_IDLE
    }

    @Test
    fun `failures go to the next entry first, then to the reconnect budget`() {
        recovery.onPlayerError(networkError())
        recovery.onPlayerError(networkError())
        looper.idleFor(Duration.ofSeconds(FIRST_BACKOFF_SECONDS))
        // Both handled by the next entry: no reconnect was scheduled.
        verify(exactly = 0) { player.prepare() }

        recovery.onPlayerError(networkError())
        looper.idleFor(Duration.ofSeconds(FIRST_BACKOFF_SECONDS))
        // The list ran out, so the budget's first reconnect ran.
        verify(exactly = 1) { player.prepare() }
        assertThat(failOvers).isEqualTo(3)
    }

    @Test
    fun `a failure nobody is listening to is not failed over`() {
        playWhenReady = false
        recovery.onPlayerError(networkError())
        assertThat(failOvers).isEqualTo(0)
    }

    private fun networkError() = PlaybackException(
        "Connection failed",
        IOException("offline"),
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED
    )

    private companion object {
        const val FIRST_BACKOFF_SECONDS = 3L
    }
}
