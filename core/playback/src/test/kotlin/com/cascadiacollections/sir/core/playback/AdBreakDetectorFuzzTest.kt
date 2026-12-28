package com.cascadiacollections.sir.core.playback

import assertk.assertThat
import assertk.assertions.isEqualTo
import com.code_intelligence.jazzer.api.FuzzedDataProvider
import com.code_intelligence.jazzer.junit.FuzzTest

/**
 * Fuzzes [AdBreakDetector] with arbitrary ICY/HLS metadata strings. Replays committed seeds in
 * `AdBreakDetectorFuzzTestInputs/` on normal test runs and explores new inputs under
 * `JAZZER_FUZZ=1`.
 */
class AdBreakDetectorFuzzTest {

    @FuzzTest
    fun classify(data: FuzzedDataProvider) {
        val title = data.consumeString(MAX_TITLE_LENGTH)
        val artist = if (data.consumeBoolean()) data.consumeRemainingAsString() else null

        val signal = AdBreakDetector.classify(title, artist)
        assertThat(AdBreakDetector.classify(title, artist), "classification is pure").isEqualTo(signal)
    }

    private companion object {
        const val MAX_TITLE_LENGTH = 256
    }
}
