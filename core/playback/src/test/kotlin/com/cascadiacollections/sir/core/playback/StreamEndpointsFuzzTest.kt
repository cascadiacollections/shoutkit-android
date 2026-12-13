package com.cascadiacollections.sir.core.playback

import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isNull
import assertk.assertions.isTrue
import com.code_intelligence.jazzer.api.FuzzedDataProvider
import com.code_intelligence.jazzer.junit.FuzzTest

/**
 * Fuzzes the path from a station URL to the endpoint handed to the player: [StreamEndpoints]
 * for the URL (directory data, an imported playlist, or typed by the user) and
 * [StreamPlaylistParser] for the playlist body a station's server answered with.
 */
class StreamEndpointsFuzzTest {

    @FuzzTest
    fun classify(data: FuzzedDataProvider) {
        val hlsHint = data.consumeBoolean()
        val url = data.consumeRemainingAsString()

        val kind = StreamEndpoints.classify(url, hlsHint)

        if (hlsHint) assertThat(kind).isEqualTo(StreamUrlKind.HLS)
        val endpoint = StreamEndpoints.withoutFetch(url, hlsHint)
        when (kind) {
            StreamUrlKind.DIRECT -> assertThat(endpoint).isEqualTo(StreamEndpoint(url))
            StreamUrlKind.HLS -> assertThat(endpoint).isEqualTo(StreamEndpoint(url, isHls = true))
            StreamUrlKind.PLAYLIST -> assertThat(endpoint).isNull()
        }

        // The decision is made on the path alone, so surrounding whitespace cannot change it,
        // and neither can a fragment added to a URL that has none.
        val unhinted = StreamEndpoints.classify(url)
        assertThat(StreamEndpoints.classify(" $url\n"), "padded with whitespace").isEqualTo(unhinted)
        if ('#' !in url) {
            assertThat(StreamEndpoints.classify("${url.trim()}#fragment"), "with a fragment").isEqualTo(unhinted)
        }
    }

    @FuzzTest
    fun fromPlaylist(data: FuzzedDataProvider) {
        val url = data.consumeString(MAX_URL_LENGTH)
        val body = data.consumeRemainingAsString()

        val content = StreamPlaylistParser.parse(body)
        val endpoint = StreamEndpoints.fromPlaylist(url, body)

        when (content) {
            is PlaylistContent.Entry -> {
                // Only ever a whole http(s) entry of the body, never something made up.
                assertThat(content.url).isEqualTo(content.url.trim())
                assertThat(HTTP_SCHEMES.any { content.url.startsWith(it, ignoreCase = true) }).isTrue()
                assertThat(body.contains(content.url)).isTrue()
                assertThat(endpoint.url).isEqualTo(content.url)
                assertThat(endpoint.isHls).isEqualTo(StreamEndpoints.classify(content.url) == StreamUrlKind.HLS)
            }

            PlaylistContent.Hls -> {
                assertThat(body.contains("#EXT-X-", ignoreCase = true)).isTrue()
                assertThat(endpoint).isEqualTo(StreamEndpoint(url, isHls = true))
            }

            PlaylistContent.Empty -> assertThat(endpoint).isEqualTo(StreamEndpoint(url))
        }
        assertThat(StreamEndpoints.fromPlaylist(url, body = null), "a failed fetch").isEqualTo(StreamEndpoint(url))

        // A leading byte order mark and Windows line endings are how these files often arrive.
        if (!body.startsWith(BOM)) {
            assertThat(StreamPlaylistParser.parse(BOM + body), "with a byte order mark").isEqualTo(content)
        }
        assertThat(StreamPlaylistParser.parse(body.replace("\n", "\r\n")), "with CRLF").isEqualTo(content)
    }

    private companion object {
        const val MAX_URL_LENGTH = 64
        const val BOM = "﻿"
        val HTTP_SCHEMES = listOf("http://", "https://")
    }
}
