package com.cascadiacollections.sir.core.playback

import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import assertk.assertions.isFalse
import assertk.assertions.isNull
import assertk.assertions.isTrue
import org.junit.Test

/**
 * The playlist parsers, ported case for case from the browser extension's
 * `test/playlist.test.mjs` (shoutkit-browser-extension#287) so both clients read the same
 * files the same way. The fixtures under `src/test/resources/playlists` are the extension's,
 * byte for byte (CRLF and BOM included; see the `.gitattributes` beside them).
 */
class StreamPlaylistsTest {

    // --- detection ---

    @Test
    fun `names playlists by extension, ignoring query and case`() {
        assertThat(StreamPlaylists.formatFromUrl("http://a.example/listen.pls")).isEqualTo(PlaylistFormat.PLS)
        assertThat(StreamPlaylists.formatFromUrl("http://a.example/LIVE.M3U?x=1")).isEqualTo(PlaylistFormat.M3U)
        assertThat(StreamPlaylists.formatFromUrl("http://a.example/s.xspf#x")).isEqualTo(PlaylistFormat.XSPF)
        assertThat(StreamPlaylists.formatFromUrl("http://a.example/s.asx")).isEqualTo(PlaylistFormat.ASX)
        assertThat(StreamPlaylists.formatFromUrl("http://a.example/s.wax")).isEqualTo(PlaylistFormat.ASX)
        assertThat(StreamPlaylists.formatFromUrl("http://a.example/s.wvx")).isEqualTo(PlaylistFormat.ASX)
        assertThat(StreamPlaylists.formatFromUrl("http://a.example/s.mp3")).isNull()
        assertThat(StreamPlaylists.formatFromUrl("http://a.example/pls")).isNull()
        assertThat(StreamPlaylists.formatFromUrl("http://a.example/x?f=a.pls")).isNull()
        // HLS is not a list here: the player opens it with its HLS source.
        assertThat(StreamPlaylists.formatFromUrl("http://a.example/live.m3u8")).isNull()
    }

    @Test
    fun `hostnames are not mistaken for playlist extensions when URL parsing fails`() {
        assertThat(StreamPlaylists.formatFromUrl("http://bad host.pls")).isNull()
        assertThat(StreamPlaylists.formatFromUrl("http://bad host.pls?x=1")).isNull()
        assertThat(StreamPlaylists.formatFromUrl("http://user:pass@bad host.m3u#frag")).isNull()
        assertThat(StreamPlaylists.formatFromUrl("https://[invalid.xspf")).isNull()
        assertThat(StreamPlaylists.formatFromUrl("http://a{b}.asx")).isNull()
        assertThat(StreamPlaylists.formatFromUrl("http://example.com/a b/listen.pls?x=1"))
            .isEqualTo(PlaylistFormat.PLS)
    }

    @Test
    fun `names playlists by Content-Type`() {
        assertThat(StreamPlaylists.formatFromContentType("audio/x-scpls")).isEqualTo(PlaylistFormat.PLS)
        assertThat(StreamPlaylists.formatFromContentType("Audio/X-MpegURL; charset=utf-8"))
            .isEqualTo(PlaylistFormat.M3U)
        assertThat(StreamPlaylists.formatFromContentType("application/xspf+xml")).isEqualTo(PlaylistFormat.XSPF)
        assertThat(StreamPlaylists.formatFromContentType("video/x-ms-asf")).isEqualTo(PlaylistFormat.ASX)
        assertThat(StreamPlaylists.formatFromContentType("audio/mpeg")).isNull()
        assertThat(StreamPlaylists.formatFromContentType(null)).isNull()
    }

    @Test
    fun `tells media types from playlist and page types`() {
        assertThat(StreamPlaylists.isMediaContentType("audio/mpeg")).isTrue()
        assertThat(StreamPlaylists.isMediaContentType("application/ogg")).isTrue()
        assertThat(StreamPlaylists.isMediaContentType("audio/x-mpegurl")).isFalse()
        assertThat(StreamPlaylists.isMediaContentType("video/x-ms-asf")).isFalse()
        assertThat(StreamPlaylists.isMediaContentType("text/plain")).isFalse()
        assertThat(StreamPlaylists.isMediaContentType(null)).isFalse()
        assertThat(StreamPlaylists.isHtmlContentType("Text/HTML; charset=utf-8")).isTrue()
    }

    @Test
    fun `reads the format from the body, not the name`() {
        assertThat(PlaylistParsers.sniffFormat("[playlist]\nFile1=x")).isEqualTo(PlaylistFormat.PLS)
        assertThat(PlaylistParsers.sniffFormat("\uFEFF  #EXTM3U\n")).isEqualTo(PlaylistFormat.M3U)
        assertThat(PlaylistParsers.sniffFormat("<asx version=\"3.0\">")).isEqualTo(PlaylistFormat.ASX)
        assertThat(PlaylistParsers.sniffFormat("<?xml?><playlist>")).isEqualTo(PlaylistFormat.XSPF)
        assertThat(PlaylistParsers.sniffFormat("File1=http://x")).isEqualTo(PlaylistFormat.PLS)
        assertThat(PlaylistParsers.sniffFormat("http://x")).isEqualTo(PlaylistFormat.M3U)
    }

    @Test
    fun `a line starting with a PLS header is not enough to discard a plain URL list`() {
        val body = "[playlist] Station links\r\nhttps://radio.example/live"

        assertThat(StreamPlaylists.entries(body, BASE).urls).containsExactly("https://radio.example/live")
    }

    @Test
    fun `recognizes a complete PLS header without file keys`() {
        assertThat(PlaylistParsers.sniffFormat("\uFEFF\r\n  [PlayList] \t\r\nNumberOfEntries=0"))
            .isEqualTo(PlaylistFormat.PLS)
    }

    @Test
    fun `recognizes a PLS header after leading semicolon comments during playback`() {
        val body = "\uFEFF\r\n  ; Exported from an <asx> playlist\r\n[PlayList]\r\nFile1=https://radio.example/live"

        assertThat(StreamPlaylists.entries(body, BASE).urls).containsExactly("https://radio.example/live")
    }

    // --- PLS ---

    @Test
    fun `reads a SomaFM playlist in order`() {
        assertThat(PlaylistParsers.parsePls(fixture("somafm-groovesalad.pls"))).containsExactly(
            "https://ice1.somafm.com/groovesalad-128-mp3",
            "https://ice2.somafm.com/groovesalad-128-mp3",
            "https://ice4.somafm.com/groovesalad-128-mp3",
            "https://ice5.somafm.com/groovesalad-128-mp3",
            "https://ice6.somafm.com/groovesalad-128-mp3"
        )
    }

    @Test
    fun `reads mixed-case keys, CRLF, and out-of-order numbers`() {
        assertThat(PlaylistParsers.parsePls(fixture("shoutcast-tunein.pls"))).containsExactly(
            "http://203.0.113.10:8000/;stream.nsv",
            "http://203.0.113.20:8010/stream",
            "http://203.0.113.30:8000/"
        )
    }

    @Test
    fun `ignores titles, lengths and blank entries`() {
        assertThat(PlaylistParsers.parsePls("[playlist]\nTitle1=http://not.example/\nFile1=\nFile2= x "))
            .containsExactly("x")
    }

    @Test
    fun `PLS playback uses only entries in the playlist section`() {
        val body = """
            File1=https://radio.example/preamble
            [metadata]
            File1=https://radio.example/preview
            [PlayList]
            File2=https://radio.example/backup
            File1=https://radio.example/live
            [archive]
            File1=https://radio.example/old
        """.trimIndent()
        val entries = StreamPlaylists.entries(body, "https://radio.example/listen.pls")
        assertThat(entries.urls).containsExactly("https://radio.example/live", "https://radio.example/backup")
    }

    @Test
    fun `PLS playback accepts headerless files but ignores files with only unrelated sections`() {
        assertThat(PlaylistParsers.parsePls("File1=https://radio.example/live"))
            .containsExactly("https://radio.example/live")
        assertThat(PlaylistParsers.parsePls("[archive]\nFile1=https://radio.example/old")).isEmpty()
    }

    // --- M3U ---

    @Test
    fun `reads a one-line playlist`() {
        assertThat(PlaylistParsers.parseM3u(fixture("radiofeeds.m3u")))
            .containsExactly("http://stream.live.vc.bbcmedia.co.uk/bbc_radio_fourfm")
    }

    @Test
    fun `reads extended M3U with a BOM, CRLF and comments`() {
        assertThat(PlaylistParsers.parseM3u(fixture("extended.m3u"))).containsExactly(
            "https://stream.radio.example.net/examplefm.aac",
            "http://backup.radio.example.net:8000/examplefm",
            "mms://legacy.radio.example.net/examplefm"
        )
    }

    @Test
    fun `tells real HLS from a plain M3U saved as m3u8`() {
        assertThat(PlaylistParsers.isHls(fixture("bbc-hls-master.m3u8"))).isTrue()
        assertThat(PlaylistParsers.isHls(fixture("icecast-mount.m3u8"))).isFalse()
        assertThat(PlaylistParsers.isHls(fixture("extended.m3u"))).isFalse()
        assertThat(PlaylistParsers.isHls("#EXTM3U\r\n  #ext-x-version:3\r\n")).isTrue()
        assertThat(PlaylistParsers.isHls("\uFEFF#EXT-X-VERSION:3\nsegment1.ts")).isTrue()
        assertThat(StreamPlaylists.entries("\uFEFF#EXT-X-VERSION:3\nsegment1.ts", BASE))
            .isEqualTo(PlaylistEntries(isHls = true, urls = emptyList()))
    }

    // --- XSPF ---

    @Test
    fun `reads an Icecast mount's tracks, not the playlist's own location`() {
        assertThat(PlaylistParsers.parseXspf(fixture("icecast-mount.xspf"))).containsExactly(
            "http://icecast.example.org:8000/jazz-cafe.ogg?type=live&quality=high",
            "https://cdn.example.org/jazz-cafe.mp3?a=1&b=2"
        )
    }

    @Test
    fun `expands no DTD entity`() {
        assertThat(PlaylistParsers.parseXspf(fixture("xxe.xspf"))).containsExactly(
            "&xxe;",
            "&lol2;",
            "file:///etc/passwd",
            "https://safe.example.org/live.mp3"
        )
        assertThat(StreamPlaylists.entries(fixture("xxe.xspf"), "https://pl.example/x.xspf").urls)
            .containsExactly("https://safe.example.org/live.mp3")
    }

    @Test
    fun `decodes only predefined and numeric entities`() {
        assertThat(PlaylistParsers.decodeXmlText("a&amp;b&#233;&#x41;&lt;&nbsp;&#0;&#xD800;"))
            .isEqualTo("a&béA<&nbsp;&#0;&#xD800;")
        assertThat(PlaylistParsers.decodeXmlText("&#x1F4FB;&#99999999;")).isEqualTo("📻&#99999999;")
    }

    @Test
    fun `stops at an unclosed location`() {
        assertThat(PlaylistParsers.parseXspf("<trackList><location>http://a.example/1</location><location>x"))
            .containsExactly("http://a.example/1")
    }

    @Test
    fun `self-closing trackList ignores playlist-level location and CDATA entries are trimmed`() {
        val emptyTrackList = """
            <?xml version="1.0" encoding="UTF-8"?>
            <playlist version="1" xmlns="http://xspf.org/ns/0/">
              <location>https://example.org/playlist.xspf</location>
              <trackList/>
            </playlist>
        """.trimIndent()
        assertThat(PlaylistParsers.parseXspf(emptyTrackList)).isEmpty()

        val paddedCdata = """
            <playlist version="1">
              <trackList>
                <track><location><![CDATA[  https://stream.example.org/live.mp3  ]]></location></track>
                <track><location><![CDATA[   ]]></location></track>
              </trackList>
            </playlist>
        """.trimIndent()
        assertThat(PlaylistParsers.parseXspf(paddedCdata))
            .containsExactly("https://stream.example.org/live.mp3")
    }

    @Test
    fun `skips self-closing location tags and ignores playlist-level location after trackList`() {
        val selfClosingLocations = """
            <playlist version="1" xmlns="http://xspf.org/ns/0/">
              <trackList>
                <track><location /></track>
                <track><location xml:lang="en"/></track>
                <track><location>https://stream.example.org/live.mp3</location></track>
              </trackList>
            </playlist>
        """.trimIndent()
        assertThat(PlaylistParsers.parseXspf(selfClosingLocations))
            .containsExactly("https://stream.example.org/live.mp3")

        val trailingPlaylistLocation = """
            <playlist version="1" xmlns="http://xspf.org/ns/0/">
              <trackList>
                <track><location>https://stream.example.org/live.mp3</location></track>
              </trackList>
              <location>https://example.org/playlist.xspf</location>
            </playlist>
        """.trimIndent()
        assertThat(PlaylistParsers.parseXspf(trailingPlaylistLocation))
            .containsExactly("https://stream.example.org/live.mp3")

        val selfClosingTrackListBeforeLocation = """
            <playlist version="1" xmlns="http://xspf.org/ns/0/">
              <trackList />
              <location>https://example.org/playlist.xspf</location>
            </playlist>
        """.trimIndent()
        assertThat(PlaylistParsers.parseXspf(selfClosingTrackListBeforeLocation)).isEmpty()
    }

    // --- ASX ---

    @Test
    fun `reads REF and ENTRYREF in any case, skipping comments`() {
        assertThat(PlaylistParsers.parseAsx(fixture("windows-media.asx"))).containsExactly(
            "mms://wm.example.com/classical",
            "http://wm.example.com/classical?MSWMExt=.asf&id=7",
            "http://wm2.example.com/classical",
            "http://wm.example.com/more.asx"
        )
    }

    @Test
    fun `reads ASX tags as the extension's expression does`() {
        // A tag start inside a matched tag is not a tag; a tag whose attributes run past
        // 2000 characters is skipped, and the next one is still read.
        val nested = "<ref href=\"https://outer.example/y\" title=\"<ref href=https://inner.example/x\">"
        assertThat(PlaylistParsers.parseAsx(nested)).containsExactly("https://outer.example/y")
        val long = "<ref href=\"https://a.example/1\" " + "x".repeat(2100) + ">" +
            "<REF HREF=https://b.example/2>"
        assertThat(PlaylistParsers.parseAsx(long)).containsExactly("https://b.example/2")
        assertThat(PlaylistParsers.parseAsx("<ref href=\"https://a.example/unclosed\"")).isEmpty()
    }

    @Test
    fun `keeps only http(s) entries`() {
        assertThat(StreamPlaylists.entries(fixture("windows-media.asx"), "http://wm.example.com/x.asx").urls)
            .containsExactly(
                "http://wm.example.com/classical?MSWMExt=.asf&id=7",
                "http://wm2.example.com/classical",
                "http://wm.example.com/more.asx"
            )
    }

    // --- entries ---

    @Test
    fun `applies the stream URL rules`() {
        assertThat(StreamPlaylists.entryUrl("https://a.example/s", BASE)).isEqualTo("https://a.example/s")
        for (refused in listOf(
            "file:///etc/passwd",
            "data:audio/mpeg;base64,AAAA",
            "javascript:alert(1)",
            "JaVaScRiPt:alert(1)",
            "http://user:pw@a.example/s",
            "mms://a.example/s",
            "rtsp://a.example/s",
            "content://media/s",
            "http://"
        )) {
            assertThat(StreamPlaylists.entryUrl(refused, BASE), refused).isNull()
        }
    }

    @Test
    fun `resolves relative paths against the playlist only when they look like paths`() {
        assertThat(StreamPlaylists.entryUrl("stream.mp3", BASE)).isEqualTo("https://radio.example/playlists/stream.mp3")
        assertThat(StreamPlaylists.entryUrl("/live", BASE)).isEqualTo("https://radio.example/live")
        assertThat(StreamPlaylists.entryUrl("../up", BASE)).isEqualTo("https://radio.example/up")
        assertThat(StreamPlaylists.entryUrl("//cdn.example/live", BASE)).isEqualTo("https://cdn.example/live")
        for (refused in listOf("&xxe;", "File1=http://a.example/", "<html>", "two words", "?q=1", "a b")) {
            assertThat(StreamPlaylists.entryUrl(refused, BASE), refused).isNull()
        }
    }

    @Test
    fun `refuses hosts whose punycode form does not parse again`() {
        // Nightly fuzz finds (2026-12-17): OkHttp parses these, but not the URL it prints for them.
        for (refused in listOf("http://stream.live.vc.bbc\uFFFDediaom_frouf", "https://\uFFFDl(/")) {
            assertThat(StreamPlaylists.entryUrl(refused, BASE), refused).isNull()
        }
        val body = "http://stream.live.vc.bbc\uFFFDediaom_frouf\nhttps://a.example/s"
        assertThat(StreamPlaylists.entries(body, BASE).urls).containsExactly("https://a.example/s")
    }

    /**
     * StationUrlRulesFuzzTest: OkHttp read the first two as the host after the colon and
     * decoded the escape into `a.example`; the add-station field and a backup refuse them.
     */
    @Test
    fun `holds an absolute entry to the station address rule as written`() {
        for (refused in listOf(
            "http:///stream",
            "http:ice.example",
            "http://%41.example/x",
            "https://xn--a.example/live",
            "http://:%90:@ice.example/live",
            "http://[fe80::1%25en0]:8000/live"
        )) {
            assertThat(StreamPlaylists.entryUrl(refused, BASE), refused).isNull()
        }
        assertThat(StreamPlaylists.entryUrl("https://xn--bcher-kva.example/live", BASE))
            .isEqualTo("https://xn--bcher-kva.example/live")
    }

    @Test
    fun `refuses overlong entries`() {
        val long = "https://a.example/" + "a".repeat(StreamPlaylists.MAX_ENTRY_LENGTH)
        assertThat(StreamPlaylists.entryUrl(long, BASE)).isNull()
    }

    @Test
    fun `drops duplicates and refuses HLS bodies`() {
        assertThat(StreamPlaylists.entries("http://a.example/1\nhttp://a.example/1\nhttp://a.example/2", BASE))
            .isEqualTo(PlaylistEntries(isHls = false, urls = listOf("http://a.example/1", "http://a.example/2")))
        assertThat(StreamPlaylists.entries(fixture("bbc-hls-master.m3u8"), BASE))
            .isEqualTo(PlaylistEntries(isHls = true, urls = emptyList()))
    }

    @Test
    fun `keeps at most a hundred entries from one body`() {
        val body = (1..500).joinToString("\n") { "https://a.example/$it" }
        assertThat(StreamPlaylists.entries(body, BASE).urls.size).isEqualTo(StreamPlaylists.MAX_PARSED_ENTRIES)
    }

    @Test
    fun `an HTML error page yields nothing`() {
        assertThat(StreamPlaylists.entries("<html><body>404 Not Found</body></html>", BASE).urls).isEmpty()
    }

    private companion object {
        const val BASE = "https://radio.example/playlists/live.m3u"
    }
}

/** A playlist fixture from `src/test/resources/playlists`, decoded as UTF-8 byte for byte. */
internal fun fixture(name: String): String =
    checkNotNull(StreamPlaylistsTest::class.java.getResourceAsStream("/playlists/$name")) { "Missing fixture $name" }
        .use { String(it.readBytes(), Charsets.UTF_8) }
