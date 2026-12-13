package com.cascadiacollections.sir.core.playback

import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isFalse
import assertk.assertions.isNotNull
import assertk.assertions.isNull
import assertk.assertions.isTrue
import com.code_intelligence.jazzer.api.FuzzedDataProvider
import com.code_intelligence.jazzer.junit.FuzzTest

/**
 * Fuzzes the whole metadata path the playback service runs for every ICY update — parse,
 * filter, fold into the previous state — and the reconnect backoff, whose arithmetic is
 * driven by caller-supplied bounds.
 */
class StreamMetadataFuzzTest {

    @FuzzTest
    fun resolve(data: FuzzedDataProvider) {
        val previous = StreamMetadata(text(data), text(data), text(data))
        val raw = RawStreamMetadata(title = text(data, MAX_TITLE_LENGTH), artist = text(data), station = text(data))
        val stationName = text(data)
        val placeholders = setOfNotNull(text(data))
        val resolver = StreamMetadataResolver(staticTitles = placeholders, staticArtists = placeholders)

        val update = resolver.resolve(previous, raw, stationName)
        val next = update.metadata

        assertThat(update.notifyChanged, "notifies exactly when something visible moved").isEqualTo(next != previous)
        if (next.trackTitle != previous.trackTitle || next.artist != previous.artist) {
            // A track only replaces the one on screen when it is something worth showing.
            val title = next.trackTitle
            assertThat(title).isNotNull()
            checkNotNull(title)
            assertThat(title.isBlank()).isFalse()
            assertThat(title).isEqualTo(title.trim())
            assertThat(title in placeholders).isFalse()
            assertThat(next.artist?.isBlank() ?: false).isFalse()
            assertThat(SongTitleFilter.isLikelySongTitle(IcyTrack(title, next.artist), stationName ?: next.station))
                .isTrue()
        }
        if (raw.title.isNullOrBlank()) assertThat(next.copy(station = previous.station)).isEqualTo(previous)

        // Servers re-send an unchanged block all the time: the same update again is a no-op.
        val repeated = resolver.resolve(next, raw, stationName)
        assertThat(repeated.metadata).isEqualTo(next)
        assertThat(repeated.notifyChanged).isFalse()
    }

    @FuzzTest
    fun retryBackoff(data: FuzzedDataProvider) {
        val maxRetries = data.consumeInt(0, MAX_RETRIES)
        val initialDelayMs = data.consumeLong(1, Long.MAX_VALUE)
        val maxDelayMs = data.consumeLong(initialDelayMs, Long.MAX_VALUE)
        val backoff = RetryBackoff(maxRetries, initialDelayMs, maxDelayMs)

        repeat(2) {
            var previous = 0L
            repeat(maxRetries) { attempt ->
                assertThat(backoff.attempt).isEqualTo(attempt)
                val delay = backoff.nextDelayMs()
                assertThat(delay).isNotNull()
                checkNotNull(delay)
                // Never shorter than the wait before it, never negative, never past the cap.
                assertThat(delay in initialDelayMs..maxDelayMs, "delay $delay within bounds").isTrue()
                assertThat(delay >= previous, "delay $delay after $previous").isTrue()
                if (attempt == 0) assertThat(delay).isEqualTo(initialDelayMs)
                if (previous in 1..maxDelayMs / 2) assertThat(delay).isEqualTo(previous * 2)
                previous = delay
            }
            assertThat(backoff.nextDelayMs(), "retries are exhausted").isNull()
            assertThat(backoff.nextDelayMs()).isNull()
            assertThat(backoff.attemptLabel).isEqualTo("$maxRetries/$maxRetries")
            backoff.reset()
        }
    }

    /** An optional short string: absent about as often as a real stream leaves a field out. */
    private fun text(data: FuzzedDataProvider, maxLength: Int = MAX_FIELD_LENGTH): String? =
        if (data.consumeBoolean()) data.consumeString(maxLength) else null

    private companion object {
        const val MAX_FIELD_LENGTH = 24
        const val MAX_TITLE_LENGTH = 96
        const val MAX_RETRIES = 80
    }
}
