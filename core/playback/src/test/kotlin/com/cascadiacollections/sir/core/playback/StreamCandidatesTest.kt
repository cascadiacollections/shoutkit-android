package com.cascadiacollections.sir.core.playback

import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isFalse
import assertk.assertions.isNull
import assertk.assertions.isTrue
import org.junit.Test

class StreamCandidatesTest {

    private val first = StreamEndpoint("https://a.example/1")
    private val second = StreamEndpoint("https://b.example/2")
    private val third = StreamEndpoint("https://c.example/3.m3u8", isHls = true)

    @Test
    fun `a failure before anything played moves to the next entry`() {
        val candidates = StreamCandidates(listOf(first, second, third))
        assertThat(candidates.current).isEqualTo(first)
        assertThat(candidates.next()).isEqualTo(second)
        assertThat(candidates.next()).isEqualTo(third)
        assertThat(candidates.current).isEqualTo(third)
    }

    @Test
    fun `after the last entry the list rewinds for the reconnect`() {
        val candidates = StreamCandidates(listOf(first, second))
        assertThat(candidates.next()).isEqualTo(second)
        assertThat(candidates.next()).isNull()
        assertThat(candidates.current).isEqualTo(first)
        // The reconnect tries the whole list again.
        assertThat(candidates.next()).isEqualTo(second)
    }

    @Test
    fun `once an entry has played the list stays on it`() {
        val candidates = StreamCandidates(listOf(first, second, third))
        candidates.next()
        candidates.onReady()
        assertThat(candidates.hasPlayed).isTrue()
        assertThat(candidates.next()).isNull()
        assertThat(candidates.current).isEqualTo(second)
    }

    @Test
    fun `a single stream has nothing to fall back to`() {
        val candidates = StreamCandidates.of(first)
        assertThat(candidates.next()).isNull()
        assertThat(candidates.current).isEqualTo(first)
        assertThat(candidates.hasPlayed).isFalse()
    }

    @Test(expected = IllegalArgumentException::class)
    fun `an empty list is refused`() {
        StreamCandidates(emptyList())
    }
}
