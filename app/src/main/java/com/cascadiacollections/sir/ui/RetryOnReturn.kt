package com.cascadiacollections.sir.ui

import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.cascadiacollections.sir.core.playback.DefaultNetworkWatch
import com.cascadiacollections.sir.core.playback.NetworkWatch

/**
 * Calls [onReturn] when the screen comes back to the foreground (every resume after the
 * first) and when a validated network comes back while it is started, so a list that failed
 * offline or in the background loads again by itself rather than waiting for "Try again".
 * Station lists only: a failed player is left to the listener's Retry.
 */
@Composable
internal fun RetryOnReturn(onReturn: () -> Unit) {
    val context = LocalContext.current.applicationContext
    val lifecycleOwner = LocalLifecycleOwner.current
    val currentOnReturn by rememberUpdatedState(onReturn)
    DisposableEffect(context, lifecycleOwner) {
        val regain = ConnectivityRegain()
        val watch = DefaultNetworkWatch(context, Handler(Looper.getMainLooper()))
        val listener = object : NetworkWatch.Listener {
            override fun onValidated(network: Long) {
                if (regain.onValidated(network)) currentOnReturn()
            }

            override fun onLost(network: Long) = regain.onLost(network)
        }
        var resumedBefore = false
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> {
                    regain.seed(watch.validatedDefaultNetwork())
                    watch.register(listener)
                }

                Lifecycle.Event.ON_RESUME -> {
                    if (resumedBefore) currentOnReturn()
                    resumedBefore = true
                }

                Lifecycle.Event.ON_STOP -> watch.unregister()

                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            watch.unregister()
        }
    }
}

/**
 * Tells a regained connection from the callbacks that merely repeat one: Android reports a
 * validated network's capabilities again whenever its bandwidth or signal changes.
 */
internal class ConnectivityRegain {

    private var validated: Long? = null

    /** The network that was already validated when listening started, if any. */
    fun seed(network: Long?) {
        validated = network
    }

    /** [network] is the validated default; true when it is a regain (none before, or another one). */
    fun onValidated(network: Long): Boolean {
        val regained = validated != network
        validated = network
        return regained
    }

    /** [network] went away or lost validation. */
    fun onLost(network: Long) {
        if (validated == network) validated = null
    }
}
