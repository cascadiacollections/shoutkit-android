package com.cascadiacollections.sir.core.playback

import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isNotEmpty
import assertk.assertions.isNotNull
import assertk.assertions.isTrue
import com.code_intelligence.jazzer.api.FuzzedDataProvider
import com.code_intelligence.jazzer.junit.FuzzTest

/**
 * Fuzzes [IcyMetadataParser] with the one input it exists for: whatever a broadcaster put in
 * the stream's metadata block. Replays `IcyMetadataParserFuzzTestInputs/` on a normal test
 * run and explores new inputs under `JAZZER_FUZZ=1` (see CONTRIBUTING.md).
 */
class IcyMetadataParserFuzzTest {

    @FuzzTest
    fun parseTrack(data: FuzzedDataProvider) {
        val raw = data.consumeRemainingAsString()

        val track = IcyMetadataParser.parseTrack(raw)

        // Each half is absent or ready to display: never empty, never padded.
        for (half in listOfNotNull(track.title, track.artist)) {
            assertThat(half).isNotEmpty()
            assertThat(half).isEqualTo(half.trim())
        }
        assertThat(IcyMetadataParser.parseTrack(raw), "parsing is a pure function").isEqualTo(track)

        val fields = IcyMetadataParser.fields(raw)
        if (fields != null) {
            assertThat(fields.keys).isNotEmpty()
            for (key in fields.keys) {
                assertThat(key).isNotEmpty()
                assertThat(key, "keys are lowercased").isEqualTo(key.lowercase())
            }
        }

        // No dialect escapes '=', so a block without one is never wire format, and wrapping it
        // in the classic ICY field must give the same track as the bare text.
        if ('=' !in raw) {
            assertThat(IcyMetadataParser.parseTrack("StreamTitle='$raw';"), "wrapped in StreamTitle")
                .isEqualTo(track)
        }
    }

    @FuzzTest
    fun wrappedArtistAndTitleSurvive(data: FuzzedDataProvider) {
        val artist = data.consumeString(MAX_HALF_LENGTH).trim()
        val title = data.consumeString(MAX_HALF_LENGTH).trim()
        val quote = if (data.consumeBoolean()) '\'' else '"'
        // The halves a broadcaster can send without ambiguity: nothing that reads as another
        // field ('='), and an artist that cannot itself contain the " - " separator.
        val ambiguous = '=' in artist || '=' in title || '-' in artist
        if (artist.isEmpty() || title.isEmpty() || ambiguous) return

        val classic = IcyMetadataParser.parseTrack(
            "StreamTitle=$quote$artist - $title$quote;StreamUrl=${quote}https://example.org$quote;"
        )
        assertThat(classic.artist, "artist from StreamTitle").isEqualTo(artist)
        assertThat(classic.title, "title from StreamTitle").isEqualTo(title)

        // The already-split broadcaster HLS dialect carries the same halves in two fields.
        val split = IcyMetadataParser.parseTrack("title=$quote$title$quote,artist=$quote$artist$quote")
        assertThat(split.artist, "artist from artist=").isEqualTo(artist)
        assertThat(split.title, "title from title=").isEqualTo(title)

        val fields = IcyMetadataParser.fields("title=$quote$title$quote,artist=$quote$artist$quote")
        assertThat(fields).isNotNull()
        assertThat(fields?.keys == setOf("title", "artist")).isTrue()
    }

    private companion object {
        const val MAX_HALF_LENGTH = 48
    }
}
