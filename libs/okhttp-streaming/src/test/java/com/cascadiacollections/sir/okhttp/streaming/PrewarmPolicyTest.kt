package com.cascadiacollections.sir.okhttp.streaming

import assertk.assertThat
import assertk.assertions.isEqualTo
import org.junit.Test

class PrewarmPolicyTest {

    private val policy = PrewarmPolicy.Default

    @Test
    fun `no network is NONE, never metered`() {
        assertThat(NetworkCost.of(hasInternet = false, notMetered = false)).isEqualTo(NetworkCost.NONE)
        assertThat(NetworkCost.of(hasInternet = false, notMetered = true)).isEqualTo(NetworkCost.NONE)
        assertThat(NetworkCost.of(hasInternet = true, notMetered = false)).isEqualTo(NetworkCost.METERED)
        assertThat(NetworkCost.of(hasInternet = true, notMetered = true)).isEqualTo(NetworkCost.UNMETERED)
    }

    @Test
    fun `speculative warm-ups run only on an unmetered network with Data Saver and battery saver out of the way`() {
        for (network in NetworkCost.entries) {
            for (dataSaver in DataSaver.entries) {
                for (powerSave in listOf(false, true)) {
                    val expected = when {
                        network == NetworkCost.NONE -> PrewarmDecision.SKIP_NO_NETWORK
                        powerSave -> PrewarmDecision.SKIP_POWER_SAVE
                        dataSaver == DataSaver.ENABLED -> PrewarmDecision.SKIP_DATA_SAVER
                        network == NetworkCost.METERED -> PrewarmDecision.SKIP_METERED
                        else -> PrewarmDecision.ALLOW
                    }
                    val conditions = PrewarmConditions(network, dataSaver, powerSave)
                    assertThat(policy.decide(WarmupReason.SPECULATIVE, conditions), "$conditions")
                        .isEqualTo(expected)
                }
            }
        }
    }

    @Test
    fun `the allowed speculative combinations are exactly unmetered with Data Saver off or exempt`() {
        val allowed = NetworkCost.entries.flatMap { network ->
            DataSaver.entries.flatMap { dataSaver ->
                listOf(false, true).map { PrewarmConditions(network, dataSaver, it) }
            }
        }.filter { policy.decide(WarmupReason.SPECULATIVE, it).allowed }

        assertThat(allowed).isEqualTo(
            listOf(
                PrewarmConditions(NetworkCost.UNMETERED, DataSaver.DISABLED, powerSave = false),
                PrewarmConditions(NetworkCost.UNMETERED, DataSaver.WHITELISTED, powerSave = false)
            )
        )
    }

    @Test
    fun `a warm-up the listener asked for runs on any network, but needs one`() {
        for (network in NetworkCost.entries) {
            for (dataSaver in DataSaver.entries) {
                for (powerSave in listOf(false, true)) {
                    val conditions = PrewarmConditions(network, dataSaver, powerSave)
                    val expected = if (network == NetworkCost.NONE) {
                        PrewarmDecision.SKIP_NO_NETWORK
                    } else {
                        PrewarmDecision.ALLOW
                    }
                    assertThat(policy.decide(WarmupReason.USER_INTENT, conditions), "$conditions")
                        .isEqualTo(expected)
                }
            }
        }
    }
}
