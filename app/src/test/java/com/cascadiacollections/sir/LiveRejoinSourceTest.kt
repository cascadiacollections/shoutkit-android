package com.cascadiacollections.sir

import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.decoder.DecoderInputBuffer
import androidx.media3.exoplayer.BaseRenderer
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.FormatHolder
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.RendererCapabilities
import androidx.media3.exoplayer.RenderersFactory
import androidx.test.core.app.ApplicationProvider
import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isTrue
import java.io.Closeable
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.time.Duration
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * [rejoinLiveEdge] on a real ExoPlayer, against a local live MP3 stream (no Content-Length).
 *
 * When the server closes such a stream, Media3 learns its length from what was loaded, and its
 * `ProgressiveMediaSource` keeps that length for every later prepare whose connection reports
 * none. On the Pixel, a station rejoined after a server-side close was then a finite item, and a
 * minute after playback passed that length the player failed it as "stuck playing without
 * ending", over and over, every few minutes.
 */
@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LiveRejoinSourceTest {

    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()
    private var player: ExoPlayer? = null

    @After
    fun tearDown() {
        player?.release()
        idleMain()
    }

    @Test
    fun `a live stream rejoined after the server closed it has no length`() = LiveMp3Server().use { server ->
        val player = newPlayer()
        player.setMediaItem(MediaItem.fromUri(server.url))
        player.prepare()

        // The first connection is closed by the server: the item now has that connection's length.
        awaitTrue("the closed connection gave the item a length") { player.duration != C.TIME_UNSET }

        player.rejoinLiveEdge()
        awaitTrue("the rejoin opened a second connection") { server.connections == 2 }
        awaitTrue("the second connection is streaming") { server.bytesSentOnLast.get() > 0 }
        advance(steps = 50)

        // The second connection is still open: a live stream again, with no end in sight.
        assertThat(player.duration, "duration after the rejoin").isEqualTo(C.TIME_UNSET)
        assertThat(player.isCurrentMediaItemLive, "live after the rejoin").isTrue()
    }

    private fun newPlayer(): ExoPlayer {
        val factory = RenderersFactory { _, _, _, _, _ -> arrayOf<Renderer>(DiscardingAudioRenderer()) }
        return ExoPlayer.Builder(context, factory).build().also { player = it }
    }

    private fun idleMain() = shadowOf(Looper.getMainLooper()).idle()

    private fun advance(steps: Int) = repeat(steps) {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(CLOCK_STEP_MS))
        Thread.sleep(AWAIT_STEP_MS)
    }

    /** Idles the main looper and moves the fake clock, which the player's own thread runs on. */
    private fun awaitTrue(what: String, condition: () -> Boolean) {
        repeat(AWAIT_ATTEMPTS) {
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(CLOCK_STEP_MS))
            if (condition()) return
            Thread.sleep(AWAIT_STEP_MS)
        }
        idleMain()
        assertThat(condition(), what).isTrue()
    }

    /** Takes any audio and drops it: enough for the player to select, load and read the track. */
    private class DiscardingAudioRenderer : BaseRenderer(C.TRACK_TYPE_AUDIO) {
        private val buffer = DecoderInputBuffer(DecoderInputBuffer.BUFFER_REPLACEMENT_MODE_NORMAL)
        private var ended = false

        override fun getName(): String = "DiscardingAudioRenderer"

        override fun supportsFormat(format: Format): Int = RendererCapabilities.create(
            if (MimeTypes.isAudio(format.sampleMimeType)) C.FORMAT_HANDLED else C.FORMAT_UNSUPPORTED_TYPE
        )

        override fun onPositionReset(positionUs: Long, joining: Boolean, sampleStreamWasReset: Boolean) {
            ended = false
        }

        override fun render(positionUs: Long, elapsedRealtimeUs: Long) {
            while (!ended) {
                buffer.clear()
                if (readSource(FormatHolder(), buffer, 0) != C.RESULT_BUFFER_READ) return
                if (buffer.isEndOfStream) ended = true
            }
        }

        override fun isReady(): Boolean = true

        override fun isEnded(): Boolean = ended
    }

    /**
     * A live MP3 stream on 127.0.0.1, sent without a Content-Length. The first connection gets
     * [CLOSED_FRAMES] frames and is closed by the server; later ones get frames and stay open.
     */
    private class LiveMp3Server : Closeable {
        private val socket = ServerSocket(0, BACKLOG, InetAddress.getLoopbackAddress())
        private val held = Collections.synchronizedList(mutableListOf<Socket>())
        val bytesSentOnLast = AtomicInteger()
        private val acceptor = thread(isDaemon = true) {
            // Ends when close() closes the socket under accept().
            val _ = runCatching {
                while (true) {
                    val connection = socket.accept()
                    held += connection
                    val first = held.size == 1
                    thread(isDaemon = true) { val _ = runCatching { serve(connection, first) } }
                }
            }
        }

        val url = "http://127.0.0.1:${socket.localPort}/live.mp3"
        val connections: Int get() = held.size

        private fun serve(connection: Socket, closeAfterFrames: Boolean) {
            val input = connection.getInputStream().bufferedReader(Charsets.ISO_8859_1)
            // The request: read up to its blank line.
            do {
                val line = input.readLine()
            } while (!line.isNullOrEmpty())
            val out = connection.getOutputStream()
            out.write("HTTP/1.0 200 OK\r\nContent-Type: audio/mpeg\r\n\r\n".toByteArray(Charsets.ISO_8859_1))
            val frames = ByteArray(FRAME_BYTES * CLOSED_FRAMES)
            for (i in 0 until CLOSED_FRAMES) FRAME_HEADER.copyInto(frames, i * FRAME_BYTES)
            out.write(frames)
            out.flush()
            if (closeAfterFrames) {
                connection.close()
            } else {
                bytesSentOnLast.set(frames.size)
            }
        }

        override fun close() {
            socket.close()
            held.forEach { connection -> val _ = runCatching { connection.close() } }
            acceptor.join(JOIN_MS)
        }
    }

    private companion object {
        // MPEG-1 Layer III, 128 kbit/s, 44.1 kHz, no padding: 417-byte frames of 1152 samples.
        val FRAME_HEADER = byteArrayOf(0xFF.toByte(), 0xFB.toByte(), 0x90.toByte(), 0x64)
        const val FRAME_BYTES = 417
        const val CLOSED_FRAMES = 80 // about two seconds
        const val BACKLOG = 8
        const val JOIN_MS = 1_000L
        const val AWAIT_ATTEMPTS = 500
        const val AWAIT_STEP_MS = 10L
        const val CLOCK_STEP_MS = 20L
    }
}
