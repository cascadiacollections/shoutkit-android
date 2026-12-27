package com.cascadiacollections.sir.core.directory

import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.hasSize
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import assertk.assertions.isFailure
import assertk.assertions.isInstanceOf
import assertk.assertions.isNotNull
import assertk.assertions.isNull
import assertk.assertions.isSuccess
import assertk.assertions.isTrue
import assertk.assertions.prop
import com.cascadiacollections.sir.core.model.Station
import com.cascadiacollections.sir.core.model.StationQuery
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import kotlin.random.Random
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.Headers
import okhttp3.HttpUrl
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.asResponseBody
import okio.Buffer
import okio.ForwardingSource
import okio.buffer
import org.junit.Test

/**
 * What one volunteer-run mirror can send back, and what the client makes of it: records
 * with missing, null or wrong-typed fields, bodies that are not JSON or never end, and the
 * text people type into search.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class RadioBrowserRobustnessTest {

    private val uuid = "96062a7b-0601-11e8-ae97-52543be04c81"
    private val otherUuid = "11111111-2222-3333-4444-555555555555"

    private fun TestScope.directory(
        transport: FakeTransport,
        mirrors: List<String> = listOf("https://m1.example", "https://m2.example", "https://m3.example"),
        userAgent: String = RadioBrowserDirectory.DEFAULT_USER_AGENT
    ) = directory(transport.client, mirrors, userAgent)

    private fun TestScope.directory(
        client: OkHttpClient,
        mirrors: List<String> = listOf("https://m1.example", "https://m2.example", "https://m3.example"),
        userAgent: String = RadioBrowserDirectory.DEFAULT_USER_AGENT
    ) = RadioBrowserDirectory(
        httpClient = client,
        mirrorProvider = RotatingMirrorProvider(mirrors, shuffle = { it }),
        userAgent = userAgent,
        ioDispatcher = StandardTestDispatcher(testScheduler),
        nanoTime = { testScheduler.currentTime * 1_000_000 }
    )

    private fun record(id: String = uuid, name: String = "Jazz FM", extra: String = "") =
        """{"stationuuid":"$id","name":"$name","url":"https://s.example/$id","bitrate":128,""" +
            """"codec":"MP3"$extra}"""

    // region records

    @Test
    fun `one malformed record does not hide the rest of the page`() = runTest {
        val good = record()
        val body = listOf(
            good,
            // Wrong types and numbers out of range drop only their own record.
            record(otherUuid, "Bad bitrate", extra = ""","bitrate":"fast""""),
            record(otherUuid, "Huge bitrate", extra = ""","bitrate":99999999999"""),
            record(otherUuid, "Fraction", extra = ""","hls":0.5"""),
            "42",
            "null",
            "[]"
        ).joinToString(",", "[", "]")
        val transport = FakeTransport { Reply.Http(body = body) }

        val stations = directory(transport).topStations(10).getOrThrow()

        assertThat(stations.map { it.name }).containsExactly("Jazz FM")
        assertThat(transport.requests).hasSize(1)
    }

    @Test
    fun `null fields read as their defaults`() = runTest {
        val body = """[{"stationuuid":"$uuid","name":"Jazz FM","url":"https://s.example/a",""" +
            """"url_resolved":null,"codec":null,"bitrate":null,"countrycode":null,"tags":null,"hls":null,""" +
            """"favicon":null,"geo_lat":null}]"""
        val transport = FakeTransport { Reply.Http(body = body) }

        val station = directory(transport).topStations(10).getOrThrow().single()

        assertThat(station).isEqualTo(Station(id = uuid, name = "Jazz FM", url = "https://s.example/a"))
        assertThat(station.streamUrl).isEqualTo("https://s.example/a")
    }

    @Test
    fun `listings leave out records with no name or no id`() = runTest {
        // radio-browser really lists stations named only spaces (seen in /json/stations/bycodec).
        val body = listOf(
            record(name = "    "),
            record(id = "", name = "No id"),
            """{"name":"Missing id","url":"https://s.example/x"}""",
            record(otherUuid, "Kept")
        ).joinToString(",", "[", "]")
        val transport = FakeTransport { Reply.Http(body = body) }

        val stations = directory(transport).search(StationQuery("x")).getOrThrow()

        assertThat(stations.map { it.name }).containsExactly("Kept")
    }

    @Test
    fun `a lookup still finds a saved station whose name went blank`() = runTest {
        val transport = FakeTransport { Reply.Http(body = "[" + record(name = "   ") + "]") }

        val station = directory(transport).getStation(uuid).getOrThrow()

        assertThat(station).isNotNull().prop(Station::id).isEqualTo(uuid)
    }

    @Test
    fun `records whose stream address a backup would refuse are left out`() = runTest {
        // Each could be played and saved as a favourite, whose backup then did not restore.
        val refused = listOf(
            "https://xn--a.example/live", // punycode that does not decode
            "http://%41.example/live", // a percent escape in the host
            "http:///live", // no host as written; OkHttp reads `live` as one
            "http:live.example/x", // no authority
            "ftp://s.example/live",
            "https://s.example/a b", // white space
            "https://[fe80::1%25en0]/" // an IPv6 zone, which OkHttp cannot open
        )
        val kept = listOf("https://s.example/kept", "https://xn--bcher-kva.example/kept", "http://u:p@s.example/")
        val urls = refused + kept
        val ids = urls.indices.map { "00000000-0000-0000-0000-%012d".format(it) }
        val records = urls.zip(ids) { url, id ->
            """{"stationuuid":"$id","name":"Station $id","url":${JsonPrimitive(url)}}"""
        }
        // A good `url` does not rescue a refused `url_resolved`: that is the address played.
        val resolved = """{"stationuuid":"$otherUuid","name":"Resolved","url":"https://s.example/r",""" +
            """"url_resolved":"https://xn--a.example/r"}"""
        val transport = FakeTransport { Reply.Http(body = (records + resolved).joinToString(",", "[", "]")) }
        val directory = directory(transport)

        val stations = directory.topStations(100).getOrThrow()
        val lookup = directory.getStations(ids + otherUuid).getOrThrow()

        assertThat(stations.map { it.streamUrl }).containsExactly(*kept.toTypedArray())
        assertThat(lookup.map { it.streamUrl }).containsExactly(*kept.toTypedArray())
    }

    @Test
    fun `padded stream urls are trimmed and a blank resolved url falls back`() = runTest {
        val body = """[{"stationuuid":"$uuid","name":"A","url":" https://s.example/a ",""" +
            """"url_resolved":"\t https://cdn.example/a.aac \n"},""" +
            """{"stationuuid":"$otherUuid","name":"B","url":"https://s.example/b","url_resolved":"  "}]"""
        val transport = FakeTransport { Reply.Http(body = body) }

        val stations = directory(transport).topStations(10).getOrThrow()

        assertThat(stations.map { it.streamUrl })
            .containsExactly("https://cdn.example/a.aac", "https://s.example/b")
        assertThat(stations.first().url).isEqualTo("https://s.example/a")
    }

    @Test
    fun `JSON that is not an array fails once without failing over`() = runTest {
        val transport = FakeTransport { Reply.Http(body = """{"error":"bad request"}""") }

        assertThat(directory(transport).topStations(10)).isFailure().isInstanceOf<SerializationException>()
        assertThat(transport.requests).hasSize(1)
    }

    // endregion

    // region broken mirrors

    @Test
    fun `an HTML page served with 200 fails over to the next mirror`() = runTest {
        val transport = FakeTransport { url ->
            if (url.host == "m1.example") {
                Reply.Http(body = "<html><body>Welcome to nginx!</body></html>")
            } else {
                Reply.Http(body = "[" + record() + "]")
            }
        }

        val stations = directory(transport).topStations(10).getOrThrow()

        assertThat(stations).hasSize(1)
        assertThat(transport.urls.map { it.host }).containsExactly("m1.example", "m2.example")
    }

    @Test
    fun `an HTML tag list fails over too`() = runTest {
        val transport = FakeTransport { url ->
            if (url.host == "m1.example") Reply.Http(body = "Service temporarily unavailable") else Reply.Http()
        }

        assertThat(directory(transport).topTags(10)).isSuccess()
        assertThat(transport.requests).hasSize(2)
    }

    @Test
    fun `a JSON response with a leading BOM after whitespace or a duplicate BOM still parses`() = runTest {
        val bodies = listOf(
            " \uFEFF[" + record() + "]",
            "\uFEFF\uFEFF[" + record() + "]"
        )
        for (body in bodies) {
            val transport = FakeTransport { Reply.Http(body = body) }
            val stations = directory(transport).topStations(10).getOrThrow()
            assertThat(stations.map { it.name }).containsExactly("Jazz FM")
            assertThat(transport.requests).hasSize(1)
        }
    }

    @Test
    fun `a body past the size cap is not read and fails over`() = runTest {
        var bytesServed = 0L
        val endless = object : Interceptor {
            override fun intercept(chain: Interceptor.Chain): Response {
                val request = chain.request()
                val body = if (request.url.host == "m1.example") {
                    // "[" and then spaces: a mirror that never finishes its answer.
                    object : ForwardingSource(Buffer()) {
                        override fun read(sink: Buffer, byteCount: Long): Long {
                            // Ends eventually, so a client that reads it all fails rather than hangs.
                            if (bytesServed >= 3 * RadioBrowserDirectory.MAX_BODY_BYTES) return -1
                            val n = minOf(byteCount, 8_192L)
                            val chunk = " ".repeat(n.toInt())
                            sink.writeUtf8(if (bytesServed == 0L) "[" + chunk.drop(1) else chunk)
                            bytesServed += n
                            return n
                        }
                    }.buffer().asResponseBody()
                } else {
                    Buffer().writeUtf8("[" + record() + "]").asResponseBody()
                }
                return Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("ok")
                    .body(body).build()
            }
        }
        val client = OkHttpClient.Builder().addInterceptor(endless).build()

        val stations = directory(client).topStations(10).getOrThrow()

        assertThat(stations).hasSize(1)
        assertThat(bytesServed <= RadioBrowserDirectory.MAX_BODY_BYTES + 16_384, "read $bytesServed bytes").isTrue()
    }

    @Test
    fun `a body just under the cap is still read`() = runTest {
        val padding = " ".repeat((RadioBrowserDirectory.MAX_BODY_BYTES - 1_000).toInt())
        val transport = FakeTransport { Reply.Http(body = "[" + record() + "]" + padding) }

        assertThat(directory(transport).topStations(10).getOrThrow()).hasSize(1)
        assertThat(transport.requests).hasSize(1)
    }

    @Test
    fun `the last attempt reaches the last resort behind a longer list of dead mirrors`() = runTest {
        // DiscoveringMirrorProvider puts the round-robin host last. With more discovered
        // mirrors than attempts, failover used to stop before reaching it.
        val dead = (1..4).map { "https://dead$it.example" }
        val transport = FakeTransport { url ->
            if (url.host == "all.example") {
                Reply.Http(body = "[" + record() + "]")
            } else {
                Reply.Fail(UnknownHostException())
            }
        }

        val stations = directory(transport, mirrors = dead + "https://all.example").topStations(10).getOrThrow()

        assertThat(stations).hasSize(1)
        assertThat(transport.urls.map { it.host }).containsExactly("dead1.example", "dead2.example", "all.example")
    }

    @Test
    fun `every mirror down is one failure after the bounded attempts`() = runTest {
        val transport = FakeTransport { Reply.Fail(SocketTimeoutException("timeout")) }

        val result = directory(transport).search(StationQuery("jazz"))

        assertThat(result).isFailure().isInstanceOf<SocketTimeoutException>()
        assertThat(transport.requests).hasSize(RetryPolicy.DEFAULT_MAX_ATTEMPTS)
    }

    // endregion

    // region requests

    @Test
    fun `a lookup by anything but a radio-browser uuid makes no request`() = runTest {
        val transport = FakeTransport { Reply.Http(body = "[" + record() + "]") }
        val directory = directory(transport)

        // `..` as a path segment would climb from byuuid to the whole station list.
        for (id in listOf("..", ".", "curated-kexp", "imported:https://x.example/s", "a/b", "  ")) {
            assertThat(directory.getStation(id).getOrThrow(), id).isNull()
        }
        assertThat(transport.requests).isEmpty()
    }

    @Test
    fun `the app sends its own version in the user agent`() = runTest {
        val transport = FakeTransport()

        directory(transport, userAgent = RadioBrowserDirectory.userAgent("1.4.0")).topStations(5)

        assertThat(transport.requests.single().header("User-Agent"))
            .isEqualTo("SIR-Android/1.4.0 (+https://github.com/cascadiacollections/shoutkit-android)")
    }

    @Test
    fun `a version that is not a plain token is cleaned`() {
        val suffix = " (+https://github.com/cascadiacollections/shoutkit-android)"
        assertThat(RadioBrowserDirectory.userAgent("1.5.0-rc1 (dev)/é")).isEqualTo("SIR-Android/1.5.0-rc1dev$suffix")
        assertThat(RadioBrowserDirectory.userAgent(" ")).isEqualTo("SIR-Android/0$suffix")
        // Whatever the version, OkHttp accepts the header.
        Headers.headersOf("User-Agent", RadioBrowserDirectory.userAgent("ünïcødé\n1.0"))
    }

    /**
     * Seeded: any text a listener types (scripts, emoji, URL syntax, padding) reaches the
     * server as exactly the trimmed text, in one query parameter, and nothing else in the
     * request changes.
     */
    @Test
    fun `search text of any kind arrives intact as one name parameter`() = runTest {
        val transport = FakeTransport()
        val directory = directory(transport)
        val random = Random(SEED)

        repeat(CASES) { case ->
            val text = randomQuery(random)
            transport.requests.clear()

            directory.search(StationQuery(text))

            val query = StationQuery(text)
            if (query.isBlank) {
                assertThat(transport.requests, "case $case").isEmpty()
                return@repeat
            }
            val url: HttpUrl = transport.urls.single()
            assertThat(url.queryParameterValues("name"), "case $case: $text").containsExactly(query.normalizedText)
            assertThat(url.encodedPath).isEqualTo("/json/stations/search")
            assertThat(url.queryParameterNames).isEqualTo(setOf("name", "order", "reverse", "limit", "hidebroken"))
        }
    }

    @Test
    fun `reserved characters in a tag stay inside the tagList parameter`() = runTest {
        val transport = FakeTransport()

        directory(transport).stationsByTag("R&B #1 + soul=yes?", 10)

        assertThat(transport.urls.single().queryParameter("tagList")).isEqualTo("r&b #1 + soul=yes?")
        assertThat(transport.urls.single().queryParameter("limit")).isEqualTo("10")
    }

    // endregion

    // region clicks

    @Test
    fun `a rate-limited click is tried once more elsewhere, then given up`() = runTest {
        val transport = FakeTransport { Reply.Http(code = 429) }

        val result = directory(transport).reportClick(uuid)

        assertThat(result).isFailure().isInstanceOf<HttpStatusException>().prop(HttpStatusException::code)
            .isEqualTo(429)
        assertThat(transport.requests).hasSize(RetryPolicy.DEFAULT_MAX_ATTEMPTS)
        // Never more than the backoff between those attempts: it must not hold anything up.
        assertThat(testScheduler.currentTime).isEqualTo(350L + 700L)
    }

    @Test
    fun `a click answered with an error page still counts as reported`() = runTest {
        // The click is the side effect; whatever body the mirror sends with its 200 is ignored.
        val transport = FakeTransport { Reply.Http(body = "<html>ok</html>") }

        assertThat(directory(transport).reportClick(uuid)).isSuccess()
        assertThat(transport.requests).hasSize(1)
    }

    @Test
    fun `a click that timed out is not repeated`() = runTest {
        val transport = FakeTransport { Reply.Fail(SocketTimeoutException()) }

        assertThat(directory(transport).reportClick(uuid)).isFailure()
        assertThat(transport.requests).hasSize(1)
    }

    @Test
    fun `click failures from IO are IOExceptions`() = runTest {
        val transport = FakeTransport { Reply.Fail(IOException("reset")) }

        assertThat(directory(transport).reportClick(uuid)).isFailure().isInstanceOf<IOException>()
    }

    // endregion

    private fun randomQuery(random: Random): String {
        val pools = listOf(
            "abcxyz ABC 0189",
            "&=?#+%/;:@,!$'()*[]{}|\\^`\"<>~",
            " \t\n\r　 ",
            "éüßçñøåÆŒ",
            "日本語ラジオ中文电台한국어",
            "عربيעברית",
            "🎵📻🇩🇪" // 🎵📻🇩🇪 as surrogate pairs
        )
        val length = random.nextInt(0, 24)
        return buildString {
            while (this.length < length) {
                val pool = pools[random.nextInt(pools.size)]
                val i = random.nextInt(pool.length)
                // Keep surrogate pairs whole: a lone half is not text anyone can type.
                if (pool[i].isHighSurrogate()) {
                    append(pool, i, i + 2)
                } else if (pool[i].isLowSurrogate()) {
                    append(pool, i - 1, i + 1)
                } else {
                    append(pool[i])
                }
            }
        }
    }

    private companion object {
        const val SEED = 20_261_215
        val CASES = System.getenv("DIRECTORY_PROPERTY_CASES")?.toIntOrNull() ?: 2_000
    }
}
