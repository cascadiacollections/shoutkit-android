package com.cascadiacollections.sir

import android.os.Bundle
import android.os.Looper
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Metadata
import androidx.media3.common.Player
import androidx.media3.exoplayer.metadata.MetadataOutput
import androidx.media3.extractor.metadata.icy.IcyInfo
import androidx.media3.session.MediaSession
import androidx.test.core.app.ApplicationProvider
import assertk.assertThat
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import assertk.assertions.isTrue
import com.cascadiacollections.sir.core.model.Station
import com.cascadiacollections.sir.core.persistence.HeardTrack
import com.cascadiacollections.sir.core.persistence.SettingsRepository
import com.cascadiacollections.sir.core.persistence.TrackHistoryRepository
import com.cascadiacollections.sir.core.playback.StreamEndpoint
import kotlinx.coroutines.CompletableDeferred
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

/**
 * Which station a track heard on [RadioPlaybackService] is filed under in Recently Heard.
 * DataStore does real IO on its own threads, so each check idles the main looper (the
 * service's scope) until the condition holds or a bounded wait runs out.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RadioPlaybackServiceMetadataTest {

    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()
    private val settings = SettingsRepository(context)
    private val history = TrackHistoryRepository(context)
    private var serviceController: ServiceController<RadioPlaybackService>? = null

    private val oldStation = Station(id = "old", name = "Old FM", url = "https://example.invalid/old.mp3")
    private val newStation = Station(id = "new", name = "New FM", url = "https://example.invalid/new.pls")

    @Before
    fun reset() = runBlocking {
        settings.clearSelectedStation()
        history.clear()
    }

    @After
    fun tearDown() {
        serviceController?.destroy()
        idleMain()
    }

    @Test
    fun `a track from the old stream is not saved under a station whose playlist is still loading`() {
        val (service, player) = startService()
        val playlist = CompletableDeferred<List<StreamEndpoint>>()
        var playlistRequested = false
        service.resolvePlaylist = {
            playlistRequested = true
            playlist.await()
        }

        runBlocking { settings.selectStation(oldStation) }
        awaitTrue("old station playing") { player.currentMediaItem?.mediaId == oldStation.url }

        // Pick a station whose URL is a playlist. Until the fetch answers, the player is
        // still on the old stream, and that stream can still announce a track.
        runBlocking { settings.selectStation(newStation) }
        awaitTrue("playlist fetch started") { playlistRequested }
        service.onStreamMetadata(icy("Old Artist - Old Song"))
        idleMain()

        playlist.complete(listOf(StreamEndpoint("https://example.invalid/new.mp3")))
        awaitTrue("new station playing") { player.currentMediaItem?.mediaId == newStation.url }
        service.onStreamMetadata(icy("New Artist - New Song"))
        awaitTrue("new station's track recorded") {
            heard().any { it.title == "New Song" && it.stationId == newStation.id }
        }

        assertThat(heard().filter { it.title == "Old Song" && it.stationId == newStation.id }).isEmpty()
    }

    @Test
    fun `a track the stream announces reaches the session and Recently Heard`() {
        val (_, player) = startService()
        runBlocking { settings.selectStation(oldStation) }
        awaitTrue("station playing") { player.currentMediaItem?.mediaId == oldStation.url }

        streamAnnounces(player, "Some Artist - Some Song")

        awaitTrue("track shown") {
            player.mediaMetadata.title == "Some Song" && player.mediaMetadata.artist == "Some Artist"
        }
        awaitTrue("track recorded") { heard().any { it.title == "Some Song" && it.stationId == oldStation.id } }
    }

    @Test
    fun `a title with a dash of its own is not read again from the published track`() {
        val (_, player) = startService()
        runBlocking { settings.selectStation(oldStation) }
        awaitTrue("station playing") { player.currentMediaItem?.mediaId == oldStation.url }

        streamAnnounces(player, "Some Artist - Some Song - Live")
        awaitTrue("track shown") { player.mediaMetadata.artist == "Some Artist" }
        repeat(SETTLE_PASSES) { idleMain() }

        assertThat(player.mediaMetadata.title.toString()).isEqualTo("Some Song - Live")
        assertThat(player.mediaMetadata.artist.toString()).isEqualTo("Some Artist")
    }

    @Test
    fun `ad break cues mute and resume session metadata when skipAdBreaks is enabled`() {
        runBlocking { settings.setSkipAdBreaks(true) }
        val (_, player) = startService()
        runBlocking { settings.selectStation(oldStation) }
        awaitTrue("station playing") { player.currentMediaItem?.mediaId == oldStation.url }

        streamAnnounces(player, "Radiohead - Weird Fishes")
        awaitTrue("track shown") { player.mediaMetadata.title == "Weird Fishes" }

        streamAnnounces(player, """ - text="Spot Block Start" amgTrackId="9876543" length="00:00:00"""")
        awaitTrue("ad break muted") {
            player.mediaMetadata.extras?.getBoolean(RadioPlaybackService.EXTRA_AD_BREAK_MUTED) == true
        }

        streamAnnounces(player, """ - text="Spot Block End" amgTrackId="9876543" length="00:00:00"""")
        awaitTrue("ad break unmuted") {
            player.mediaMetadata.extras?.getBoolean(RadioPlaybackService.EXTRA_AD_BREAK_MUTED) == false
        }

        // An AdsWizz ad block carrying a title must mute without overwriting the song or polluting history.
        streamAnnounces(player, """adw_ad="true" title="Sponsor Spot"""")
        awaitTrue("adswizz break muted") {
            player.mediaMetadata.extras?.getBoolean(RadioPlaybackService.EXTRA_AD_BREAK_MUTED) == true
        }
        assertThat(player.mediaMetadata.title.toString()).isEqualTo("Weird Fishes")
        assertThat(heard().filter { it.title == "Sponsor Spot" }).isEmpty()
    }

    @Test
    fun `an all-ads HLS playlist mutes a station the directory did not flag as HLS`() {
        // Added by URL or imported: the .m3u8 path is all that says it is HLS.
        val added = Station(id = "added", name = "Added FM", url = "https://example.invalid/live.m3u8")
        runBlocking { settings.setSkipAdBreaks(true) }
        val (service, player) = startService()
        runBlocking { settings.selectStation(added) }
        awaitTrue("station playing") { player.currentMediaItem?.mediaId == added.url }

        // Repeated, as each playlist reload does, until the setting has been read.
        awaitTrue("ad break muted") {
            service.onHlsAllAdsPlaylist(true)
            idleMain()
            player.mediaMetadata.extras?.getBoolean(RadioPlaybackService.EXTRA_AD_BREAK_MUTED) == true
        }

        service.onHlsAllAdsPlaylist(false)
        awaitTrue("ad break unmuted") {
            player.mediaMetadata.extras?.getBoolean(RadioPlaybackService.EXTRA_AD_BREAK_MUTED) == false
        }
    }

    // --- helpers ---

    private fun icy(title: String) = MediaMetadata.Builder().setTitle(title).build()

    /**
     * What Media3's MetadataRenderer does with a timed ICY block: hand it to the player's
     * own MetadataOutput, which merges it into `mediaMetadata` and tells the listeners.
     * Robolectric decodes no audio, so the renderer never gets that far by itself.
     */
    private fun streamAnnounces(player: Player, streamTitle: String) {
        val output = player.javaClass.getDeclaredField("componentListener")
            .apply { isAccessible = true }
            .get(player) as MetadataOutput
        output.onMetadata(Metadata(IcyInfo("StreamTitle='$streamTitle';".toByteArray(), streamTitle, null)))
        idleMain()
    }

    private fun heard(): List<HeardTrack> = runBlocking { history.tracks.first() }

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

    private fun awaitTrue(what: String, condition: () -> Boolean) {
        repeat(AWAIT_ATTEMPTS) {
            idleMain()
            if (condition()) return
            Thread.sleep(AWAIT_STEP_MS)
        }
        idleMain()
        assertThat(condition(), what).isTrue()
    }

    private companion object {
        const val AWAIT_ATTEMPTS = 200
        const val AWAIT_STEP_MS = 10L
        const val SETTLE_PASSES = 20
    }
}
