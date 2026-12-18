package com.cascadiacollections.sir.okhttp.streaming

import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isLessThanOrEqualTo
import assertk.assertions.isTrue
import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import okhttp3.Call
import okhttp3.ConnectionSpec
import okhttp3.EventListener
import okhttp3.Handshake
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.AfterClass
import org.junit.Test

/**
 * What a HEAD warm-up costs against the servers stations really run on, measured with real
 * sockets: the audio bytes each server writes before the client closes the connection, or within
 * [OBSERVE_MS] of the warm-up finishing if it never does; then whether the stream's own GET
 * reuses the warm connection and succeeds.
 *
 * "Before" is the warm-up as it was (`execute().use { }` on the streaming client); "after" is
 * [StationConnectionPrewarmer]. The table is written to `build/reports/prewarm-head-bytes.md`.
 */
class HeadWarmupBytesTest {

    @Test
    fun `a server that implements HEAD sends no audio and its warm connection is reused`() {
        val after = measure(FakeStreamServer.Behavior.CORRECT_HEAD, fixed = true)

        assertThat(after.warmupBytes).isEqualTo(0L)
        assertThat(after.getSucceeded).isTrue()
        assertThat(after.connections).isEqualTo(1)
    }

    @Test
    fun `SHOUTcast v1 answering HEAD with audio stops at the headers and the stream still plays`() {
        val after = measure(FakeStreamServer.Behavior.SHOUTCAST_V1, fixed = true)

        // Whatever left the server before the reset: at most a chunk or two at 1 KiB per 50 ms.
        assertThat(after.warmupBytes).isLessThanOrEqualTo(2L * FakeStreamServer.CHUNK)
        assertThat(after.getSucceeded).isTrue()
    }

    @Test
    fun `Icecast answering HEAD with audio stops at the headers and the stream still plays`() {
        val after = measure(FakeStreamServer.Behavior.ICECAST_STREAMS_HEAD, fixed = true)

        assertThat(after.warmupBytes).isLessThanOrEqualTo(2L * FakeStreamServer.CHUNK)
        assertThat(after.getSucceeded).isTrue()
    }

    @Test
    fun `an Icecast burst-on-connect already in flight is all that is left`() {
        val burst = 64 * 1024
        val after = measure(FakeStreamServer.Behavior.ICECAST_STREAMS_HEAD, fixed = true, burst = burst)

        assertThat(after.warmupBytes).isLessThanOrEqualTo(burst + 2L * FakeStreamServer.CHUNK)
        assertThat(after.getSucceeded).isTrue()
    }

    @Test
    fun `an HTTP 1_1 server answering HEAD with chunked audio is not handed to the stream`() {
        val after = measure(FakeStreamServer.Behavior.HTTP11_STREAMS_HEAD, fixed = true)

        // The probe listens for 250 ms, at 1 KiB per 50 ms.
        assertThat(after.warmupBytes).isLessThanOrEqualTo(8L * FakeStreamServer.CHUNK)
        assertThat(after.getSucceeded).isTrue()
    }

    @Test
    fun `a server that closes after HEAD leaves nothing stale in the pool`() {
        val after = measure(FakeStreamServer.Behavior.ICECAST_HEAD_THEN_CLOSE, fixed = true)

        assertThat(after.warmupBytes).isEqualTo(0L)
        assertThat(after.getSucceeded).isTrue()
    }

    @Test
    fun `a TLS connection warmed by HEAD is reused by the stream with one handshake`() {
        val certificate = HeldCertificate.Builder().addSubjectAlternativeName("localhost").build()
        val serverCerts = HandshakeCertificates.Builder().heldCertificate(certificate).build()
        val clientCerts = HandshakeCertificates.Builder().addTrustedCertificate(certificate.certificate).build()
        val handshakes = AtomicInteger()

        FakeStreamServer(
            FakeStreamServer.Behavior.CORRECT_HEAD,
            tls = serverCerts.sslContext().serverSocketFactory
        ).use { server ->
            val client = streamingClient(
                listener = object : EventListener() {
                    override fun secureConnectEnd(call: Call, handshake: Handshake?) {
                        handshakes.incrementAndGet()
                    }
                }
            ).newBuilder()
                .sslSocketFactory(clientCerts.sslSocketFactory(), clientCerts.trustManager)
                .build()
            StationConnectionPrewarmer(client, conditions = { UNMETERED }, execute = { it() })
                .prewarm(listOf(server.url()))

            client.newCall(Request.Builder().url(server.url()).build()).execute().use { it.body.bytes() }

            assertThat(handshakes.get()).isEqualTo(1)
            assertThat(server.connections.get()).isEqualTo(1)
        }
    }

    @Test
    fun `cancelling a warm-up once it is connected leaves nothing in the pool`() {
        // The alternative to HEAD: connect, then cancel before any request is written. OkHttp
        // closes the socket of a cancelled call, so the stream has to connect again.
        FakeStreamServer(FakeStreamServer.Behavior.CORRECT_HEAD).use { server ->
            val client = streamingClient()
            val canceller = client.newBuilder().eventListener(
                object : EventListener() {
                    override fun connectEnd(
                        call: Call,
                        inetSocketAddress: InetSocketAddress,
                        proxy: Proxy,
                        protocol: okhttp3.Protocol?
                    ) = call.cancel()
                }
            ).build()
            val head = Request.Builder().url(server.url()).head().build()
            val _ = runCatching { canceller.newCall(head).execute().close() }

            client.newCall(Request.Builder().url(server.url()).build()).execute().use { it.body.bytes() }

            // The GET went out on a second connection: the cancelled one was not pooled.
            assertThat(server.awaitResponse("GET")).isEqualTo("GET 2")
            assertThat(server.connections.get()).isEqualTo(2)
            assertThat(server.bodyBytes.get()).isEqualTo(FakeStreamServer.SHORT_BODY.toLong())
        }
    }

    @Test
    fun `before and after table`() {
        val cases = FakeStreamServer.Behavior.entries.map { it to 0 } +
            (FakeStreamServer.Behavior.ICECAST_STREAMS_HEAD to 64 * 1024)
        cases.forEach { (behavior, burst) ->
            val before = measure(behavior, fixed = false, burst)
            rows += Row(behavior, burst, before, after = measure(behavior, fixed = true, burst))
        }
    }

    data class Outcome(val warmupBytes: Long, val getSucceeded: Boolean, val getError: String?, val connections: Int)

    data class Row(val behavior: FakeStreamServer.Behavior, val burst: Int, val before: Outcome, val after: Outcome)

    private fun measure(behavior: FakeStreamServer.Behavior, fixed: Boolean, burst: Int = 0): Outcome =
        FakeStreamServer(behavior, burstBytes = burst).use { server ->
            val client = streamingClient()
            if (fixed) {
                StationConnectionPrewarmer(client, conditions = { UNMETERED }, execute = { it() })
                    .prewarm(listOf(server.url()))
            } else {
                legacyWarmup(client, server.url())
            }
            Thread.sleep(OBSERVE_MS)
            val warmupBytes = server.bodyBytes.get()

            // The stream's own request: read a little audio, as the player would start to.
            val get = runCatching {
                client.newCall(Request.Builder().url(server.url()).build()).execute().use { response ->
                    check(response.isSuccessful) { "HTTP ${response.code}" }
                    response.body.source().require(FIRST_READ)
                }
            }
            Outcome(
                warmupBytes = warmupBytes,
                getSucceeded = get.isSuccess,
                getError = get.exceptionOrNull()?.let { "${it::class.simpleName}: ${it.message?.take(60)}" },
                connections = server.connections.get()
            )
        }

    /** The warm-up as it was before this change. */
    private fun legacyWarmup(client: OkHttpClient, url: String) {
        val _ = runCatching { client.newCall(Request.Builder().url(url).head().build()).execute().use { } }
    }

    private fun streamingClient(listener: EventListener? = null): OkHttpClient = StreamingHttpClientFactory.newBuilder()
        .connectionSpecs(listOf(ConnectionSpec.MODERN_TLS, ConnectionSpec.CLEARTEXT))
        // The real client reads for 30 s; a stuck GET only needs to be seen failing here.
        .readTimeout(GET_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .dns { listOf(InetAddress.getLoopbackAddress()) }
        .apply { if (listener != null) eventListener(listener) }
        .build()

    companion object {
        private const val OBSERVE_MS = 2_000L
        private const val FIRST_READ = 1_024L
        private const val GET_TIMEOUT_SECONDS = 5L
        private val UNMETERED = PrewarmConditions(NetworkCost.UNMETERED, DataSaver.DISABLED, powerSave = false)
        private val rows = mutableListOf<Row>()

        @JvmStatic
        @AfterClass
        fun writeTable() {
            if (rows.isEmpty()) return
            val table = buildString {
                appendLine(
                    "| Server | Before: audio bytes in ${OBSERVE_MS / 1000} s | Before: stream GET " +
                        "| After: audio bytes | After: stream GET |"
                )
                appendLine("|---|---|---|---|---|")
                rows.forEach { row ->
                    val name = row.behavior.label + if (row.burst > 0) ", ${row.burst / 1024} KiB burst" else ""
                    append("| $name | ${row.before.warmupBytes} | ${row.before.describe()} ")
                    appendLine("| ${row.after.warmupBytes} | ${row.after.describe()} |")
                }
            }
            File("build/reports").mkdirs()
            File("build/reports/prewarm-head-bytes.md").writeText(table)
        }

        private fun Outcome.describe(): String =
            (if (getSucceeded) "ok" else "FAILED ($getError)") + ", $connections connection(s)"
    }
}
