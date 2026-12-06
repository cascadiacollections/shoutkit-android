package com.cascadiacollections.sir

import android.app.Activity
import android.app.Application
import android.os.Bundle

/**
 * Calls [onHidden] each time the app's last started activity stops, i.e. when no UI is on screen.
 *
 * This is the app's own "UI hidden" signal. `onTrimMemory(TRIM_MEMORY_UI_HIDDEN)` cannot be it:
 * the system does not send that while [RadioPlaybackService] runs in the foreground, which is
 * exactly when the process stays alive with nothing to draw. From Android 18 a process in that
 * state is held to a memory limit, so memory only the UI needs has to be let go here.
 *
 * [onHidden] must only release what the UI can rebuild; it runs on the main thread and may run
 * any number of times. An activity stopping to be recreated (rotation) is not the UI going away.
 */
internal class UiPresence(private val onHidden: () -> Unit) : Application.ActivityLifecycleCallbacks {

    private var startedActivities = 0

    /** Whether any activity is currently started. */
    val isVisible: Boolean
        get() = startedActivities > 0

    override fun onActivityStarted(activity: Activity) {
        startedActivities++
    }

    override fun onActivityStopped(activity: Activity) {
        // A stop this class never saw the start of (registered late) must not go negative.
        startedActivities = (startedActivities - 1).coerceAtLeast(0)
        if (startedActivities == 0 && !activity.isChangingConfigurations) onHidden()
    }

    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
    override fun onActivityResumed(activity: Activity) = Unit
    override fun onActivityPaused(activity: Activity) = Unit
    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
    override fun onActivityDestroyed(activity: Activity) = Unit
}
