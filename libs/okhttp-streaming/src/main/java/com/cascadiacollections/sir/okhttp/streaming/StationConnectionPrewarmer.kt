package com.cascadiacollections.sir.okhttp.streaming

import android.os.Process
import java.io.IOException
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response

/**
 * Opens short-lived HEAD requests to likely stream hosts so their DNS, TCP and TLS are ready for
 * playback: the stream's GET then reuses the pooled connection. Callers opt in explicitly; this
 * class never prewarms by default.
 *
 * Each call is gated by [policy] on [conditions] (network cost, Data Saver, battery saver), see
 * [WarmupReason] for how a speculative warm-up differs from one the listener asked for. A host
 * warmed in the last [cooldownMs] is not warmed again (an idle TLS connection is still in the
 * pool), and the hosts that are warmed go out together, in parallel, so the radio wakes once.
 *
 * A HEAD costs no audio on a server that implements it. SHOUTcast v1 (`ICY 200 OK`) and many
 * Icecast setups answer HEAD like GET, though, with an HTTP/1.0 response that streams audio
 * until the connection closes. OkHttp reads no body for HEAD, so it used to put that socket in
 * the pool with the audio still arriving behind it: the server kept sending into the receive
 * window for as long as the pool kept the connection (5 minutes), and the stream's own GET,
 * reusing it, read audio where its status line should be and failed. Such a response can never
 * be reused anyway (HTTP/1.0 without keep-alive closes after its body), so its socket is closed
 * as soon as the headers arrive: DNS and the TLS session stay warm, and the audio stops at
 * whatever was already in flight. An HTTP/1.1 server that streams in answer to HEAD is caught by
 * listening briefly after the headers ([NonPersistentConnectionCloser]); before, the stream's GET
 * reused that connection and failed. `HeadWarmupBytesTest` measures each case against a local
 * server.
 *
 * @param client HTTP client whose connection pool and DNS cache are warmed.
 * @param conditions Reads the device state the policy decides on, at each call.
 * @param policy Decides whether a warm-up may run.
 * @param nowMs Monotonic clock, in milliseconds, for the cooldown.
 * @param cooldownMs How long a warmed host is left alone.
 * @param execute Background dispatcher the warm-ups run on.
 */
class StationConnectionPrewarmer(
    client: OkHttpClient,
    private val conditions: () -> PrewarmConditions,
    private val policy: PrewarmPolicy = PrewarmPolicy.Default,
    private val nowMs: () -> Long = { System.nanoTime() / NANOS_PER_MILLI },
    private val cooldownMs: Long = DEFAULT_COOLDOWN_MS,
    private val execute: ((() -> Unit) -> Unit) = ::runInBackground
) {
    // Shares the pool, DNS and dispatcher of [client]: newBuilder() copies them, and the
    // connection Address only depends on settings left unchanged, so the stream reuses what
    // this warms.
    private val warmupClient = client.newBuilder()
        .addNetworkInterceptor(NonPersistentConnectionCloser)
        .callTimeout(WARMUP_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .build()

    private val lastWarmedAt = HashMap<String, Long>()

    /** What a [prewarm] call did: the policy's decision and the hosts it warmed. */
    data class Result(val decision: PrewarmDecision, val hosts: List<String>)

    /**
     * Issues HEAD requests, all at once, to up to two distinct hosts from [streamUrls] that were
     * not warmed in the last [cooldownMs], if the policy allows a warm-up for [reason].
     */
    fun prewarm(streamUrls: Iterable<String>, reason: WarmupReason = WarmupReason.SPECULATIVE): Result {
        val decision = policy.decide(reason, conditions())
        val urls = if (decision.allowed) dueHosts(streamUrls) else emptyList()
        if (urls.isNotEmpty()) execute { warmTogether(urls) }
        return Result(decision, urls.map(::hostKey))
    }

    /** Up to [MAX_HOSTS] distinct hosts, less those warmed within the cooldown; marks them warmed. */
    private fun dueHosts(streamUrls: Iterable<String>): List<HttpUrl> {
        val candidates = streamUrls.asSequence()
            .mapNotNull { it.toHttpUrlOrNull() }
            .distinctBy(::hostKey)
            .take(MAX_HOSTS)
            .toList()
        return synchronized(lastWarmedAt) {
            val now = nowMs()
            candidates.filter { url ->
                val last = lastWarmedAt[hostKey(url)]
                (last == null || now - last >= cooldownMs).also { due ->
                    if (due) lastWarmedAt[hostKey(url)] = now
                }
            }
        }
    }

    private fun warmTogether(urls: List<HttpUrl>) {
        val done = CountDownLatch(urls.size)
        urls.forEach { url ->
            warmupClient.newCall(Request.Builder().url(url).head().build()).enqueue(
                object : Callback {
                    // Best-effort: a failed warm-up must not surface.
                    override fun onFailure(call: Call, e: IOException) = done.countDown()

                    override fun onResponse(call: Call, response: Response) {
                        response.close()
                        done.countDown()
                    }
                }
            )
        }
        // Holds the background task until the burst is over, so callers that run it inline
        // (tests) see every warm-up finished.
        val _ = done.await(WARMUP_TIMEOUT_SECONDS, TimeUnit.SECONDS)
    }

    companion object {
        /** An idle TLS connection outlives this comfortably in the pool (5 minutes). */
        const val DEFAULT_COOLDOWN_MS = 60_000L

        private const val MAX_HOSTS = 2
        private const val WARMUP_TIMEOUT_SECONDS = 15L
        private const val NANOS_PER_MILLI = 1_000_000L

        internal fun hostKey(url: HttpUrl): String = "${url.scheme}://${url.host}:${url.port}"

        private fun runInBackground(task: () -> Unit) {
            Thread {
                Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
                task()
            }.start()
        }
    }
}

/**
 * Whether a connection can carry another request after [response] (to a HEAD) completes. HTTP/1.0,
 * which is what OkHttp reports for SHOUTcast's `ICY 200 OK` too, is only persistent with an explicit
 * `Connection: keep-alive`; a streaming server's HTTP/1.0 response never is, and follows its
 * headers with audio until the socket closes. `Connection: close` ends any HTTP/1.x connection.
 */
internal fun isPersistentConnection(response: Response): Boolean {
    val tokens = response.headers("Connection")
        .asSequence()
        .flatMap { it.splitToSequence(',') }
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .toList()
    return when {
        tokens.any { it.equals("close", ignoreCase = true) } -> false
        response.protocol == Protocol.HTTP_1_0 -> tokens.any { it.equals("keep-alive", ignoreCase = true) }
        else -> true
    }
}

/**
 * Closes the socket of a warm-up whose connection cannot be reused, before anything reads past its
 * headers, so a server streaming audio in answer to HEAD stops and the pool drops the connection
 * (a closed socket fails OkHttp's health check) instead of handing it to the stream.
 *
 * An HTTP/1.1 server that ignores HEAD looks persistent from its headers alone, and is worse than
 * an HTTP/1.0 one: its chunked audio sits in the pooled socket, and the stream's GET reads a chunk
 * size where its status line should be ("Unexpected status line: 400") and fails. So an HTTP/1.x
 * connection that looks reusable is also listened to for [PROBE_MS]: a server that implements
 * HEAD sends nothing more, one that streams sends its next audio within a frame or two.
 */
internal object NonPersistentConnectionCloser : Interceptor {
    /** Long enough for a few frames of any live stream; the warm-up is in the background. */
    internal const val PROBE_MS = 250

    override fun intercept(chain: Interceptor.Chain): Response {
        val response = chain.proceed(chain.request())
        val socket = chain.connection()?.socket() ?: return response
        val http1 = response.protocol == Protocol.HTTP_1_0 || response.protocol == Protocol.HTTP_1_1
        if (!isPersistentConnection(response) || (http1 && sendsUnasked(socket))) {
            val _ = runCatching { socket.close() }
        }
        return response
    }

    /**
     * Whether the server sends anything (or closes) within [PROBE_MS] of a bodyless response.
     * Reads the socket directly, as OkHttp's own health check does: on a timeout nothing was
     * consumed and the socket is still usable; anything read is discarded with the socket.
     */
    private fun sendsUnasked(socket: Socket): Boolean {
        val previous = socket.soTimeout
        return try {
            socket.soTimeout = PROBE_MS
            val _ = socket.getInputStream().read()
            true
        } catch (_: SocketTimeoutException) {
            false
        } catch (_: IOException) {
            true
        } finally {
            val _ = runCatching { socket.soTimeout = previous }
        }
    }
}
