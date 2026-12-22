package com.cascadiacollections.sir.okhttp.streaming

import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.containsExactlyInAnyOrder
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import assertk.assertions.isFalse
import assertk.assertions.isTrue
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Test

class StationConnectionPrewarmerTest {

    private val unmetered = PrewarmConditions(NetworkCost.UNMETERED, DataSaver.DISABLED, powerSave = false)

    @Test
    fun `prewarms at most two distinct hosts with HEAD requests`() {
        val requests = CopyOnWriteArrayList<String>()
        val client = testClient { request -> requests += "${request.method} ${request.url.host}" }

        prewarmer(client).prewarm(
            listOf(
                "https://first.example/live",
                "https://first.example/other",
                "https://second.example/live",
                "https://third.example/live"
            )
        )

        assertThat(requests).containsExactlyInAnyOrder("HEAD first.example", "HEAD second.example")
    }

    @Test
    fun `does not prewarm in power save mode`() {
        val requests = CopyOnWriteArrayList<String>()
        val client = testClient { request -> requests += request.url.host }

        val result = prewarmer(client, conditions = unmetered.copy(powerSave = true))
            .prewarm(listOf("https://first.example/live"))

        assertThat(requests).isEmpty()
        assertThat(result.decision).isEqualTo(PrewarmDecision.SKIP_POWER_SAVE)
    }

    @Test
    fun `does not prewarm speculatively on a metered network`() {
        val requests = CopyOnWriteArrayList<String>()
        val client = testClient { request -> requests += request.url.host }

        val result = prewarmer(client, conditions = unmetered.copy(network = NetworkCost.METERED))
            .prewarm(listOf("https://first.example/live"))

        assertThat(requests).isEmpty()
        assertThat(result.decision).isEqualTo(PrewarmDecision.SKIP_METERED)
    }

    @Test
    fun `does not prewarm with no network, which Android reports as metered`() {
        val requests = CopyOnWriteArrayList<String>()
        val client = testClient { request -> requests += request.url.host }

        val noNetwork = NetworkCost.of(hasInternet = false, notMetered = false)
        prewarmer(client, conditions = unmetered.copy(network = noNetwork))
            .prewarm(listOf("https://first.example/live"), WarmupReason.USER_INTENT)

        assertThat(requests).isEmpty()
    }

    @Test
    fun `does not prewarm speculatively when Data Saver restricts the app`() {
        val requests = CopyOnWriteArrayList<String>()
        val client = testClient { request -> requests += request.url.host }

        val result = prewarmer(client, conditions = unmetered.copy(dataSaver = DataSaver.ENABLED))
            .prewarm(listOf("https://first.example/live"))

        assertThat(requests).isEmpty()
        assertThat(result.decision).isEqualTo(PrewarmDecision.SKIP_DATA_SAVER)
    }

    @Test
    fun `a play request may warm its host on a metered network`() {
        val requests = CopyOnWriteArrayList<String>()
        val client = testClient { request -> requests += request.url.host }

        prewarmer(client, conditions = unmetered.copy(network = NetworkCost.METERED))
            .prewarm(listOf("https://first.example/live"), WarmupReason.USER_INTENT)

        assertThat(requests).containsExactly("first.example")
    }

    @Test
    fun `a host is not warmed again within the cooldown`() {
        val requests = CopyOnWriteArrayList<String>()
        val client = testClient { request -> requests += request.url.host }
        var now = 1_000L
        val prewarmer = prewarmer(client, nowMs = { now })
        val urls = listOf("https://first.example/live", "https://second.example/live")

        prewarmer.prewarm(urls)
        now += StationConnectionPrewarmer.DEFAULT_COOLDOWN_MS - 1
        val second = prewarmer.prewarm(urls + "https://first.example/other")
        now += 1
        prewarmer.prewarm(listOf("https://first.example/live"))

        assertThat(second.hosts).isEmpty()
        assertThat(requests.sorted()).containsExactly("first.example", "first.example", "second.example")
    }

    @Test
    fun `a skipped warm-up does not start the cooldown`() {
        val requests = CopyOnWriteArrayList<String>()
        val client = testClient { request -> requests += request.url.host }
        var conditions = unmetered.copy(network = NetworkCost.METERED)
        val prewarmer = prewarmer(client, conditionsProvider = { conditions })

        prewarmer.prewarm(listOf("https://first.example/live"))
        conditions = unmetered
        prewarmer.prewarm(listOf("https://first.example/live"))

        assertThat(requests).containsExactly("first.example")
    }

    @Test
    fun `the warm-ups go out together rather than one after another`() {
        // Each request waits until both have arrived: one at a time, the first would wait out
        // the latch and the second would come only after it.
        val arrived = CountDownLatch(2)
        val overlapped = CopyOnWriteArrayList<Boolean>()
        val client = testClient {
            arrived.countDown()
            overlapped += arrived.await(5, TimeUnit.SECONDS)
        }

        prewarmer(client).prewarm(listOf("https://first.example/live", "https://second.example/live"))

        assertThat(overlapped).containsExactly(true, true)
        assertThat(arrived.count == 0L).isTrue()
    }

    @Test
    fun `isPersistentConnection parses comma-separated and repeated Connection headers`() {
        fun response(protocol: Protocol, vararg connectionHeaders: String): Response = Response.Builder()
            .request(Request.Builder().url("https://first.example/live").head().build())
            .protocol(protocol)
            .code(200)
            .message("OK")
            .apply { connectionHeaders.forEach { addHeader("Connection", it) } }
            .body("".toResponseBody())
            .build()

        assertThat(isPersistentConnection(response(Protocol.HTTP_1_1, "Upgrade, close"))).isFalse()
        assertThat(isPersistentConnection(response(Protocol.HTTP_1_1, "close", "keep-alive"))).isFalse()
        assertThat(isPersistentConnection(response(Protocol.HTTP_1_0, "keep-alive, Upgrade"))).isTrue()
        assertThat(isPersistentConnection(response(Protocol.HTTP_1_0, "keep-alive, close"))).isFalse()
        assertThat(isPersistentConnection(response(Protocol.HTTP_1_0, "close", "keep-alive"))).isFalse()
    }

    private fun prewarmer(
        client: OkHttpClient,
        conditions: PrewarmConditions = unmetered,
        conditionsProvider: () -> PrewarmConditions = { conditions },
        nowMs: () -> Long = { 0L }
    ) = StationConnectionPrewarmer(
        client = client,
        conditions = conditionsProvider,
        nowMs = nowMs,
        execute = { it() }
    )

    private fun testClient(onRequest: (okhttp3.Request) -> Unit): OkHttpClient = OkHttpClient.Builder()
        .addInterceptor { chain ->
            onRequest(chain.request())
            Response.Builder()
                .request(chain.request())
                .protocol(Protocol.HTTP_1_1)
                .code(204)
                .message("No Content")
                .body("".toResponseBody())
                .build()
        }
        .build()
}
