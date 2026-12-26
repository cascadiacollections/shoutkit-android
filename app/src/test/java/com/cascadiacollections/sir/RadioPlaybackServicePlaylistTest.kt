package com.cascadiacollections.sir

import android.os.Bundle
import android.os.Looper
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.session.MediaSession
import androidx.test.core.app.ApplicationProvider
import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.doesNotContain
import assertk.assertions.isEqualTo
import assertk.assertions.isTrue
import com.cascadiacollections.sir.core.model.Station
import com.cascadiacollections.sir.core.persistence.SettingsRepository
import com.cascadiacollections.sir.core.playback.PlaylistResolution
import com.cascadiacollections.sir.core.playback.StreamEndpoint
import java.io.Closeable
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.time.Duration
import java.util.Collections
import kotlin.concurrent.thread
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ServiceController
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog

/**
 * A station whose playlist lists several streams: [RadioPlaybackService] tries them in order
 * before spending the reconnect budget, as the browser extension does. The streams point at a
 * closed local port, so every connection is refused at once and no traffic leaves the machine.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RadioPlaybackServicePlaylistTest {

    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()
    private val settings = SettingsRepository(context)
    private var serviceController: ServiceController<RadioPlaybackService>? = null

    private val station = Station(id = "pls", name = "Playlist FM", url = "https://example.invalid/listen.pls")

    @Before
    fun reset() = runBlocking {
        settings.clearSelectedStation()
        ShadowLog.clear()
    }

    @After
    fun tearDown() {
        serviceController?.destroy()
        idleMain()
    }

    @Test
    fun `a dead first entry falls back to the next, then the list starts over for the reconnect`() {
        val (service, player) = startService()
        service.resolvePlaylist = { listOf(StreamEndpoint(FIRST), StreamEndpoint(SECOND)) }
        val opened = mutableListOf<String>()
        player.addListener(object : Player.Listener {
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                mediaItem?.localConfiguration?.uri?.toString()?.let(opened::add)
            }
        })

        runBlocking { settings.selectStation(station) }
        awaitTrue("station adopted") { player.currentMediaItem?.mediaId == station.url }
        player.play()

        // FIRST is refused, so SECOND is tried at once; it is refused too, so FIRST is put back
        // for the reconnect, which is scheduled seconds later and is not run here.
        awaitTrue("both entries tried", advanceClock = true) { opened.size >= 3 }
        assertThat(opened.take(3)).containsExactly(FIRST, SECOND, FIRST)
        assertThat(player.currentMediaItem?.mediaId == station.url, "still the same station").isTrue()

        // The entries carry tokens: logs name their host and port only.
        assertThat(loggedText()).doesNotContain(TOKEN)
    }

    @Test
    fun `the station saved, selected and remembered is the playlist link, not an entry`() {
        HangingServer().use { server ->
            val (service, player) = startService()
            // The second entry accepts and never answers, so the player stays on it until the stall
            // ceiling, which this test never reaches. A refused second entry is current only between
            // its own failure reaching the player and the fall back to the first; polling for that
            // moment missed it on a loaded CI runner, when both arrived within one looper idle.
            service.resolvePlaylist = { listOf(StreamEndpoint(FIRST), StreamEndpoint(server.url)) }

            runBlocking { settings.selectStation(station) }
            awaitTrue("station adopted") { player.currentMediaItem?.mediaId == station.url }
            player.play()
            awaitTrue("fell over to the second entry", advanceClock = true) { currentUri(player) == server.url }
            runBlocking { settings.favoriteSelectedStation() }

            runBlocking {
                assertThat(settings.selectedStation.first()?.url).isEqualTo(station.url)
                assertThat(settings.savedStations.first().map { it.url }).containsExactly(station.url)
                assertThat(settings.recentStations.first().map { it.url }).containsExactly(station.url)
            }
            idleMain()
            assertThat(currentUri(player), "still on the second entry").isEqualTo(server.url)
            assertThat(player.currentMediaItem?.mediaId).isEqualTo(station.url)
        }
    }

    @Test
    fun `an entry that never answers gives way to the next at the stall ceiling`() = HangingServer().use { server ->
        val (service, player) = startService()
        service.resolvePlaylist = { listOf(StreamEndpoint(server.url), StreamEndpoint(SECOND)) }
        val opened = openedUris(player)

        runBlocking { settings.selectStation(station) }
        awaitTrue("station adopted") { player.currentMediaItem?.mediaId == station.url }
        player.play()
        awaitTrue("connected to the hanging entry") { server.connections > 0 }

        advance(STALL_SECONDS - 2)
        assertThat(opened.toList(), "still waiting on the first entry").containsExactly(server.url)
        advance(3)
        assertThat(opened.take(2)).containsExactly(server.url, SECOND)
    }

    @Test
    fun `a stream handed over while buffering gets its own stall time`() = HangingServer().use { server ->
        val (_, player) = startService()
        runBlocking { settings.selectStation(station.copy(url = server.url)) }
        awaitTrue("station adopted") { player.currentMediaItem?.mediaId == server.url }
        player.play()
        awaitTrue("buffering the first stream") {
            player.playbackState == Player.STATE_BUFFERING && server.connections > 0
        }
        advance(STALL_SECONDS - 10)

        // What Media3 does with an item from onAddMediaItems (a station picked in the car).
        player.setMediaItem(MediaItem.Builder().setMediaId(server.otherUrl).setUri(server.otherUrl).build())
        advance(15)
        assertThat(player.playbackState, "still within the new stream's own 30 s").isEqualTo(Player.STATE_BUFFERING)
        advance(STALL_SECONDS - 15 + 1)
        assertThat(player.playbackState, "stalled 30 s after its hand-off").isEqualTo(Player.STATE_IDLE)
    }

    @Test
    fun `a playlist station whose initial fetch fell back re-probes once the server answers`() =
        PlaylistTextServer().use { server ->
            val (service, player) = startService()
            val playlistStation = Station(id = "pls-offline", name = "Offline PLS", url = server.url)
            // Initial fetch failed (e.g., offline at cold start) and fell back to the playlist URL.
            service.resolvePlaylist = { listOf(StreamEndpoint(server.url)) }
            var probed = 0
            service.probePlaylist = {
                probed++
                PlaylistResolution.Streams(listOf(StreamEndpoint(SECOND)))
            }
            val opened = openedUris(player)

            runBlocking { settings.selectStation(playlistStation) }
            awaitTrue("station adopted") { player.currentMediaItem?.mediaId == server.url }
            player.play()

            // ExoPlayer gets the .pls text body, fails as unplayable, and re-probes to switch to SECOND.
            awaitTrue("probed and switched to resolved stream", advanceClock = true) { SECOND in opened }
            assertThat(probed).isEqualTo(1)
            assertThat(player.currentMediaItem?.mediaId).isEqualTo(server.url)
        }

    private fun openedUris(player: Player): MutableList<String> {
        val opened = Collections.synchronizedList(mutableListOf<String>())
        player.addListener(object : Player.Listener {
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                mediaItem?.localConfiguration?.uri?.toString()?.let(opened::add)
            }
        })
        return opened
    }

    /** Moves the fake clock on by [seconds], a second at a time, letting the player's thread keep up. */
    private fun advance(seconds: Int) = repeat(seconds) {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1))
        Thread.sleep(AWAIT_STEP_MS)
        idleMain()
    }

    private fun currentUri(player: Player): String? = player.currentMediaItem?.localConfiguration?.uri?.toString()

    private fun loggedText(): String = ShadowLog.getLogs().joinToString("\n") { "${it.msg} ${it.throwable}" }

    /** Accepts connections on 127.0.0.1 and never answers them: a stream that never starts. */
    private class HangingServer : Closeable {
        private val socket = ServerSocket(0, BACKLOG, InetAddress.getLoopbackAddress())
        private val held = Collections.synchronizedList(mutableListOf<Socket>())
        private val acceptor = thread(isDaemon = true) {
            // Ends when close() closes the socket under accept().
            val _ = runCatching { while (true) held += socket.accept() }
        }

        val url = "http://127.0.0.1:${socket.localPort}/live.mp3?token=$TOKEN"
        val otherUrl = "http://127.0.0.1:${socket.localPort}/other.mp3?token=$TOKEN"
        val connections: Int get() = held.size

        override fun close() {
            socket.close()
            held.forEach { connection -> val _ = runCatching { connection.close() } }
            acceptor.join(JOIN_MS)
        }
    }

    /** Serves a plain-text PLS body at `/listen.pls`, which ExoPlayer cannot decode as audio. */
    private class PlaylistTextServer : Closeable {
        private val socket = ServerSocket(0, BACKLOG, InetAddress.getLoopbackAddress())
        private val body = "[playlist]\nNumberOfEntries=1\nFile1=$SECOND\n".toByteArray(Charsets.UTF_8)
        private val acceptor = thread(isDaemon = true) {
            val _ = runCatching {
                while (true) {
                    socket.accept().use { client ->
                        val header = "HTTP/1.1 200 OK\r\n" +
                            "Content-Type: audio/x-scpls\r\n" +
                            "Content-Length: ${body.size}\r\n" +
                            "Connection: close\r\n\r\n"
                        client.getOutputStream().apply {
                            write(header.toByteArray(Charsets.US_ASCII))
                            write(body)
                            flush()
                        }
                    }
                }
            }
        }

        val url = "http://127.0.0.1:${socket.localPort}/listen.pls"

        override fun close() {
            socket.close()
            acceptor.join(JOIN_MS)
        }
    }

    private fun startService(): Pair<RadioPlaybackService, Player> {
        val controller = Robolectric.buildService(RadioPlaybackService::class.java).create()
        serviceController = controller
        idleMain()
        val service = controller.get()
        val session = checkNotNull(service.onGetSession(ownController(service.packageName)))
        return service to session.player
    }

    private fun ownController(packageName: String): MediaSession.ControllerInfo =
        MediaSession.ControllerInfo.createTestOnlyControllerInfo(packageName, 0, 0, 0, 0, false, Bundle.EMPTY, true)

    private fun idleMain() = shadowOf(Looper.getMainLooper()).idle()

    /**
     * Waits for [condition], idling the main looper. With [advanceClock], the fake clock moves
     * too: the player's own thread schedules its work on it, and stands still otherwise.
     */
    private fun awaitTrue(what: String, advanceClock: Boolean = false, condition: () -> Boolean) {
        repeat(AWAIT_ATTEMPTS) {
            if (advanceClock) shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(CLOCK_STEP_MS)) else idleMain()
            if (condition()) return
            Thread.sleep(AWAIT_STEP_MS)
        }
        idleMain()
        assertThat(condition(), what).isTrue()
    }

    private companion object {
        const val TOKEN = "SECRET-TOKEN"
        const val FIRST = "http://127.0.0.1:1/first.mp3?token=$TOKEN"
        const val SECOND = "http://127.0.0.1:1/second.mp3?token=$TOKEN"
        const val STALL_SECONDS = 30
        const val BACKLOG = 8
        const val JOIN_MS = 1_000L
        const val AWAIT_ATTEMPTS = 300
        const val AWAIT_STEP_MS = 10L
        const val CLOCK_STEP_MS = 20L
    }
}
