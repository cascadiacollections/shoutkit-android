package com.cascadiacollections.sir

import android.app.Activity
import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isFalse
import assertk.assertions.isTrue
import io.mockk.every
import io.mockk.mockk
import org.junit.Test

class UiPresenceTest {

    private var hiddenCalls = 0
    private val presence = UiPresence { hiddenCalls++ }

    private fun activity(changingConfigurations: Boolean = false): Activity = mockk {
        every { isChangingConfigurations } returns changingConfigurations
    }

    @Test
    fun `the last activity stopping reports the UI hidden`() {
        val main = activity()
        presence.onActivityStarted(main)
        assertThat(presence.isVisible).isTrue()

        presence.onActivityStopped(main)

        assertThat(hiddenCalls).isEqualTo(1)
        assertThat(presence.isVisible).isFalse()
    }

    @Test
    fun `every return to the background reports again`() {
        val main = activity()

        repeat(25) {
            presence.onActivityStarted(main)
            presence.onActivityStopped(main)
        }

        assertThat(hiddenCalls).isEqualTo(25)
    }

    @Test
    fun `moving between two activities is not the UI going away`() {
        val main = activity()
        val settings = activity()
        presence.onActivityStarted(main)

        // The next activity starts before the previous one stops.
        presence.onActivityStarted(settings)
        presence.onActivityStopped(main)
        assertThat(hiddenCalls).isEqualTo(0)

        presence.onActivityStopped(settings)
        assertThat(hiddenCalls).isEqualTo(1)
    }

    @Test
    fun `a rotation is not the UI going away`() {
        val before = activity(changingConfigurations = true)
        val after = activity()
        presence.onActivityStarted(before)

        presence.onActivityStopped(before)
        presence.onActivityStarted(after)

        assertThat(hiddenCalls).isEqualTo(0)
        assertThat(presence.isVisible).isTrue()
    }

    @Test
    fun `a stop without a matching start does not unbalance the count`() {
        val main = activity()
        presence.onActivityStopped(main)
        hiddenCalls = 0

        presence.onActivityStarted(main)
        assertThat(presence.isVisible).isTrue()
        presence.onActivityStopped(main)

        assertThat(hiddenCalls).isEqualTo(1)
    }
}
