package com.cascadiacollections.sir

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.PowerManager
import com.cascadiacollections.sir.okhttp.streaming.DataSaver
import com.cascadiacollections.sir.okhttp.streaming.NetworkCost
import com.cascadiacollections.sir.okhttp.streaming.PrewarmConditions

/** Reads the device state warm-ups and time-to-first-audio are gated and labelled by. */
internal object DeviceConditions {

    /** The active network's cost; no network (or one without internet) is [NetworkCost.NONE]. */
    fun networkCost(context: Context): NetworkCost {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return NetworkCost.NONE
        val capabilities = cm.activeNetwork?.let(cm::getNetworkCapabilities)
        return NetworkCost.of(
            hasInternet = capabilities?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true,
            notMetered = capabilities?.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) == true
        )
    }

    /** Data Saver as it applies to this app. An unknown status counts as restricted. */
    fun dataSaver(context: Context): DataSaver =
        when (context.getSystemService(ConnectivityManager::class.java)?.restrictBackgroundStatus) {
            ConnectivityManager.RESTRICT_BACKGROUND_STATUS_DISABLED -> DataSaver.DISABLED
            ConnectivityManager.RESTRICT_BACKGROUND_STATUS_WHITELISTED -> DataSaver.WHITELISTED
            else -> DataSaver.ENABLED
        }

    fun prewarmConditions(context: Context): PrewarmConditions = PrewarmConditions(
        network = networkCost(context),
        dataSaver = dataSaver(context),
        powerSave = context.getSystemService(PowerManager::class.java)?.isPowerSaveMode == true
    )
}
