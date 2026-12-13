package com.cascadiacollections.sir.core.model

import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isLessThanOrEqualTo
import assertk.assertions.isTrue
import com.code_intelligence.jazzer.api.FuzzedDataProvider
import com.code_intelligence.jazzer.junit.FuzzTest

/**
 * Fuzzes the phone-to-watch payload as the watch receives it: a string from the Data Layer
 * that another build of the phone app wrote, or that arrived truncated.
 */
class WatchStationSyncFuzzTest {

    @FuzzTest
    fun decode(data: FuzzedDataProvider) {
        val raw = data.consumeRemainingAsString()

        // Total: anything unreadable is an empty payload, never an exception.
        val decoded = WatchStationSync.decode(raw)

        assertThat(WatchStationSync.decode(WatchStationSync.encode(decoded)), "encoding round-trips")
            .isEqualTo(decoded)
        for (station in decoded.recents + listOfNotNull(decoded.last)) {
            assertThat(station.displayLabel.startsWith(station.name)).isTrue()
            assertThat(station.tagList.none(String::isBlank)).isTrue()
            assertThat(station.isPlayable).isEqualTo(station.streamUrl.isNotBlank())
            assertThat(station.withUrl(station.url)).isEqualTo(station)
        }

        // What the phone would publish from the same stations is always a list the watch can play.
        val published = WatchStationSync.payload(decoded.last, decoded.recents)
        assertThat(published.recents.size).isLessThanOrEqualTo(WatchStationSync.MAX_RECENTS)
        assertThat(published.recents.all { it.isPlayable }).isTrue()
        assertThat(published.recents.map { it.id }.distinct().size).isEqualTo(published.recents.size)
        assertThat(published.last?.isPlayable ?: true).isTrue()
        assertThat(WatchStationSync.decode(WatchStationSync.encode(published))).isEqualTo(published)
    }
}
