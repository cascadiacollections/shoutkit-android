package com.cascadiacollections.sir.core.playback

import android.net.wifi.WifiManager
import assertk.assertThat
import assertk.assertions.isFalse
import assertk.assertions.isTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
class PlaybackLocksTest {

    private val context = RuntimeEnvironment.getApplication()

    @Test
    @Config(sdk = [34])
    fun `holds one Wi-Fi lock while playing, however often playback starts and stops`() {
        val locks = PlaybackLocks(context)

        locks.acquire()
        locks.acquire()
        assertThat(locks.isHeld).isTrue()

        // A reference-counted lock acquired twice would survive one release and keep the
        // radio awake after playback stopped.
        locks.release()
        assertThat(locks.isHeld).isFalse()
        assertThat(heldWifiLocks()).isFalse()

        locks.release()
        assertThat(locks.isHeld).isFalse()
    }

    @Test
    @Config(sdk = [28])
    fun `before Android 10 there is no low-latency lock to take`() {
        val locks = PlaybackLocks(context)

        locks.acquire()

        assertThat(locks.isHeld).isFalse()
        locks.release()
    }

    private fun heldWifiLocks(): Boolean =
        shadowOf(context.getSystemService(WifiManager::class.java)).activeLockCount > 0
}
