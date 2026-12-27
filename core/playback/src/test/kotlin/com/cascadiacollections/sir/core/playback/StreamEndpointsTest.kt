package com.cascadiacollections.sir.core.playback

import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isNull
import org.junit.Test

class StreamEndpointsTest {

    @Test
    fun `classifies by url path`() {
        assertThat(StreamEndpoints.classify("http://example.com:8000/stream")).isEqualTo(StreamUrlKind.DIRECT)
        assertThat(StreamEndpoints.classify("https://example.com/live.mp3")).isEqualTo(StreamUrlKind.DIRECT)
        assertThat(StreamEndpoints.classify("https://example.com/live/master.m3u8")).isEqualTo(StreamUrlKind.HLS)
        assertThat(StreamEndpoints.classify("https://example.com/LIVE.M3U8?token=a.pls")).isEqualTo(StreamUrlKind.HLS)
        assertThat(StreamEndpoints.classify("http://example.com/listen.pls")).isEqualTo(StreamUrlKind.PLAYLIST)
        assertThat(StreamEndpoints.classify("http://example.com/listen.m3u?sid=1")).isEqualTo(StreamUrlKind.PLAYLIST)
        assertThat(StreamEndpoints.classify("http://example.com/tunein.PLS#frag")).isEqualTo(StreamUrlKind.PLAYLIST)
    }

    @Test
    fun `query and fragment do not decide the kind`() {
        assertThat(StreamEndpoints.classify("http://example.com/stream?format=.m3u")).isEqualTo(StreamUrlKind.DIRECT)
        assertThat(StreamEndpoints.classify("http://example.com/stream#x.m3u8")).isEqualTo(StreamUrlKind.DIRECT)
    }

    @Test
    fun `unparseable urls fall back to a plain path split`() {
        assertThat(StreamEndpoints.classify("http://example.com/a b/listen.pls?x=1")).isEqualTo(StreamUrlKind.PLAYLIST)
    }

    @Test
    fun `hostnames are not mistaken for paths when URI parsing fails`() {
        assertThat(StreamEndpoints.classify("https://example.m3u8?a={1}")).isEqualTo(StreamUrlKind.DIRECT)
        assertThat(StreamEndpoints.classify("http://example.pls?x=[1]")).isEqualTo(StreamUrlKind.DIRECT)
        assertThat(StreamEndpoints.classify("https://example.m3u8#frag{1}")).isEqualTo(StreamUrlKind.DIRECT)
        assertThat(StreamEndpoints.classify("http://example.m3u a")).isEqualTo(StreamUrlKind.DIRECT)
        assertThat(StreamEndpoints.classify("http://user:pass@example.m3u8:8080?x=[1]"))
            .isEqualTo(StreamUrlKind.DIRECT)
        assertThat(StreamEndpoints.withoutFetch("https://example.m3u8?a={1}"))
            .isEqualTo(StreamEndpoint("https://example.m3u8?a={1}"))
        assertThat(StreamEndpoints.withoutFetch("http://example.pls?x=[1]"))
            .isEqualTo(StreamEndpoint("http://example.pls?x=[1]"))
    }

    @Test
    fun `surrounding whitespace does not hide the extension of an unparseable url`() {
        // The space makes java.net.URI reject it, and the fallback used to see ".pls\n".
        assertThat(StreamEndpoints.classify("http://example.com/my station.pls\n")).isEqualTo(StreamUrlKind.PLAYLIST)
        assertThat(StreamEndpoints.classify(" http://example.com/my station.m3u8 ")).isEqualTo(StreamUrlKind.HLS)
        assertThat(StreamEndpoints.withoutFetch("http://example.com/my station.m3u\r\n")).isNull()
    }

    @Test
    fun `hls flag overrides the path`() {
        assertThat(StreamEndpoints.classify("https://example.com/live", hlsHint = true)).isEqualTo(StreamUrlKind.HLS)
        assertThat(StreamEndpoints.withoutFetch("https://example.com/live", hlsHint = true))
            .isEqualTo(StreamEndpoint("https://example.com/live", isHls = true))
    }

    @Test
    fun `direct and hls urls need no fetch`() {
        assertThat(StreamEndpoints.withoutFetch("http://example.com/s"))
            .isEqualTo(StreamEndpoint("http://example.com/s"))
        assertThat(StreamEndpoints.withoutFetch("https://example.com/a.m3u8"))
            .isEqualTo(StreamEndpoint("https://example.com/a.m3u8", isHls = true))
        assertThat(StreamEndpoints.withoutFetch("http://example.com/listen.pls")).isNull()
    }

    @Test
    fun `every playlist format is fetched first`() {
        for (name in listOf("a.xspf", "a.ASX", "a.wax", "a.wvx", "a.pls", "a.m3u")) {
            assertThat(StreamEndpoints.classify("https://example.com/$name"), name).isEqualTo(StreamUrlKind.PLAYLIST)
        }
        assertThat(StreamEndpoints.classify("https://example.com/xspf")).isEqualTo(StreamUrlKind.DIRECT)
    }

    @Test
    fun `a resolved playlist offers its streams in order`() {
        val streams = listOf(StreamEndpoint("http://a.example/1"), StreamEndpoint("https://b.example/2.m3u8", true))
        assertThat(StreamEndpoints.fromResolution(PLS, PlaylistResolution.Streams(streams))).isEqualTo(streams)
    }

    @Test
    fun `hls body keeps the original url as hls`() {
        assertThat(StreamEndpoints.fromResolution(PLS, PlaylistResolution.Hls))
            .isEqualTo(listOf(StreamEndpoint(PLS, isHls = true)))
    }

    @Test
    fun `failed or empty resolution falls back to the original url`() {
        for (failure in PlaylistFailure.entries) {
            assertThat(StreamEndpoints.fromResolution(PLS, PlaylistResolution.Failed(failure)))
                .isEqualTo(listOf(StreamEndpoint(PLS)))
        }
        assertThat(StreamEndpoints.fromResolution(PLS, PlaylistResolution.NotPlaylist))
            .isEqualTo(listOf(StreamEndpoint(PLS)))
    }

    private companion object {
        const val PLS = "http://example.com/listen.pls"
    }
}
