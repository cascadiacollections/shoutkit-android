package com.cascadiacollections.sir

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.PowerManager
import androidx.test.core.app.ApplicationProvider
import assertk.assertThat
import assertk.assertions.isEqualTo
import com.cascadiacollections.sir.okhttp.streaming.DataSaver
import com.cascadiacollections.sir.okhttp.streaming.NetworkCost
import com.cascadiacollections.sir.okhttp.streaming.PrewarmConditions
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowNetworkCapabilities

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DeviceConditionsTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val cm = context.getSystemService(ConnectivityManager::class.java)

    @Test
    fun `wifi is unmetered and mobile data is metered`() {
        setCapabilities(NetworkCapabilities.NET_CAPABILITY_INTERNET, NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
        assertThat(DeviceConditions.networkCost(context)).isEqualTo(NetworkCost.UNMETERED)

        setCapabilities(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        assertThat(DeviceConditions.networkCost(context)).isEqualTo(NetworkCost.METERED)
    }

    @Test
    fun `no active network is none, not metered`() {
        shadowOf(cm).setDefaultNetworkActive(false)
        shadowOf(cm).setActiveNetworkInfo(null)

        assertThat(DeviceConditions.networkCost(context)).isEqualTo(NetworkCost.NONE)
    }

    @Test
    fun `data saver status maps to the app's restriction`() {
        val shadow = shadowOf(cm)
        shadow.setRestrictBackgroundStatus(ConnectivityManager.RESTRICT_BACKGROUND_STATUS_DISABLED)
        assertThat(DeviceConditions.dataSaver(context)).isEqualTo(DataSaver.DISABLED)
        shadow.setRestrictBackgroundStatus(ConnectivityManager.RESTRICT_BACKGROUND_STATUS_WHITELISTED)
        assertThat(DeviceConditions.dataSaver(context)).isEqualTo(DataSaver.WHITELISTED)
        shadow.setRestrictBackgroundStatus(ConnectivityManager.RESTRICT_BACKGROUND_STATUS_ENABLED)
        assertThat(DeviceConditions.dataSaver(context)).isEqualTo(DataSaver.ENABLED)
    }

    @Test
    fun `battery saver is read from the power manager`() {
        setCapabilities(NetworkCapabilities.NET_CAPABILITY_INTERNET, NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
        shadowOf(cm).setRestrictBackgroundStatus(ConnectivityManager.RESTRICT_BACKGROUND_STATUS_DISABLED)
        shadowOf(context.getSystemService(PowerManager::class.java)).setIsPowerSaveMode(true)

        assertThat(DeviceConditions.prewarmConditions(context))
            .isEqualTo(PrewarmConditions(NetworkCost.UNMETERED, DataSaver.DISABLED, powerSave = true))
    }

    private fun setCapabilities(vararg capabilities: Int) {
        val caps = ShadowNetworkCapabilities.newInstance()
        capabilities.forEach { shadowOf(caps).addCapability(it) }
        shadowOf(cm).setNetworkCapabilities(cm.activeNetwork, caps)
    }
}
