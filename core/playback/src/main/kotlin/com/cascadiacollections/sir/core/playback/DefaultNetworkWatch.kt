package com.cascadiacollections.sir.core.playback

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log

/**
 * [NetworkWatch] over `ConnectivityManager.registerDefaultNetworkCallback`, used by the
 * phone's and the watch's playback services.
 *
 * Events reach the listener on [handler]'s thread (the service's main thread). A callback
 * that was unregistered while an event for it was in flight is ignored, so nothing arrives
 * after [unregister].
 */
class DefaultNetworkWatch(context: Context, private val handler: Handler) : NetworkWatch {

    private val connectivity: ConnectivityManager? = context.getSystemService(ConnectivityManager::class.java)
    private var callback: ConnectivityManager.NetworkCallback? = null

    override fun validatedDefaultNetwork(): Long? {
        val network = connectivity?.activeNetwork
        val capabilities = network?.let { connectivity.getNetworkCapabilities(it) }
        return network?.networkHandle?.takeIf { capabilities?.hasValidatedInternet() == true }
    }

    @Suppress("TooGenericExceptionCaught")
    override fun register(listener: NetworkWatch.Listener) {
        val cm = connectivity ?: return
        if (callback != null) return
        val newCallback = object : ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
                val handle = network.networkHandle
                val validated = networkCapabilities.hasValidatedInternet()
                deliver(this) { if (validated) listener.onValidated(handle) else listener.onLost(handle) }
            }

            override fun onLost(network: Network) {
                val handle = network.networkHandle
                deliver(this) { listener.onLost(handle) }
            }
        }
        callback = newCallback
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                cm.registerDefaultNetworkCallback(newCallback, handler)
            } else {
                cm.registerDefaultNetworkCallback(newCallback)
            }
        } catch (e: RuntimeException) {
            // ConnectivityManager.TooManyRequestsException (past the per-app callback limit) is
            // hidden, so its RuntimeException parent is caught; the listener's Retry still works.
            Log.w(TAG, "Could not watch the default network", e)
            callback = null
        }
    }

    override fun unregister() {
        val registered = callback ?: return
        callback = null
        try {
            connectivity?.unregisterNetworkCallback(registered)
        } catch (e: IllegalArgumentException) {
            Log.w(TAG, "Network callback was not registered", e)
        }
    }

    /**
     * `reportNetworkConnectivity(network, false)`: the system probes [network] again. If the
     * probe fails, the network loses `NET_CAPABILITY_VALIDATED` (reported as [NetworkWatch.Listener.onLost]),
     * and gains it back once a later probe passes. A probe that passes changes nothing.
     */
    @Suppress("TooGenericExceptionCaught")
    override fun recheck(network: Long) {
        val cm = connectivity ?: return
        // Network.fromNetworkHandle is API 28; the watch (API 30+) is the caller that needs it.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return
        try {
            cm.reportNetworkConnectivity(Network.fromNetworkHandle(network), false)
        } catch (e: RuntimeException) {
            // An unknown handle (IllegalArgumentException), or a SecurityException without
            // INTERNET. The resume still works when the network is lost or replaced.
            Log.w(TAG, "Could not ask for the network to be rechecked", e)
        }
    }

    private fun deliver(from: ConnectivityManager.NetworkCallback, event: () -> Unit) {
        val guarded = { if (callback === from) event() }
        if (Looper.myLooper() == handler.looper) guarded() else handler.post(guarded)
    }

    private fun NetworkCapabilities.hasValidatedInternet(): Boolean =
        hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)

    private companion object {
        const val TAG = "DefaultNetworkWatch"
    }
}
