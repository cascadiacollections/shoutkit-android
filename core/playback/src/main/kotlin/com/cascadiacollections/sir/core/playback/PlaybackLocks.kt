package com.cascadiacollections.sir.core.playback

import android.content.Context
import android.net.wifi.WifiManager
import android.os.Build

/**
 * The WiFi low-latency lock a streaming session needs to survive doze.
 *
 * ExoPlayer's own `setWakeMode(C.WAKE_MODE_NETWORK)` already acquires a `PowerManager`
 * wake lock and a `WifiManager.WifiLock` for as long as the player is buffering or
 * playing, so this class does not duplicate either — Media3 1.11.0's own WiFi lock is
 * hardcoded to `WIFI_MODE_FULL_HIGH_PERF`, with no API-level branch, so the one thing
 * left worth acquiring separately is `WIFI_MODE_FULL_LOW_LATENCY` on API 29+, which
 * measurably reduces buffering on modern WiFi 6/7 chipsets. Below API 29 that mode
 * doesn't exist and ExoPlayer's own high-performance lock already covers it, so this
 * class is a no-op there rather than acquiring a second, redundant high-performance
 * lock. Idempotent: acquiring twice would make the release refcount wrong and leak the
 * lock past the end of playback, which shows up as battery drain rather than as a crash.
 */
class PlaybackLocks(context: Context, tagPrefix: String = DEFAULT_TAG_PREFIX) {

    private val appContext = context.applicationContext

    @Suppress("DEPRECATION")
    private val wifiLock: WifiManager.WifiLock? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            appContext.getSystemService(WifiManager::class.java)
                ?.createWifiLock(WifiManager.WIFI_MODE_FULL_LOW_LATENCY, "$tagPrefix::PlaybackWifiLock")
        } else {
            null
        }

    /** True when the lock is currently held. */
    val isHeld: Boolean get() = wifiLock?.isHeld == true

    /** Acquires the low-latency WiFi lock if supported and not already held. */
    fun acquire() {
        wifiLock?.takeUnless { it.isHeld }?.acquire()
    }

    /** Releases the low-latency WiFi lock if currently held. */
    fun release() {
        wifiLock?.takeIf { it.isHeld }?.release()
    }

    companion object {
        /** Default lock tag prefix identifying SIR in system battery/wakelock dumps. */
        const val DEFAULT_TAG_PREFIX: String = "SIR"
    }
}
