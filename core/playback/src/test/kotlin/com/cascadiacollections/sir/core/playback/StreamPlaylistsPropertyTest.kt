package com.cascadiacollections.sir.core.playback

import assertk.assertThat
import assertk.assertions.isBetween
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import assertk.assertions.isLessThan
import assertk.assertions.isLessThanOrEqualTo
import assertk.assertions.isTrue
import kotlin.random.Random
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Test

/**
 * Seeded property tests, after the extension's fast-check suite (shoutkit-browser-extension#287):
 * bodies built from every format's tokens and the things a hostile server might send, a fixed
 * seed per property so a failure replays exactly. `PLAYLIST_RUNS` raises the run count
 * (default 500); `PLAYLIST_SEED` picks another seed.
 */
class StreamPlaylistsPropertyTest {

    private val runs = System.getenv("PLAYLIST_RUNS")?.toIntOrNull() ?: DEFAULT_RUNS
    private val seed = System.getenv("PLAYLIST_SEED")?.toLongOrNull() ?: DEFAULT_SEED

    private fun forAll(salt: Int, check: (Random, Int) -> Unit) {
        val random = Random(seed + salt)
        repeat(runs) { run ->
            try {
                check(random, run)
            } catch (error: AssertionError) {
                throw AssertionError("Run $run of seed ${seed + salt}: ${error.message}", error)
            }
        }
    }

    @Test
    fun `parsers never throw and return non-empty entries`() = forAll(salt = 1) { random, _ ->
        val text = hostileBody(random)
        for (format in PlaylistFormat.entries) {
            for (entry in PlaylistParsers.parse(text, format)) {
                assertThat(entry.isNotEmpty(), "$format entry in ${text.quoted()}").isTrue()
            }
        }
        assertThat(PlaylistParsers.parsePls(text).all { it == it.trim() }, "PLS trimmed").isTrue()
        assertThat(PlaylistParsers.parseM3u(text).all { it == it.trim() }, "M3U trimmed").isTrue()
    }

    @Test
    fun `only playable, credential-free http(s) URLs come out`() = forAll(salt = 2) { random, _ ->
        val text = hostileBody(random)
        val (isHls, urls) = StreamPlaylists.entries(text, BASE)
        if (isHls) assertThat(urls).isEmpty()
        assertThat(urls.size).isLessThanOrEqualTo(StreamPlaylists.MAX_PARSED_ENTRIES)
        assertThat(urls.toSet().size, "deduplicated").isEqualTo(urls.size)
        for (url in urls) {
            val parsed = url.toHttpUrl()
            assertThat(parsed.scheme in setOf("http", "https"), url).isTrue()
            assertThat(parsed.username + parsed.password, url).isEmpty()
            assertThat(url.length).isLessThanOrEqualTo(StreamPlaylists.MAX_ENTRY_LENGTH)
            assertThat(StreamPlaylists.isPlayableStreamUrl(url), url).isTrue()
        }
    }

    @Test
    fun `a BOM and CRLF line endings change nothing`() = forAll(salt = 3) { random, _ ->
        // Short enough that CRLF keeps it inside the 1 KiB the format is sniffed from.
        val text = hostileBody(random).replace("\r", "").removePrefix(BOM).take(SNIFF_SAFE_CHARS)
        val plain = StreamPlaylists.entries(text, BASE)
        assertThat(StreamPlaylists.entries(BOM + text, BASE), "with a BOM").isEqualTo(plain)
        assertThat(StreamPlaylists.entries(text.replace("\n", "\r\n"), BASE), "with CRLF").isEqualTo(plain)
    }

    @Test
    fun `round-trips generated playlists in every format`() = forAll(salt = 4) { random, _ ->
        val urls = List(random.nextInt(1, MAX_ROUND_TRIP_URLS + 1)) { webUrl(random) }
        val numbered = urls.mapIndexed { i, url -> "File${i + 1}=$url" }
        val pls = (listOf("[playlist]", "NumberOfEntries=${urls.size}") + numbered).joinToString("\r\n")
        val m3u = (listOf("#EXTM3U") + urls.flatMap { listOf("#EXTINF:-1,x", it) }).joinToString("\n")
        val xspf = "<playlist><trackList>" +
            urls.joinToString("") { "<track><location>${xml(it)}</location></track>" } +
            "</trackList></playlist>"
        val asx = "<asx>" + urls.joinToString("") { "<entry><ref href=\"${xml(it)}\"/></entry>" } + "</asx>"
        assertThat(PlaylistParsers.parsePls(pls)).isEqualTo(urls)
        assertThat(PlaylistParsers.parseM3u(m3u)).isEqualTo(urls)
        assertThat(PlaylistParsers.parseXspf(xspf)).isEqualTo(urls)
        assertThat(PlaylistParsers.parseAsx(asx)).isEqualTo(urls)
        for ((format, text) in listOf(
            PlaylistFormat.PLS to pls,
            PlaylistFormat.M3U to m3u,
            PlaylistFormat.XSPF to xspf,
            PlaylistFormat.ASX to asx
        )) {
            assertThat(PlaylistParsers.sniffFormat(text), text).isEqualTo(format)
            assertThat(StreamPlaylists.entries(text, BASE).urls, text).isEqualTo(urls.distinct())
        }
    }

    @Test
    fun `parse a capped body of adversarial repeats in bounded time`() {
        val patterns = listOf(
            "<ref ",
            "<location>",
            "<location ",
            "<!--",
            "<trackList",
            "File1=",
            "&#x1;",
            "#EXT-X-",
            "a".repeat(31) + "\n",
            "\r",
            "<asx <ref href=",
            "https://a.example/\n"
        )
        // Warm the regex engine and JIT once, so the first pattern is not charged for it.
        StreamPlaylists.entries(patterns.joinToString(""), BASE)
        for (pattern in patterns) {
            val text = pattern.repeat(StreamPlaylists.MAX_BYTES / pattern.length + 1).take(StreamPlaylists.MAX_BYTES)
            for (format in PlaylistFormat.entries) {
                val started = System.nanoTime()
                PlaylistParsers.parse(text, format)
                assertThat(elapsedMs(started), "$format on ${pattern.quoted()}").isLessThan(MAX_PARSE_MS)
            }
            val started = System.nanoTime()
            StreamPlaylists.entries(text, BASE)
            assertThat(elapsedMs(started), "entries on ${pattern.quoted()}").isLessThan(MAX_PARSE_MS)
        }
    }

    @Test
    fun `resolution over any network stays within its limits`() = forAll(salt = 5) { random, _ ->
        val routes = randomNetwork(random)
        val requests = mutableListOf<String>()
        val resolver = PlaylistResolver({ url, _ ->
            requests += url
            routes[url] ?: PlaylistResponse.Unreachable
        })
        val url = listOf("https://pl.example/top.pls", "https://pl.example/top.m3u").random(random)
        val result = resolver.resolve(url)
        if (result is PlaylistResolution.Streams) checkStreams(result.endpoints, routes)
        assertThat(requests.size).isLessThanOrEqualTo(1 + PlaylistResolver.MAX_ENTRIES)
    }

    private fun randomNetwork(random: Random): Map<String, PlaylistResponse> =
        ROUTE_URLS.filter { random.nextBoolean() }.associateWith { url ->
            when (random.nextInt(RESPONSE_KINDS)) {
                0 -> PlaylistResponse.Media

                1 -> PlaylistResponse.TooLarge

                2 -> PlaylistResponse.Unreachable

                else -> PlaylistResponse.Body(
                    hostileBody(random),
                    if (random.nextBoolean()) url else ROUTE_URLS.random(random)
                )
            }
        }

    private fun checkStreams(endpoints: List<StreamEndpoint>, routes: Map<String, PlaylistResponse>) {
        assertThat(endpoints.size).isBetween(1, PlaylistResolver.MAX_ENTRIES)
        for (endpoint in endpoints) {
            assertThat(StreamPlaylists.isPlayableStreamUrl(endpoint.url), endpoint.url).isTrue()
            // A playlist is only played as such when its server answered it with audio or HLS.
            val kind = StreamEndpoints.classify(endpoint.url)
            if (kind == StreamUrlKind.PLAYLIST) assertThat(endpoint.url in routes, endpoint.url).isTrue()
            if (endpoint.isHls) assertThat(kind == StreamUrlKind.HLS || endpoint.url in routes).isTrue()
        }
    }

    private fun hostileBody(random: Random): String = when (random.nextInt(3)) {
        0 -> randomString(random, random.nextInt(MAX_RANDOM_CHARS), unicode = false)

        1 -> randomString(random, random.nextInt(MAX_RANDOM_CHARS / 2), unicode = true)

        else -> buildString {
            repeat(random.nextInt(MAX_TOKENS)) {
                val noise = random.nextInt(4) == 0
                append(if (noise) randomString(random, random.nextInt(8), unicode = false) else TOKENS.random(random))
            }
        }
    }

    private fun randomString(random: Random, length: Int, unicode: Boolean): String = buildString {
        repeat(length) {
            if (unicode && random.nextInt(4) == 0) {
                appendCodePoint(random.nextInt(0x80, 0x10FFFF).takeUnless { it in 0xD800..0xDFFF } ?: 0x2028)
            } else {
                append(random.nextInt(0, 0x80).toChar())
            }
        }
    }

    private fun webUrl(random: Random): String {
        val labels = List(random.nextInt(1, 3)) { randomLabel(random) }
        val host = labels.joinToString(".") + "." + listOf("com", "org", "fm").random(random)
        val port = if (random.nextInt(4) == 0) ":${random.nextInt(1, 65536)}" else ""
        val path = List(random.nextInt(0, 4)) { randomLabel(random) }.joinToString("/")
        val query = if (random.nextBoolean()) "?a=${randomLabel(random)}&b=${random.nextInt(100)}" else ""
        return "${listOf("http", "https").random(random)}://$host$port/$path$query".toHttpUrl().toString()
    }

    private fun randomLabel(random: Random): String =
        List(random.nextInt(1, 10)) { LABEL_CHARS.random(random) }.joinToString("")

    private fun xml(value: String) = value.replace("&", "&amp;").replace("<", "&lt;").replace("\"", "&quot;")

    private fun String.quoted(): String = "\"" + take(QUOTE_CHARS).replace("\n", "\\n").replace("\r", "\\r") + "\""

    private fun elapsedMs(startedNanos: Long): Long = (System.nanoTime() - startedNanos) / NANOS_PER_MILLI

    private companion object {
        const val DEFAULT_RUNS = 500
        const val DEFAULT_SEED = 287L
        const val BASE = "https://pl.example/dir/list.m3u"
        const val BOM = "\uFEFF"
        const val MAX_RANDOM_CHARS = 400
        const val MAX_TOKENS = 120
        const val MAX_ROUND_TRIP_URLS = 8
        const val MAX_PARSE_MS = 500L
        const val RESPONSE_KINDS = 6
        const val QUOTE_CHARS = 40
        const val SNIFF_SAFE_CHARS = 500
        const val NANOS_PER_MILLI = 1_000_000L
        const val LABEL_CHARS = "abcdefghijklmnopqrstuvwxyz0123456789-"

        val ROUTE_URLS = listOf(
            "https://pl.example/top.pls",
            "https://c.example/next.pls",
            "https://pl.example/dir/next.pls",
            "https://pl.example/top.m3u",
            "https://pl.example/dir/list.m3u"
        )

        // Pieces of every format, plus what a hostile server might send.
        val TOKENS = listOf(
            "[playlist]", "[Playlist]\r\n", "File1=", "FILE2=", "file10=", "Title1=", "#EXTM3U\n", "#EXTINF:-1,",
            "#EXT-X-STREAM-INF:", "<asx>", "<ref href=\"", "<REF HREF=", "<entryref href='", "<playlist>",
            "<trackList>", "<location>", "</location>", "<![CDATA[", "]]>", "<!--", "-->", "&amp;", "&#x", "&#",
            "&xxe;", "\"", "'", ">", "/>", "\n", "\r\n", "\r", " ", "\u0000", BOM, "http://a.example/s",
            "https://b.example/live.mp3", "https://c.example/next.pls", "http://user:pw@d.example/",
            "file:///etc/passwd", "data:audio/mpeg;base64,AA", "javascript:alert(1)", "mms://e.example/",
            "//f.example/x", "../up", "?q=1", "stream.mp3", "next.pls", "live.m3u8", "\u2028", "\u00A0"
        )
    }
}
