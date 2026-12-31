package com.cascadiacollections.sir.core.persistence

import assertk.assertThat
import assertk.assertions.contains
import assertk.assertions.containsExactly
import assertk.assertions.hasSize
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import assertk.assertions.isNull
import com.cascadiacollections.sir.core.model.Station
import org.junit.Test

class PlaylistCodecTest {

    @Test
    fun `parses a well-formed M3U playlist`() {
        val text = """
            #EXTM3U
            #EXTINF:-1,Station A
            https://example.com/a
            #EXTINF:-1,Station B
            https://example.com/b
        """.trimIndent()

        val stations = PlaylistCodec.parseM3u(text)

        assertThat(stations.map { it.name }).containsExactly("Station A", "Station B")
        assertThat(stations.map { it.url })
            .containsExactly("https://example.com/a", "https://example.com/b")
    }

    @Test
    fun `M3U import does not save HLS media segments as stations`() {
        val text = """
            #EXTM3U
            #EXT-X-TARGETDURATION:6
            #EXTINF:6,
            https://example.com/segment-1.aac
            #EXTINF:6,
            https://example.com/segment-2.aac
        """.trimIndent()

        assertThat(PlaylistCodec.parseM3u(text)).isEmpty()
    }

    @Test
    fun `M3U import does not save HLS variants but accepts a station with an HLS URL`() {
        val url = "https://example.com/live.m3u8"
        val master = "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=64000\n$url"
        val stations = "#EXTM3U\n#EXTINF:-1,Live Radio\n$url"

        assertThat(PlaylistCodec.parseM3u(master)).isEmpty()
        assertThat(PlaylistCodec.parseM3u(stations).map { it.url }).containsExactly(url)
    }

    @Test
    fun `M3U titles start after commas in quoted EXTINF attributes`() {
        val text = """
            #EXTM3U
            #EXTINF:-1 tvg-name="Radio, One" group-title="Jazz, Soul",Radio One, Live
            https://example.com/a
            #EXTINF:-1 tvg-name="Radio, Two",
            https://example.com/radio-two
        """.trimIndent()

        val stations = PlaylistCodec.parseM3u(text)

        assertThat(stations.map { it.name }).containsExactly("Radio One, Live", "radio-two")
    }

    @Test
    fun `M3U entries without EXTINF fall back to the URL's last path segment`() {
        val text = "#EXTM3U\nhttps://example.com/stream-a"

        val stations = PlaylistCodec.parseM3u(text)

        assertThat(stations.single().name).isEqualTo("stream-a")
    }

    @Test
    fun `M3U parsing ignores blank lines and unrelated comments`() {
        val text = """
            #EXTM3U

            #PLAYLIST:My Playlist
            #EXTINF:-1,Station A
            https://example.com/a
        """.trimIndent()

        assertThat(PlaylistCodec.parseM3u(text)).hasSize(1)
    }

    @Test
    fun `M3U titles do not carry over from skipped entries`() {
        val text = """
            #EXTM3U
            #EXTINF:120,Local recording
            recordings/show.mp3
            https://example.com/live
            #EXTINF:-1,Named station

            # A comment between the title and the URL
            https://example.com/other
        """.trimIndent()

        assertThat(PlaylistCodec.parseM3u(text).map { it.name }).containsExactly("live", "Named station")
    }

    @Test
    fun `parses a well-formed PLS playlist regardless of entry order`() {
        val text = """
            [playlist]
            NumberOfEntries=2
            Title1=Station A
            File1=https://example.com/a
            File2=https://example.com/b
            Title2=Station B
            Version=2
        """.trimIndent()

        val stations = PlaylistCodec.parsePls(text)

        assertThat(stations.map { it.name }).containsExactly("Station A", "Station B")
        assertThat(stations.map { it.url })
            .containsExactly("https://example.com/a", "https://example.com/b")
    }

    @Test
    fun `PLS import reads entries only from the playlist section`() {
        val text = """
            [metadata]
            Title1=Unrelated title
            File3=https://example.com/metadata
            [Playlist]
            File1=https://example.com/live
            Title1=Live Station
            [archive]
            File1=https://example.com/archived
            File2=https://example.com/extra
            Title1=Archived Station
        """.trimIndent()

        val stations = PlaylistCodec.parsePls(text)

        assertThat(PlaylistCodec.looksLikePls(text)).isEqualTo(true)
        assertThat(stations.map { it.url }).containsExactly("https://example.com/live")
        assertThat(stations.map { it.name }).containsExactly("Live Station")
    }

    @Test
    fun `PLS import still accepts a sectionless file`() {
        val text = "File1=https://example.com/live\nTitle1=Live Station"

        assertThat(PlaylistCodec.parsePls(text).single().name).isEqualTo("Live Station")
    }

    @Test
    fun `PLS entries without a title fall back to the URL's last path segment`() {
        val text = "[playlist]\nFile1=https://example.com/stream-a\n"

        assertThat(PlaylistCodec.parsePls(text).single().name).isEqualTo("stream-a")
    }

    @Test
    fun `playlist fallback names ignore slashes in the query and fragment`() {
        val withQuery = "https://example.com/stream-a?mount=/live/mobile"
        val withFragment = "https://example.com/stream-b#player/live"

        val m3u = PlaylistCodec.parseM3u("#EXTM3U\n$withQuery")
        val pls = PlaylistCodec.parsePls("[playlist]\nFile1=$withFragment")

        assertThat(m3u.single().name).isEqualTo("stream-a")
        assertThat(m3u.single().url).isEqualTo(withQuery)
        assertThat(pls.single().name).isEqualTo("stream-b")
        assertThat(pls.single().url).isEqualTo(withFragment)
    }

    @Test
    fun `untitled playlist entries ignore trailing slashes in the stream path`() {
        val stream = "https://example.com/radio/live//?quality=high"
        val root = "https://example.com/"

        val m3u = PlaylistCodec.parseM3u("#EXTM3U\n$stream\n$root")
        val pls = PlaylistCodec.parsePls("[playlist]\nFile1=$stream\nFile2=$root")

        for (stations in listOf(m3u, pls)) {
            assertThat(stations.map { it.name }).containsExactly("live", root)
            assertThat(stations.map { it.url }).containsExactly(stream, root)
        }
    }

    @Test
    fun `PLS parsing accepts whitespace around equals in File and Title entries`() {
        val text = """
            [playlist]
            File1 = https://example.com/a
            Title1 = Station A
            File2	=	https://example.com/b
            Title2	=	Station B
        """.trimIndent()

        val stations = PlaylistCodec.parsePls(text)

        assertThat(stations.map { it.name }).containsExactly("Station A", "Station B")
        assertThat(stations.map { it.url })
            .containsExactly("https://example.com/a", "https://example.com/b")
    }

    @Test
    fun `imported stations get a stable id derived from the URL`() {
        val first = PlaylistCodec.parseM3u("https://example.com/a").single()
        val second = PlaylistCodec.parseM3u("#EXTINF:-1,Renamed\nhttps://example.com/a").single()

        assertThat(second.id).isEqualTo(first.id)
        assertThat(first.id).contains("https://example.com/a")
    }

    @Test
    fun `blank input parses to no stations`() {
        assertThat(PlaylistCodec.parseM3u("")).isEmpty()
        assertThat(PlaylistCodec.parsePls("")).isEmpty()
    }

    @Test
    fun `toM3u round trips through parseM3u`() {
        val stations = listOf(
            Station(id = "a", name = "Station A", url = "https://example.com/a"),
            Station(id = "b", name = "Station B", url = "https://example.com/b")
        )

        val roundTripped = PlaylistCodec.parseM3u(PlaylistCodec.toM3u(stations))

        assertThat(roundTripped.map { it.name }).isEqualTo(stations.map { it.name })
        assertThat(roundTripped.map { it.url }).isEqualTo(stations.map { it.url })
    }

    @Test
    fun `toM3u keeps a name with line breaks on one line`() {
        val stations = listOf(
            Station(id = "a", name = "Jazz\nhttp://injected.example/\r\nFM", url = "https://example.com/a"),
            Station(id = "b", name = "Station B", url = "https://example.com/b")
        )

        val roundTripped = PlaylistCodec.parseM3u(PlaylistCodec.toM3u(stations))

        assertThat(roundTripped.map { it.url }).isEqualTo(stations.map { it.url })
        assertThat(roundTripped.map { it.name }).containsExactly("Jazz http://injected.example/ FM", "Station B")
    }

    @Test
    fun `normalizeStreamUrl trims and keeps an explicit http or https scheme`() {
        assertThat(PlaylistCodec.normalizeStreamUrl("  http://radio.example.com:8000/live \n"))
            .isEqualTo("http://radio.example.com:8000/live")
        assertThat(PlaylistCodec.normalizeStreamUrl("HTTPS://radio.example.com/a.aac"))
            .isEqualTo("HTTPS://radio.example.com/a.aac")
    }

    @Test
    fun `normalizeStreamUrl reads an address without a scheme as https`() {
        assertThat(PlaylistCodec.normalizeStreamUrl("somafm.com/groovesalad.pls"))
            .isEqualTo("https://somafm.com/groovesalad.pls")
    }

    @Test
    fun `normalizeStreamUrl rejects other schemes, blanks and hostless input`() {
        listOf(
            "",
            "   ",
            "ftp://radio.example.com/a.mp3",
            "file:///tmp/a.mp3",
            "https://",
            "http:///path",
            "not a url"
        ).forEach { input ->
            assertThat(PlaylistCodec.normalizeStreamUrl(input), name = input).isNull()
        }
    }

    @Test
    fun `stationForUrl uses the imported id, the given name, and the normalized URL`() {
        val station = PlaylistCodec.stationForUrl(" radio.example.com/live.mp3 ", name = "  Mine ")

        assertThat(station?.id).isEqualTo("imported:https://radio.example.com/live.mp3")
        assertThat(station?.name).isEqualTo("Mine")
        assertThat(station?.url).isEqualTo("https://radio.example.com/live.mp3")
    }

    @Test
    fun `stationForUrl falls back to the host for a blank name`() {
        assertThat(PlaylistCodec.stationForUrl("http://www.radio.example.com:8000/live")?.name)
            .isEqualTo("radio.example.com")
    }

    @Test
    fun `stationForUrl strips a mixed-case www prefix from the fallback name only`() {
        val url = "https://WwW.Radio.example.com:8000/Live"
        val station = PlaylistCodec.stationForUrl(url)

        assertThat(station?.name).isEqualTo("Radio.example.com")
        assertThat(station?.url).isEqualTo(url)
        assertThat(station?.id).isEqualTo("imported:$url")
    }

    @Test
    fun `stationForUrl keeps a host that is nothing but www`() {
        assertThat(PlaylistCodec.stationForUrl("www.")?.name).isEqualTo("www.")
        assertThat(PlaylistCodec.stationForUrl("WwW.")?.name).isEqualTo("WwW.")
    }

    @Test
    fun `stationForUrl matches the id an M3U import gives the same stream`() {
        val imported = PlaylistCodec.parseM3u("#EXTM3U\nhttps://radio.example.com/live").single()

        assertThat(PlaylistCodec.stationForUrl("https://radio.example.com/live")?.id).isEqualTo(imported.id)
    }

    @Test
    fun `stationForUrl is null for an unusable URL`() {
        assertThat(PlaylistCodec.stationForUrl("ftp://radio.example.com/a")).isNull()
    }

    @Test
    fun `M3U parsing skips a leading byte order mark and lines that aren't http(s) URLs`() {
        val text = "\uFEFF#EXTM3U\n#EXTINF:-1,A\nhttps://example.com/a\n" +
            "[playlist]\nFile1=https://example.com/b\nsegment-001.aac\nrtsp://example.com/c\nHTTP://example.com/d\n"

        val stations = PlaylistCodec.parseM3u(text)

        assertThat(stations.map { it.url }).containsExactly("https://example.com/a", "HTTP://example.com/d")
    }

    @Test
    fun `PLS parsing skips a leading byte order mark`() {
        val stations = PlaylistCodec.parsePls("\uFEFF[playlist]\nFile1=https://example.com/a\nTitle1=A\n")

        assertThat(stations.map { it.name }).containsExactly("A")
    }

    @Test
    fun `looksLikePls accepts a leading semicolon comment before the header`() {
        val text = "\uFEFF\n  ; Exported stations\r\n\r\n[playlist]\r\nFile1=https://example.com/a"

        assertThat(PlaylistCodec.looksLikePls(text)).isEqualTo(true)
        assertThat(PlaylistCodec.looksLikePls("; A comment without a header")).isEqualTo(false)
    }

    @Test
    fun `looksLikePls requires a section header first and a playlist section somewhere`() {
        assertThat(PlaylistCodec.looksLikePls("\uFEFF\n  [Playlist]\nFile1=https://example.com/a")).isEqualTo(true)
        assertThat(PlaylistCodec.looksLikePls("#EXTM3U\n[playlist]")).isEqualTo(false)
        assertThat(PlaylistCodec.looksLikePls("[metadata]\nFile1=https://example.com/a")).isEqualTo(false)
        assertThat(PlaylistCodec.looksLikePls("")).isEqualTo(false)
    }

    @Test
    fun `normalizeStreamUrl only counts a scheme at the start`() {
        assertThat(PlaylistCodec.normalizeStreamUrl("radio.example.com/listen?u=https://x"))
            .isEqualTo("https://radio.example.com/listen?u=https://x")
    }

    /** Found by StationUrlRulesFuzzTest: the field read addresses with java.net.URI. */
    @Test
    fun `normalizeStreamUrl takes what a backup and a playlist entry take`() {
        listOf(
            "http://a_b.example/live",
            "https://b\u00FCcher.example/live",
            "http://1.2.3.4.5/"
        ).forEach { input ->
            assertThat(PlaylistCodec.normalizeStreamUrl(input), name = input).isEqualTo(input)
        }
        listOf(
            "http://ice.example:99999/",
            "http://%41.example/x",
            "https://xn--a.example/live",
            "http://[fe80::1%25en0]:8000/live"
        ).forEach { input ->
            assertThat(PlaylistCodec.normalizeStreamUrl(input), name = input).isNull()
        }
        assertThat(PlaylistCodec.stationForUrl("https://b\u00FCcher.example/live")?.name)
            .isEqualTo("b\u00FCcher.example")
    }

    /** Found by StationUrlRulesFuzzTest: a PLS import kept any `FileN=` value at all. */
    @Test
    fun `imported files keep only addresses the add-station field takes`() {
        val pls = "[playlist]\nFile1=file:///sdcard/a.mp3\nFile2=ftp://ice.example/a\nFile3=http:ice.example\n" +
            "File4=https://xn--a.example/live\nFile5=http://%41.example/\nFile6=https://ice.example/live\n"
        assertThat(PlaylistCodec.parsePls(pls).map { it.url }).containsExactly("https://ice.example/live")

        val m3u = "#EXTM3U\nhttp://xn--/stream\nhttps://radio\uFF0Fexample/live\nhttp://1.\uFEFF/live\n" +
            "http://ice.example\\x\nhttps://ice.example/live\n"
        assertThat(PlaylistCodec.parseM3u(m3u).map { it.url }).containsExactly("https://ice.example/live")
    }
}
