package com.cascadiacollections.sir.core.persistence

import com.code_intelligence.jazzer.api.FuzzedDataProvider
import com.code_intelligence.jazzer.junit.FuzzTest

/**
 * Fuzzes the station address rules against each other ([StationUrlRules]): every line of the
 * input goes through a playlist entry, the add-station field, an M3U and a PLS import, a
 * favourites backup and the log redaction, which must agree. The committed inputs under
 * `StationUrlRulesFuzzTestInputs` include ShoutKit iOS's `Fuzz/Corpus/url-rules` (shoutkit#331).
 */
class StationUrlRulesFuzzTest {

    @FuzzTest
    fun urlRules(data: FuzzedDataProvider) {
        data.consumeRemainingAsString().split('\n').forEach(StationUrlRules::check)
    }
}
