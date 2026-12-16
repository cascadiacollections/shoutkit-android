package com.cascadiacollections.sir

import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.cascadiacollections.sir.core.model.Station
import com.cascadiacollections.sir.core.model.StationQuery
import com.cascadiacollections.sir.core.persistence.SettingsRepository
import com.cascadiacollections.sir.core.persistence.StationCollections
import com.cascadiacollections.sir.core.persistence.TrackHistoryRepository
import com.cascadiacollections.sir.ui.RetryOnReturn
import com.cascadiacollections.sir.ui.TvHomeScreen
import com.cascadiacollections.sir.ui.TvPopular
import com.cascadiacollections.sir.ui.rememberTvSearchState
import com.cascadiacollections.sir.ui.theme.SirTheme
import kotlinx.coroutines.launch

/**
 * The Android TV entry point (LEANBACK_LAUNCHER), ShoutKit's tvOS app: one D-pad-driven
 * screen with a now-playing banner over station search and the My Stations, Recent
 * and Popular shelves.
 *
 * Playback, recents and the directory are the phone app's own — the same service, view
 * models and [AppDirectory] — so the TV only adds a layout built for the remote. Entry
 * points that only [MainActivity] declares (voice search, `sir://station` links) are
 * forwarded here on a TV; see [forward].
 */
class TvActivity : ComponentActivity() {

    private val settingsRepository by lazy { SettingsRepository(applicationContext) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) playLinkedStation(intent)
        setContent {
            SirTheme(darkTheme = true) {
                val radio: RadioViewModel = viewModel(
                    factory = RadioViewModel.Factory(
                        application = applicationContext as Application,
                        settingsRepository = settingsRepository
                    )
                )
                val browser: RadioBrowserViewModel = viewModel(
                    factory = RadioBrowserViewModel.Factory(
                        directory = AppDirectory.instance,
                        settingsRepository = settingsRepository,
                        trackHistoryRepository = TrackHistoryRepository(applicationContext)
                    )
                )
                val radioState by radio.uiState.collectAsState()
                val browserState by browser.uiState.collectAsState()
                // Stations hidden from the phone's Recently Played shelf; null until read, so a
                // hidden station never flashes onto the shelf first.
                val hiddenRecents by settingsRepository.hiddenRecentStationIds
                    .collectAsState(initial = null)
                // Bumped by Retry; keys the load so a failed shelf can be fetched again.
                var popularAttempt by rememberSaveable { mutableIntStateOf(0) }
                val popular by produceState<TvPopular>(TvPopular.Loading, popularAttempt) {
                    value = TvPopular.Loading
                    value = AppDirectory.instance.topStations(POPULAR_LIMIT).fold(
                        onSuccess = { TvPopular.Loaded(it) },
                        onFailure = { TvPopular.Failed }
                    )
                }
                val search = rememberTvSearchState { query ->
                    AppDirectory.instance.search(StationQuery(query, SEARCH_LIMIT))
                }
                // Back in the foreground or back online: a failed shelf or search loads again.
                RetryOnReturn {
                    if (popular == TvPopular.Failed) popularAttempt++
                    search.retryFailed()
                }

                TvHomeScreen(
                    radio = radioState,
                    audioLevels = LiveAudioLevels.levels,
                    recents = recentShelf(browserState.recentStations, hiddenRecents),
                    popular = popular,
                    onStationSelected = { station: Station ->
                        // As on tvOS, choosing the station already playing toggles it.
                        if (station.id == radioState.station?.id) {
                            radio.togglePlayback()
                        } else {
                            browser.playStation(station)
                        }
                    },
                    onTogglePlayback = radio::togglePlayback,
                    onStop = radio::stop,
                    onRetryPopular = { popularAttempt++ },
                    saved = browserState.savedStations,
                    search = search.result,
                    onSearch = search.submit,
                    onToggleSave = { station: Station -> browser.toggleSaved(station) }
                )
            }
        }
    }

    private fun RadioBrowserViewModel.toggleSaved(station: Station) {
        if (isStationSaved(station)) removeStation(station.id) else saveStation(station)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        playLinkedStation(intent)
    }

    private fun playLinkedStation(intent: Intent?) {
        val id = StationDeepLink.stationId(intent) ?: return
        lifecycleScope.launch {
            StationDeepLink.play(id, AppDirectory.instance, settingsRepository)
        }
    }

    companion object {
        // ShoutKit's TVRootView: ten recents, thirty popular stations.
        private const val RECENT_LIMIT = 10

        /**
         * The Recent shelf: the phone's Recently Played rules ([StationCollections.recentShelf])
         * over ten stations, so a station hidden on the phone is hidden here too. Empty until
         * [hiddenIds] has been read.
         */
        internal fun recentShelf(recents: List<Station>, hiddenIds: Set<String>?): List<Station> =
            hiddenIds?.let { StationCollections.recentShelf(recents, it, RECENT_LIMIT) }.orEmpty()
        private const val POPULAR_LIMIT = 30
        private const val SEARCH_LIMIT = 40

        /** Whether this device is a TV, where [MainActivity] hands over to this activity. */
        fun isTelevision(context: Context): Boolean =
            (context.resources.configuration.uiMode and Configuration.UI_MODE_TYPE_MASK) ==
                Configuration.UI_MODE_TYPE_TELEVISION

        /** [original]'s link (if any) re-addressed to the TV home. */
        fun forward(context: Context, original: Intent?): Intent = Intent(context, TvActivity::class.java).apply {
            action = original?.action
            data = original?.data
        }
    }
}
