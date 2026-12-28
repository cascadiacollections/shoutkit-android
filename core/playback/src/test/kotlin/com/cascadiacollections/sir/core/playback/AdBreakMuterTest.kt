package com.cascadiacollections.sir.core.playback

import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isFalse
import assertk.assertions.isNull
import assertk.assertions.isTrue
import org.junit.Test

class AdBreakMuterTest {

    private var nowMs = 1_000L
    private val muter = AdBreakMuter(clock = { nowMs }, maxMuteDurationMs = 180_000L)

    @Test
    fun `does not mute when disabled`() {
        assertThat(muter.onMetadata(AdBreakSignal.START, hasNewResolvedTrack = false)).isFalse()
        assertThat(muter.isMuted).isFalse()
    }

    @Test
    fun `mutes on START and unmutes on END`() {
        muter.setEnabled(true)

        assertThat(muter.onMetadata(AdBreakSignal.START, hasNewResolvedTrack = false)).isTrue()
        assertThat(muter.isMuted).isTrue()
        assertThat(muter.remainingSafetyMs()).isEqualTo(180_000L)

        // Repeated START refreshes timer without re-notifying transition.
        nowMs += 10_000L
        assertThat(muter.onMetadata(AdBreakSignal.START, hasNewResolvedTrack = false)).isFalse()
        assertThat(muter.isMuted).isTrue()
        assertThat(muter.remainingSafetyMs()).isEqualTo(180_000L)

        assertThat(muter.onMetadata(AdBreakSignal.END, hasNewResolvedTrack = false)).isTrue()
        assertThat(muter.isMuted).isFalse()
        assertThat(muter.remainingSafetyMs()).isNull()
    }

    @Test
    fun `unmutes implicitly when a new real track resumes`() {
        muter.setEnabled(true)
        muter.onMetadata(AdBreakSignal.START, hasNewResolvedTrack = false)

        assertThat(muter.onMetadata(AdBreakSignal.NONE, hasNewResolvedTrack = false)).isFalse()
        assertThat(muter.isMuted).isTrue()

        assertThat(muter.onMetadata(AdBreakSignal.NONE, hasNewResolvedTrack = true)).isTrue()
        assertThat(muter.isMuted).isFalse()
    }

    @Test
    fun `safety timeout unmutes after ceiling elapses`() {
        muter.setEnabled(true)
        muter.onMetadata(AdBreakSignal.START, hasNewResolvedTrack = false)

        nowMs += 179_999L
        assertThat(muter.onSafetyTimeoutCheck()).isFalse()
        assertThat(muter.isMuted).isTrue()
        assertThat(muter.remainingSafetyMs()).isEqualTo(1L)

        nowMs += 1L
        assertThat(muter.onSafetyTimeoutCheck()).isTrue()
        assertThat(muter.isMuted).isFalse()
    }

    @Test
    fun `disabling or resetting while muted immediately unmutes`() {
        muter.setEnabled(true)
        muter.onMetadata(AdBreakSignal.START, hasNewResolvedTrack = false)
        assertThat(muter.setEnabled(false)).isTrue()
        assertThat(muter.isMuted).isFalse()

        muter.setEnabled(true)
        muter.onMetadata(AdBreakSignal.START, hasNewResolvedTrack = false)
        assertThat(muter.reset()).isTrue()
        assertThat(muter.isMuted).isFalse()
    }
}
