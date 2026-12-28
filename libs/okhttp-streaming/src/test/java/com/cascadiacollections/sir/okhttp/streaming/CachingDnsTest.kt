package com.cascadiacollections.sir.okhttp.streaming

import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.isEqualTo
import java.net.InetAddress
import okhttp3.Dns
import org.junit.Test

class CachingDnsTest {

    private class CountingDns(var answer: () -> List<InetAddress>) : Dns {
        var calls = 0
        override fun lookup(hostname: String): List<InetAddress> {
            calls++
            return answer()
        }
    }

    private val ipv4 = InetAddress.getByAddress("stream.example", byteArrayOf(127, 0, 0, 1))
    private val ipv6 = InetAddress.getByAddress(
        "stream.example",
        byteArrayOf(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1)
    )

    @Test
    fun `reuses cached entry within ttl and refreshes once expired`() {
        var now = 1_000L
        val delegate = CountingDns { listOf(ipv6, ipv4) }
        val dns = CachingDns(ttlMs = 500L, clock = { now }, delegate = delegate)

        val first = dns.lookup("stream.example")
        assertThat(first).containsExactly(ipv4, ipv6)
        assertThat(delegate.calls).isEqualTo(1)

        now = 1_499L
        assertThat(dns.lookup("stream.example")).containsExactly(ipv4, ipv6)
        assertThat(delegate.calls).isEqualTo(1)

        now = 1_500L
        assertThat(dns.lookup("stream.example")).containsExactly(ipv4, ipv6)
        assertThat(delegate.calls).isEqualTo(2)
    }

    @Test
    fun `invalidates cached entry when clock moves backward`() {
        var now = 10_000L
        val updated = InetAddress.getByAddress("stream.example", byteArrayOf(10, 0, 0, 2))
        var result = listOf(ipv4)
        val delegate = CountingDns { result }
        val dns = CachingDns(ttlMs = 5_000L, clock = { now }, delegate = delegate)

        assertThat(dns.lookup("stream.example")).containsExactly(ipv4)
        assertThat(delegate.calls).isEqualTo(1)

        now = 9_000L
        result = listOf(updated)
        assertThat(dns.lookup("stream.example")).containsExactly(updated)
        assertThat(delegate.calls).isEqualTo(2)
    }
}
