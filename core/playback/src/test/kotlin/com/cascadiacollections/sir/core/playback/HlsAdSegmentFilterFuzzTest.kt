package com.cascadiacollections.sir.core.playback

import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isGreaterThanOrEqualTo
import com.code_intelligence.jazzer.api.FuzzedDataProvider
import com.code_intelligence.jazzer.junit.FuzzTest

/**
 * Fuzzes [HlsAdSegmentFilter] with arbitrary playlist text. Replays committed seeds in
 * `HlsAdSegmentFilterFuzzTestInputs/` on normal test runs and explores new inputs under
 * `JAZZER_FUZZ=1`.
 */
class HlsAdSegmentFilterFuzzTest {

    @FuzzTest
    fun filter(data: FuzzedDataProvider) {
        val raw = data.consumeRemainingAsString()
        val result = HlsAdSegmentFilter.filter(raw)

        assertThat(result.skippedSegments).isGreaterThanOrEqualTo(0)
        assertThat(HlsAdSegmentFilter.filter(raw), "filtering is pure").isEqualTo(result)
        if (result.allSegmentsAreAds) {
            assertThat(result.skippedSegments).isEqualTo(0)
            assertThat(result.playlist).isEqualTo(raw)
        }
    }
}
