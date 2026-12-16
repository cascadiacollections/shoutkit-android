package com.cascadiacollections.sir.core.playback

import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.doesNotContain
import assertk.assertions.hasSize
import assertk.assertions.isEqualTo
import assertk.assertions.isInstanceOf
import assertk.assertions.isNotNull
import assertk.assertions.prop
import org.junit.Test

/**
 * [PlaylistResolver]'s limits, ported from the extension's `resolveStreams` tests
 * (shoutkit-browser-extension#287) over a fake network and clock.
 */
class PlaylistResolverTest {

    /** Serves [routes]; an unknown URL is unreachable. Every request is recorded. */
    private class FakeNetwork(private val routes: Map<String, PlaylistResponse>) : PlaylistSource {
        val requests = mutableListOf<String>()
        var onFetch: () -> Unit = {}

        override fun fetch(url: String, timeoutMs: Long): PlaylistResponse {
            requests += url
            onFetch()
            return routes[url] ?: PlaylistResponse.Unreachable
        }
    }

    private var now = 0L

    private fun resolver(network: FakeNetwork, maxEntries: Int = PlaylistResolver.MAX_ENTRIES) =
        PlaylistResolver(network, clock = { now }, maxEntries = maxEntries)

    private fun body(text: String, finalUrl: String) = PlaylistResponse.Body(text, finalUrl)

    private fun streams(vararg urls: String) = PlaylistResolution.Streams(urls.map { StreamEndpoint(it) })

    @Test
    fun `turns a PLS into its streams, at most five`() {
        val network = FakeNetwork(mapOf(TOP to body(fixture("somafm-groovesalad.pls"), TOP)))
        val result = resolver(network).resolve(TOP)
        assertThat(result).isInstanceOf<PlaylistResolution.Streams>()
            .prop(PlaylistResolution.Streams::endpoints).hasSize(PlaylistResolver.MAX_ENTRIES)
        assertThat((result as PlaylistResolution.Streams).endpoints.first())
            .isEqualTo(StreamEndpoint("https://ice1.somafm.com/groovesalad-128-mp3"))
    }

    @Test
    fun `a server that sends audio at a playlist name is the stream`() {
        val network = FakeNetwork(mapOf(TOP to PlaylistResponse.Media))
        assertThat(resolver(network).resolve(TOP)).isEqualTo(PlaylistResolution.NotPlaylist)
    }

    @Test
    fun `a URL the player may not open is never requested`() {
        val network = FakeNetwork(emptyMap())
        for (url in listOf("content://media/x.pls", "http://user:pw@a.example/x.pls", "not a url")) {
            assertThat(resolver(network).resolve(url), url).isEqualTo(PlaylistResolution.NotPlaylist)
        }
        assertThat(network.requests).hasSize(0)
    }

    @Test
    fun `follows nested playlists two levels deep and no further`() {
        val network = FakeNetwork(
            mapOf(
                "https://a.example/0.m3u" to body("https://a.example/1.pls", "https://a.example/0.m3u"),
                "https://a.example/1.pls" to
                    body("[playlist]\nFile1=https://a.example/2.xspf", "https://a.example/1.pls"),
                "https://a.example/2.xspf" to body(
                    "<playlist><trackList><track><location>https://a.example/3.asx</location></track>" +
                        "<track><location>https://a.example/two-deep.mp3</location></track></trackList></playlist>",
                    "https://a.example/2.xspf"
                ),
                "https://a.example/3.asx" to body(
                    "<asx><entry><ref href=\"https://a.example/too-deep.mp3\"/></entry></asx>",
                    "https://a.example/3.asx"
                )
            )
        )
        assertThat(resolver(network).resolve("https://a.example/0.m3u"))
            .isEqualTo(streams("https://a.example/two-deep.mp3"))
        assertThat(network.requests).doesNotContain("https://a.example/3.asx")
    }

    @Test
    fun `tries at most five entries, nested ones included`() {
        val routes = mutableMapOf<String, PlaylistResponse>(
            TOP to body((0 until 40).joinToString("\n") { "https://a.example/nested-$it.m3u" }, TOP)
        )
        for (index in 0 until 40) {
            val url = "https://a.example/nested-$index.m3u"
            routes[url] = body((0 until 10).joinToString("\n") { "https://a.example/$index-$it.mp3" }, url)
        }
        val network = FakeNetwork(routes)
        assertThat(resolver(network).resolve(TOP)).isEqualTo(
            streams(
                "https://a.example/0-0.mp3",
                "https://a.example/0-1.mp3",
                "https://a.example/0-2.mp3",
                "https://a.example/0-3.mp3"
            )
        )
        assertThat(network.requests).hasSize(2)
    }

    @Test
    fun `rejects a playlist that points to itself`() {
        val network = FakeNetwork(mapOf(TOP to body("[playlist]\nFile1=$TOP\nFile2=$TOP#again\nFile3=listen.pls", TOP)))
        assertThat(resolver(network).resolve(TOP)).isEqualTo(PlaylistResolution.Failed(PlaylistFailure.NO_STREAM))
        assertThat(network.requests).containsExactly(TOP)
    }

    @Test
    fun `a playlist redirected elsewhere is not fetched again from its new home`() {
        val moved = "https://cdn.example/listen.pls"
        val network = FakeNetwork(mapOf(TOP to body("[playlist]\nFile1=$moved", moved)))
        assertThat(resolver(network).resolve(TOP)).isEqualTo(PlaylistResolution.Failed(PlaylistFailure.NO_STREAM))
        assertThat(network.requests).containsExactly(TOP)
    }

    @Test
    fun `stops a loop between two playlists`() {
        val network = FakeNetwork(
            mapOf(
                "https://a.example/a.m3u" to body("https://a.example/b.m3u", "https://a.example/a.m3u"),
                "https://a.example/b.m3u" to body("https://a.example/a.m3u", "https://a.example/b.m3u")
            )
        )
        assertThat(resolver(network).resolve("https://a.example/a.m3u"))
            .isEqualTo(PlaylistResolution.Failed(PlaylistFailure.NO_STREAM))
        assertThat(network.requests).hasSize(2)
    }

    @Test
    fun `resolves relative entries against the playlist's final URL`() {
        val moved = "https://cdn.example/lists/live.m3u"
        val network = FakeNetwork(mapOf(TOP to body("live.mp3\n/root.aac", moved)))
        assertThat(resolver(network).resolve(TOP))
            .isEqualTo(streams("https://cdn.example/lists/live.mp3", "https://cdn.example/root.aac"))
    }

    @Test
    fun `a body over the cap is too large`() {
        val network = FakeNetwork(mapOf(TOP to PlaylistResponse.TooLarge))
        assertThat(resolver(network).resolve(TOP)).isEqualTo(PlaylistResolution.Failed(PlaylistFailure.TOO_LARGE))
    }

    @Test
    fun `a nested playlist over the cap is too large when nothing else plays`() {
        val nested = "https://a.example/big.pls"
        val network = FakeNetwork(mapOf(TOP to body(nested, TOP), nested to PlaylistResponse.TooLarge))
        assertThat(resolver(network).resolve(TOP)).isEqualTo(PlaylistResolution.Failed(PlaylistFailure.TOO_LARGE))
    }

    @Test
    fun `real HLS at a playlist name is played as HLS, never read as a list`() {
        val url = "https://a.example/bbc_radio_one.m3u"
        val network = FakeNetwork(mapOf(url to body(fixture("bbc-hls-master.m3u8"), url)))
        assertThat(resolver(network).resolve(url)).isEqualTo(PlaylistResolution.Hls)
    }

    @Test
    fun `HLS entries are opened as HLS without a request`() {
        val network = FakeNetwork(mapOf(TOP to body("[playlist]\nFile1=https://a.example/live/master.m3u8", TOP)))
        assertThat(resolver(network).resolve(TOP))
            .isEqualTo(
                PlaylistResolution.Streams(listOf(StreamEndpoint("https://a.example/live/master.m3u8", isHls = true)))
            )
        assertThat(network.requests).containsExactly(TOP)
    }

    @Test
    fun `a nested playlist that is HLS becomes an HLS stream`() {
        val nested = "https://a.example/live.m3u"
        val network = FakeNetwork(
            mapOf(TOP to body(nested, TOP), nested to body(fixture("bbc-hls-master.m3u8"), nested))
        )
        assertThat(resolver(network).resolve(TOP))
            .isEqualTo(PlaylistResolution.Streams(listOf(StreamEndpoint(nested, isHls = true))))
    }

    @Test
    fun `a nested playlist that answers with audio is a stream`() {
        val nested = "https://a.example/listen.m3u"
        val network = FakeNetwork(mapOf(TOP to body(nested, TOP), nested to PlaylistResponse.Media))
        assertThat(resolver(network).resolve(TOP)).isEqualTo(streams(nested))
    }

    @Test
    fun `an unreachable playlist or error page is unreachable`() {
        assertThat(resolver(FakeNetwork(emptyMap())).resolve(TOP))
            .isEqualTo(PlaylistResolution.Failed(PlaylistFailure.UNREACHABLE))
        val nested = "https://a.example/gone.pls"
        assertThat(resolver(FakeNetwork(mapOf(TOP to body(nested, TOP)))).resolve(TOP))
            .isEqualTo(PlaylistResolution.Failed(PlaylistFailure.UNREACHABLE))
    }

    @Test
    fun `gives up once the deadline has passed`() {
        val routes = (0 until 5).associate {
            val url = "https://a.example/$it.m3u"
            url to body("https://a.example/${it + 1}.m3u\nhttps://a.example/s$it.mp3", url)
        }
        val network = FakeNetwork(routes)
        network.onFetch = { now += PlaylistResolver.TIMEOUT_MS / 2 }
        // The second request ends past the deadline; nothing it found is walked.
        assertThat(resolver(network).resolve("https://a.example/0.m3u"))
            .isEqualTo(PlaylistResolution.Failed(PlaylistFailure.UNREACHABLE))
        assertThat(network.requests).hasSize(2)
    }

    @Test
    fun `entries found before the deadline are kept`() {
        val nested = "https://a.example/slow.pls"
        val network = FakeNetwork(
            mapOf(TOP to body("https://a.example/s.mp3\n$nested", TOP), nested to PlaylistResponse.Unreachable)
        )
        network.onFetch = { now += PlaylistResolver.TIMEOUT_MS / 2 }
        assertThat(resolver(network).resolve(TOP)).isEqualTo(streams("https://a.example/s.mp3"))
    }

    @Test
    fun `a cancelled resolution stops between requests`() {
        val network = FakeNetwork(mapOf(TOP to body("https://a.example/a.pls", TOP)))
        network.onFetch = { Thread.currentThread().interrupt() }
        val thrown = runCatching { resolver(network).resolve(TOP) }.exceptionOrNull()
        // Clear the flag for the rest of the test run.
        Thread.interrupted()
        assertThat(thrown).isNotNull().isInstanceOf<InterruptedException>()
        assertThat(network.requests).containsExactly(TOP)
    }

    private companion object {
        const val TOP = "https://radio.example/listen.pls"
    }
}
