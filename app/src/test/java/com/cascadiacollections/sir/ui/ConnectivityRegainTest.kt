package com.cascadiacollections.sir.ui

import assertk.assertThat
import assertk.assertions.isFalse
import assertk.assertions.isTrue
import org.junit.Test

/** Only a network that comes back (or a new one) retries; repeated reports of the same one don't. */
class ConnectivityRegainTest {

    @Test
    fun `offline, then a validated network, is a regain`() {
        val regain = ConnectivityRegain().apply { seed(null) }
        assertThat(regain.onValidated(WIFI)).isTrue()
    }

    @Test
    fun `the network already up when listening starts is not a regain`() {
        val regain = ConnectivityRegain().apply { seed(WIFI) }
        assertThat(regain.onValidated(WIFI)).isFalse()
    }

    @Test
    fun `capability updates for the same network are not regains`() {
        val regain = ConnectivityRegain().apply { seed(null) }
        regain.onValidated(WIFI)
        assertThat(regain.onValidated(WIFI)).isFalse()
        assertThat(regain.onValidated(WIFI)).isFalse()
    }

    @Test
    fun `losing the network and getting it back is a regain`() {
        val regain = ConnectivityRegain().apply { seed(WIFI) }
        regain.onLost(WIFI)
        assertThat(regain.onValidated(WIFI)).isTrue()
    }

    @Test
    fun `moving to another network is a regain, and losing an old one changes nothing`() {
        val regain = ConnectivityRegain().apply { seed(WIFI) }
        assertThat(regain.onValidated(CELL)).isTrue()
        regain.onLost(WIFI)
        assertThat(regain.onValidated(CELL)).isFalse()
    }

    private companion object {
        const val WIFI = 100L
        const val CELL = 200L
    }
}
