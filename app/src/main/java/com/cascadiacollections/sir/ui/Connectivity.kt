package com.cascadiacollections.sir.ui

import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.platform.LocalContext

/**
 * Whether the device has no network that reaches the internet, kept current while the caller is
 * on screen. For saying so beside content that is a copy from an earlier visit; nothing is
 * withheld on the strength of it, since a network can return between the glance and the tap.
 */
@Composable
internal fun rememberIsOffline(): Boolean {
    val context = LocalContext.current
    val offline by produceState(initialValue = false, context) {
        val manager = context.getSystemService(ConnectivityManager::class.java) ?: return@produceState
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                value = false
            }

            // The default network is gone and nothing has replaced it (a replacement arrives
            // as onAvailable). Not asked of the manager: at this moment it can still name the
            // network that was just lost.
            override fun onLost(network: Network) {
                value = true
            }
        }
        // The platform can refuse either call (a callback limit, a broken vendor build). This
        // only decides whether a notice is shown, so a refusal means "not known to be offline".
        val registered = try {
            value = manager.activeNetwork
                ?.let(manager::getNetworkCapabilities)
                ?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) != true
            manager.registerDefaultNetworkCallback(callback)
            true
        } catch (_: RuntimeException) {
            value = false
            false
        }
        awaitDispose {
            if (registered) manager.unregisterNetworkCallback(callback)
        }
    }
    return offline
}
