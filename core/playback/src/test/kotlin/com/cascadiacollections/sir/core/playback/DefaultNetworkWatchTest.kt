package com.cascadiacollections.sir.core.playback

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Handler
import android.os.Looper
import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.containsOnly
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import assertk.assertions.isNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowNetwork
import org.robolectric.shadows.ShadowNetworkCapabilities

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DefaultNetworkWatchTest {

    private val context: Context = RuntimeEnvironment.getApplication()
    private val connectivity = context.getSystemService(ConnectivityManager::class.java)
    private val watch = DefaultNetworkWatch(context, Handler(Looper.getMainLooper()))
    private val events = mutableListOf<String>()
    private val listener = object : NetworkWatch.Listener {
        override fun onValidated(network: Long) {
            events += "validated $network"
        }

        override fun onLost(network: Long) {
            events += "lost $network"
        }
    }

    private val network = ShadowNetwork.newInstance(NET_ID)

    @Test
    fun `registers one default-network callback and removes it again`() {
        watch.register(listener)
        watch.register(listener)
        assertThat(shadowOf(connectivity).networkCallbacks.size).isEqualTo(1)

        watch.unregister()
        watch.unregister()
        assertThat(shadowOf(connectivity).networkCallbacks).isEmpty()
    }

    @Test
    fun `reports a validated network, and one that loses validation as lost`() {
        watch.register(listener)
        val callback = shadowOf(connectivity).networkCallbacks.single()

        callback.onCapabilitiesChanged(network, capabilities(validated = true))
        callback.onCapabilitiesChanged(network, capabilities(validated = false))
        callback.onLost(network)
        shadowOf(Looper.getMainLooper()).idle()

        val handle = network.networkHandle
        assertThat(events).containsExactly("validated $handle", "lost $handle", "lost $handle")
    }

    @Test
    fun `nothing arrives after unregister`() {
        watch.register(listener)
        val callback = shadowOf(connectivity).networkCallbacks.single()
        watch.unregister()

        callback.onCapabilitiesChanged(network, capabilities(validated = true))
        shadowOf(Looper.getMainLooper()).idle()

        assertThat(events).isEmpty()
    }

    @Test
    fun `only a validated default network counts as one`() {
        val active = requireNotNull(connectivity.activeNetwork)

        shadowOf(connectivity).setNetworkCapabilities(active, capabilities(validated = false))
        assertThat(watch.validatedDefaultNetwork()).isNull()

        shadowOf(connectivity).setNetworkCapabilities(active, capabilities(validated = true))
        assertThat(watch.validatedDefaultNetwork()).isEqualTo(active.networkHandle)

        shadowOf(connectivity).setActiveNetworkInfo(null)
        assertThat(watch.validatedDefaultNetwork()).isNull()
    }

    @Test
    fun `a recheck reports the network as not working, so the system probes it again`() {
        watch.recheck(network.networkHandle)

        assertThat(shadowOf(connectivity).reportedNetworkConnectivity).containsOnly(network to false)
    }

    @Test
    fun `a recheck of a handle that is not a network is ignored`() {
        watch.recheck(INVALID_HANDLE)

        assertThat(shadowOf(connectivity).reportedNetworkConnectivity).isEmpty()
    }

    private fun capabilities(validated: Boolean): NetworkCapabilities = ShadowNetworkCapabilities.newInstance().also {
        val shadow = shadowOf(it)
        shadow.addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        if (validated) shadow.addCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    private companion object {
        const val NET_ID = 42
        const val INVALID_HANDLE = 7L
    }
}
