package com.cascadiacollections.sir.core.playback

import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isNull
import org.junit.Test

class TimedStreamMetadataTest {

    @Test
    fun `an ICY StreamTitle is read raw, for the resolver to split`() {
        val raw = TimedStreamMetadata.read("Some Artist - Some Song - Live", null, station = "Jazz FM")

        assertThat(raw).isEqualTo(RawStreamMetadata(title = "Some Artist - Some Song - Live", station = "Jazz FM"))
    }

    @Test
    fun `HLS ID3 title and artist frames are read`() {
        assertThat(TimedStreamMetadata.read("So What", "Miles Davis"))
            .isEqualTo(RawStreamMetadata(title = "So What", artist = "Miles Davis"))
    }

    @Test
    fun `an artist alone is still read`() {
        assertThat(TimedStreamMetadata.read(null, "Miles Davis")).isEqualTo(RawStreamMetadata(artist = "Miles Davis"))
    }

    @Test
    fun `an entry with no title or artist says nothing about the track`() {
        assertThat(TimedStreamMetadata.read(null, null)).isNull()
        assertThat(TimedStreamMetadata.read(" ", "")).isNull()
    }

    @Test
    fun `the resolver splits a read title once`() {
        val raw = checkNotNull(TimedStreamMetadata.read("Some Artist - Some Song - Live", null))

        val resolved = StreamMetadataResolver().resolve(StreamMetadata(), raw).metadata

        assertThat(resolved.trackTitle).isEqualTo("Some Song - Live")
        assertThat(resolved.artist).isEqualTo("Some Artist")
    }
}
