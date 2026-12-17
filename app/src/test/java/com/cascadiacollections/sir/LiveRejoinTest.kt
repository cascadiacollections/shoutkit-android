package com.cascadiacollections.sir

import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import assertk.assertThat
import assertk.assertions.isFalse
import assertk.assertions.isTrue
import io.mockk.every
import io.mockk.verify
import io.mockk.verifyOrder
import org.junit.Test

/**
 * How `RadioPlaybackService` gets back onto a stream after a reconnect's backoff or when the
 * network returns ([needsRejoin], [rejoinLiveEdge]).
 */
class LiveRejoinTest {

    private val item = MediaItem.Builder().setMediaId("http://127.0.0.1:1/live.mp3").build()

    private fun player(playWhenReady: Boolean, playbackState: Int): Player =
        PlayerTestHelper.createMockPlayer(playWhenReady = playWhenReady, playbackState = playbackState).also {
            every { it.currentMediaItem } returns item
        }

    @Test
    fun `a live stream the server closed on the budget's last try is rejoined when the network is back`() {
        // The budget gave up on an ended live stream: ended, not idle, and still wanted.
        val player = player(playWhenReady = true, playbackState = Player.STATE_ENDED)

        assertThat(player.needsRejoin).isTrue()
        player.rejoinLiveEdge()

        // prepare() alone is ignored by an ended player.
        verifyOrder {
            player.stop()
            player.setMediaItem(item, true)
            player.prepare()
        }
    }

    @Test
    fun `a failed stream is rejoined without a stop`() {
        val player = player(playWhenReady = true, playbackState = Player.STATE_IDLE)

        assertThat(player.needsRejoin).isTrue()
        player.rejoinLiveEdge()

        verify(exactly = 0) { player.stop() }
        verifyOrder {
            player.setMediaItem(item, true)
            player.prepare()
        }
    }

    @Test
    fun `a stream already on its way back, or paused, is left alone`() {
        listOf(Player.STATE_BUFFERING, Player.STATE_READY).forEach { state ->
            val player = PlayerTestHelper.createMockPlayer(playWhenReady = true, playbackState = state)
            assertThat(player.needsRejoin, name = "state $state").isFalse()
        }
        listOf(Player.STATE_IDLE, Player.STATE_ENDED).forEach { state ->
            val player = PlayerTestHelper.createMockPlayer(playWhenReady = false, playbackState = state)
            assertThat(player.needsRejoin, name = "paused, state $state").isFalse()
        }
    }

    @Test
    fun `a stalled stream still buffering is stopped before it is rejoined`() {
        val player = player(playWhenReady = true, playbackState = Player.STATE_BUFFERING)
        every { player.stop() } answers { every { player.playbackState } returns Player.STATE_IDLE }

        player.rejoinLiveEdge()

        verifyOrder {
            player.stop()
            player.setMediaItem(item, true)
            player.prepare()
        }
    }

    @Test
    fun `with no item there is nothing to rebuild, so it rejoins the default position`() {
        val player = PlayerTestHelper.createMockPlayer(playWhenReady = true, playbackState = Player.STATE_IDLE)
        every { player.currentMediaItem } returns null

        player.rejoinLiveEdge()

        verify(exactly = 0) { player.setMediaItem(any(), any<Boolean>()) }
        verifyOrder {
            player.seekToDefaultPosition()
            player.prepare()
        }
    }
}
