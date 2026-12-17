package com.cascadiacollections.sir.okhttp.streaming

import java.net.InetSocketAddress
import java.net.Proxy
import okhttp3.Call
import okhttp3.Connection
import okhttp3.EventListener
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** Whether a request found its host's connection already open. */
enum class ConnectionWarmth {
    /** It reused a pooled connection: DNS, TCP and TLS were already done (warm). */
    REUSED,

    /** It had to open a new connection (cold). */
    NEW,

    /** It made no request at all: playback resumed from what was already buffered. */
    NONE
}

/**
 * Records, for every GET made through a client, whether it reused a pooled connection or opened a
 * new one, so time-to-first-audio can say whether the stream's host was warm. Install it as the
 * client's `eventListenerFactory`. Warm-ups (HEAD) are not recorded; only what the player and the
 * playlist fetcher ask for.
 *
 * Keeps only the last [capacity] acquisitions. Thread-safe: OkHttp reports from its own threads.
 *
 * @param nowMs Monotonic clock in milliseconds; must match the one the caller passes as `sinceMs`.
 * @param capacity How many acquisitions to keep.
 */
class ConnectionReuseRecorder(
    private val nowMs: () -> Long = { System.nanoTime() / NANOS_PER_MILLI },
    private val capacity: Int = DEFAULT_CAPACITY
) : EventListener.Factory {

    private data class Acquisition(val atMs: Long, val hostKey: String, val reused: Boolean)

    private val acquisitions = ArrayDeque<Acquisition>()

    override fun create(call: Call): EventListener =
        if (call.request().method == "GET") Listener() else EventListener.NONE

    /**
     * Whether the first request to [url]'s host at or after [sinceMs] reused a connection;
     * [ConnectionWarmth.NONE] when there was none (or [url] is not an http(s) URL).
     */
    fun warmthSince(sinceMs: Long, url: String?): ConnectionWarmth {
        val key = url?.toHttpUrlOrNull()?.let(::hostKey) ?: return ConnectionWarmth.NONE
        val first = synchronized(acquisitions) {
            acquisitions.firstOrNull { it.atMs >= sinceMs && it.hostKey == key }
        }
        return when {
            first == null -> ConnectionWarmth.NONE
            first.reused -> ConnectionWarmth.REUSED
            else -> ConnectionWarmth.NEW
        }
    }

    private fun record(hostKey: String, reused: Boolean) {
        synchronized(acquisitions) {
            acquisitions.addLast(Acquisition(nowMs(), hostKey, reused))
            while (acquisitions.size > capacity) acquisitions.removeFirst()
        }
    }

    private inner class Listener : EventListener() {
        // connectStart only fires when the call opens a connection of its own.
        @Volatile
        private var connected = false

        override fun connectStart(call: Call, inetSocketAddress: InetSocketAddress, proxy: Proxy) {
            connected = true
        }

        override fun connectionAcquired(call: Call, connection: Connection) {
            // The route's address, not the request URL: a redirect lands on another host.
            record(hostKey(connection.route().address.url), reused = !connected)
            connected = false
        }
    }

    private companion object {
        const val DEFAULT_CAPACITY = 16
        const val NANOS_PER_MILLI = 1_000_000L

        fun hostKey(url: HttpUrl): String = StationConnectionPrewarmer.hostKey(url)
    }
}
