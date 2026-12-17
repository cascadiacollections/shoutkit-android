package com.cascadiacollections.sir.okhttp.streaming

import assertk.assertThat
import assertk.assertions.isEqualTo
import java.net.InetAddress
import okhttp3.ConnectionSpec
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Test

class ConnectionReuseRecorderTest {

    private var now = 1_000L
    private val recorder = ConnectionReuseRecorder(nowMs = { now })
    private val unmetered = PrewarmConditions(NetworkCost.UNMETERED, DataSaver.DISABLED, powerSave = false)

    @Test
    fun `a stream on a cold host opens a new connection`() {
        FakeStreamServer(FakeStreamServer.Behavior.CORRECT_HEAD).use { server ->
            get(client(), server.url())

            assertThat(recorder.warmthSince(now, server.url())).isEqualTo(ConnectionWarmth.NEW)
        }
    }

    @Test
    fun `a stream after a warm-up reuses its connection`() {
        FakeStreamServer(FakeStreamServer.Behavior.CORRECT_HEAD).use { server ->
            val client = client()
            StationConnectionPrewarmer(client, conditions = { unmetered }, execute = { it() })
                .prewarm(listOf(server.url()))
            now += 500
            val requestedAt = now
            get(client, server.url())

            assertThat(recorder.warmthSince(requestedAt, server.url())).isEqualTo(ConnectionWarmth.REUSED)
            assertThat(server.connections.get()).isEqualTo(1)
        }
    }

    @Test
    fun `only connections made since the request count, and only for its host`() {
        FakeStreamServer(FakeStreamServer.Behavior.CORRECT_HEAD).use { server ->
            get(client(), server.url())
            now += 1

            assertThat(recorder.warmthSince(now, server.url())).isEqualTo(ConnectionWarmth.NONE)
            assertThat(recorder.warmthSince(0, "http://other.example:${server.port}/"))
                .isEqualTo(ConnectionWarmth.NONE)
            assertThat(recorder.warmthSince(0, "not a url")).isEqualTo(ConnectionWarmth.NONE)
            assertThat(recorder.warmthSince(0, null)).isEqualTo(ConnectionWarmth.NONE)
        }
    }

    @Test
    fun `warm-ups themselves are not recorded`() {
        FakeStreamServer(FakeStreamServer.Behavior.CORRECT_HEAD).use { server ->
            StationConnectionPrewarmer(client(), conditions = { unmetered }, execute = { it() })
                .prewarm(listOf(server.url()))

            assertThat(recorder.warmthSince(0, server.url())).isEqualTo(ConnectionWarmth.NONE)
        }
    }

    private fun get(client: OkHttpClient, url: String) {
        client.newCall(Request.Builder().url(url).build()).execute().use { it.body.bytes() }
    }

    private fun client(): OkHttpClient = StreamingHttpClientFactory.newBuilder()
        .connectionSpecs(listOf(ConnectionSpec.MODERN_TLS, ConnectionSpec.CLEARTEXT))
        .dns { listOf(InetAddress.getLoopbackAddress()) }
        .eventListenerFactory(recorder)
        .build()
}
