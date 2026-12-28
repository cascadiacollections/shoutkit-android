package com.cascadiacollections.sir.okhttp.streaming

import java.net.Inet4Address
import java.net.InetAddress
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import okhttp3.Dns

/**
 * DNS resolver that caches lookups for [ttlMs] to avoid repeated resolution on reconnect.
 * Results are sorted to prefer IPv4 for faster connection on mobile networks.
 */
internal class CachingDns(
    private val ttlMs: Long = DEFAULT_TTL_MS,
    private val clock: () -> Long = { System.nanoTime() / NANOS_PER_MILLI },
    private val delegate: Dns = Dns.SYSTEM
) : Dns {
    private val cache = ConcurrentHashMap<String, Pair<List<InetAddress>, Long>>()

    override fun lookup(hostname: String): List<InetAddress> {
        val now = clock()
        return cache[hostname]
            // Guard against a backward clock jump pinning a stale entry indefinitely.
            ?.takeIf { now - it.second in 0 until ttlMs }
            ?.first
            ?: delegate.lookup(hostname)
                .sortedBy { it !is Inet4Address }
                .also { cache[hostname] = it to now }
    }

    private companion object {
        const val DEFAULT_TTL_MINUTES = 5L
        const val NANOS_PER_MILLI = 1_000_000L
        val DEFAULT_TTL_MS = TimeUnit.MINUTES.toMillis(DEFAULT_TTL_MINUTES)
    }
}
