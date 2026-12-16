package com.cascadiacollections.sir.core.playback

import assertk.assertThat
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import assertk.assertions.isLessThanOrEqualTo
import assertk.assertions.isTrue
import com.code_intelligence.jazzer.api.FuzzedDataProvider
import com.code_intelligence.jazzer.junit.FuzzTest
import okhttp3.HttpUrl.Companion.toHttpUrl

/**
 * Fuzzes what a station's server can send back for a playlist: [StreamPlaylists] on one body,
 * and [PlaylistResolver] over a small network of them. A normal test run replays the inputs
 * under `StreamPlaylistsFuzzTestInputs` (the browser extension's fixtures among them);
 * `JAZZER_FUZZ=1` explores new ones.
 */
class StreamPlaylistsFuzzTest {

    @FuzzTest
    fun entries(data: FuzzedDataProvider) {
        val text = data.consumeRemainingAsString()

        for (format in PlaylistFormat.entries) {
            assertThat(PlaylistParsers.parse(text, format).all { it.isNotEmpty() }, "$format entries").isTrue()
        }
        val (isHls, urls) = StreamPlaylists.entries(text, BASE)
        if (isHls) assertThat(urls).isEmpty()
        assertThat(urls.size).isLessThanOrEqualTo(StreamPlaylists.MAX_PARSED_ENTRIES)
        assertThat(urls.toSet().size, "deduplicated").isEqualTo(urls.size)
        for (url in urls) {
            val parsed = url.toHttpUrl()
            assertThat(parsed.username + parsed.password, url).isEmpty()
            assertThat(url.length).isLessThanOrEqualTo(StreamPlaylists.MAX_ENTRY_LENGTH)
        }
        // A byte order mark is how these files often arrive; it changes nothing.
        if (!text.startsWith(BOM)) {
            assertThat(StreamPlaylists.entries(BOM + text, BASE), "with a byte order mark")
                .isEqualTo(StreamPlaylists.entries(text, BASE))
        }
    }

    @FuzzTest
    fun resolve(data: FuzzedDataProvider) {
        val routes = ROUTES.associateWith { url ->
            when (data.consumeInt(0, 3)) {
                0 -> PlaylistResponse.Media
                1 -> PlaylistResponse.TooLarge
                2 -> PlaylistResponse.Unreachable
                else -> PlaylistResponse.Body(data.consumeString(MAX_BODY), url)
            }
        }
        var requests = 0
        val result = PlaylistResolver({ url, _ ->
            requests += 1
            routes[url] ?: PlaylistResponse.Unreachable
        }).resolve(ROUTES.first())

        assertThat(requests).isLessThanOrEqualTo(1 + PlaylistResolver.MAX_ENTRIES)
        if (result is PlaylistResolution.Streams) {
            assertThat(result.endpoints.size).isLessThanOrEqualTo(PlaylistResolver.MAX_ENTRIES)
            for (endpoint in result.endpoints) {
                assertThat(StreamPlaylists.isPlayableStreamUrl(endpoint.url), endpoint.url).isTrue()
            }
        }
    }

    private companion object {
        const val BASE = "https://pl.example/dir/list.m3u"
        const val BOM = "\uFEFF"
        const val MAX_BODY = 512
        val ROUTES = listOf(
            "https://pl.example/top.pls",
            "https://pl.example/dir/next.m3u",
            "https://c.example/next.xspf",
            "https://pl.example/a.asx"
        )
    }
}
