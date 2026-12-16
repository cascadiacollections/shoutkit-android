package com.cascadiacollections.sir.core.playback

import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isNull
import com.code_intelligence.jazzer.api.FuzzedDataProvider
import com.code_intelligence.jazzer.junit.FuzzTest

/**
 * Fuzzes the decision on a station URL (directory data, an imported playlist, or typed by the
 * user) before any request: [StreamEndpoints]. Playlist bodies are fuzzed in
 * [StreamPlaylistsFuzzTest].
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
}
