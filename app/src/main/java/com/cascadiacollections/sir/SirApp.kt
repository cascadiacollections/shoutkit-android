package com.cascadiacollections.sir

import android.app.Application
import android.os.Build
import android.os.StrictMode
import android.util.Log
import androidx.work.WorkManager
import com.cascadiacollections.sir.core.persistence.SettingsRepository
import com.cascadiacollections.sir.ui.theme.AppImageLoader
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Application entry point initializing the directory snapshot store, StrictMode debug checks,
 * play reporting, widget updates, Wear station sync, background refresh scheduling, and
 * optional stream connection prewarming.
 */
class SirApp : Application() {
    private val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        // Before anything can touch AppDirectory.instance, so the chain gets its snapshot.
        AppDirectory.install(this)
        // With no activity on screen, give back the artwork only the UI was using. Playback,
        // its notification and its controllers do not go through this.
        registerActivityLifecycleCallbacks(UiPresence(AppImageLoader::releaseMemoryCache))
        if (BuildConfig.DEBUG) {
            StrictMode.setThreadPolicy(
                StrictMode.ThreadPolicy.Builder()
                    .detectAll()
                    .penaltyLog()
                    .build()
            )
            StrictMode.setVmPolicy(
                StrictMode.VmPolicy.Builder()
                    .detectLeakedSqlLiteObjects()
                    .detectLeakedClosableObjects()
                    .detectLeakedRegistrationObjects()
                    .detectActivityLeaks()
                    .detectFileUriExposure()
                    .detectCleartextNetwork()
                    .apply {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) detectContentUriWithoutPermission()
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) detectImplicitDirectBoot()
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) detectIncorrectContextUse()
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) detectUnsafeIntentLaunch()
                    }
                    // Not detectAll(): untagged sockets fire on every OkHttp/ExoPlayer request.
                    .penaltyLog()
                    .build()
            )
        }
        // One central hook for "the user started a station", covering every entry point.
        StationPlayReporter(
            selections = SettingsRepository.stationSelections,
            isEnabled = { SettingsRepository(applicationContext).reportPlaysToDirectory.first() },
            directory = { AppDirectory.instance }
        ).start(applicationScope)
        // Re-renders the Quick Play widget as playback changes; idle unless one is placed.
        QuickPlayWidgetUpdater.startIfWidgetsPlaced(this)
        // Mirrors the last-played station and recents to the Wear app (Play only; a no-op
        // in the FOSS flavor, which has no Data Layer).
        WearStationPublisher.start(this, applicationScope)
        applicationScope.launch {
            try {
                BackgroundRefreshWorker.schedule(WorkManager.getInstance(this@SirApp))
            } catch (e: IllegalStateException) {
                // WorkManager is initialised by its startup provider; a host that skips
                // providers (Robolectric) has none, and that must not take the app down.
                Log.w("SirApp", "Background refresh not scheduled", e)
            }
        }
        // Speculative: no one has pressed play. The process also starts this way for Auto, a
        // media button, the widget or a sir:// link, so every entry point gets the same gate:
        // unmetered only, not under Data Saver or battery saver (PrewarmPolicy.Default).
        applicationScope.launch {
            val settings = SettingsRepository(applicationContext)
            if (settings.connectionPrewarmingEnabled.first()) {
                val result = StreamingHttpClientProvider.prewarmer(this@SirApp)
                    .prewarm(settings.mostPlayedSavedStations.first().map { it.streamUrl })
                Log.d("SirApp", "Prewarm ${result.decision}: ${result.hosts.size} host(s)")
            }
        }
    }
}
