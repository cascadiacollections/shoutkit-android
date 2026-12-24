@file:OptIn(ExperimentalMaterial3ExpressiveApi::class, ExperimentalMaterial3WindowSizeClassApi::class)

package com.cascadiacollections.sir

import android.Manifest
import android.app.SearchManager
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.annotation.VisibleForTesting
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.windowsizeclass.ExperimentalMaterial3WindowSizeClassApi
import androidx.compose.material3.windowsizeclass.WindowSizeClass
import androidx.compose.material3.windowsizeclass.calculateWindowSizeClass
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.core.content.ContextCompat
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.media3.common.Player
import com.cascadiacollections.sir.core.directory.RadioDirectory
import com.cascadiacollections.sir.core.directory.Tag
import com.cascadiacollections.sir.core.model.Station
import com.cascadiacollections.sir.core.persistence.SettingsRepository
import com.cascadiacollections.sir.core.persistence.TrackHistoryRepository
import com.cascadiacollections.sir.ui.FirstRunWelcomeHost
import com.cascadiacollections.sir.ui.LicensesScreen
import com.cascadiacollections.sir.ui.RadioUi
import com.cascadiacollections.sir.ui.ShakeToReportHost
import com.cascadiacollections.sir.ui.SirAppShell
import com.cascadiacollections.sir.ui.SirTab
import com.cascadiacollections.sir.ui.theme.SirTheme
import com.cascadiacollections.sir.ui.wantsListenSuggestions
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

private const val ACTION_SHORTCUT_PLAY = "com.cascadiacollections.sir.SHORTCUT_PLAY"

/**
 * Primary handheld entry point hosting the Compose shell, runtime permissions, Cast lifecycle,
 * dynamic shortcuts, and deep-link / voice-search hand-offs to [RadioPlaybackService].
 */
class MainActivity : ComponentActivity() {

    private val castDeviceDetector by lazy { CastDeviceDetector(this) }
    private val castFeatureManager by lazy { CastFeatureManager(this) }

    // Application context: the repository is captured by long-lived DataStore collectors,
    // so holding the Activity here would leak it for the life of those collectors.
    private val settingsRepository by lazy { SettingsRepository(applicationContext) }

    // Play reads the Install Referrer; FOSS is a no-op. Flavor source set picks the class.
    private val campaignGenreSource by lazy { CampaignGenreSourceImpl(applicationContext) }

    private val viewModel: RadioViewModel by viewModels {
        RadioViewModel.Factory(
            application = application,
            settingsRepository = settingsRepository
        )
    }

    // Must go through the ViewModelStore: a ViewModel built with remember never receives
    // onCleared(), so its DataStore collectors would outlive every destroyed Activity.
    private val browserViewModel: RadioBrowserViewModel by viewModels {
        RadioBrowserViewModel.Factory(
            directory = AppDirectory.instance,
            settingsRepository = settingsRepository,
            trackHistoryRepository = TrackHistoryRepository(applicationContext)
        )
    }

    // Surfaces a sir://station/{id} deep link into the Compose tree, mirroring how
    // CastDeviceDetector bridges its own StateFlow into RadioScreen via collectAsState().
    @VisibleForTesting
    internal val pendingStationId = MutableStateFlow<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)

        // Only detect Cast devices if module not already installed
        if (!castFeatureManager.isModuleInstalled()) {
            lifecycle.addObserver(castDeviceDetector)
        }

        // The intent is acted on once. A recreated activity (rotation, dark mode, a restore
        // after process death) is handed the same intent with saved state, and replaying it
        // resumed a paused stream, re-ran a voice search or switched back to a linked station.
        val launchIntent = intent.takeIf { savedInstanceState == null }

        // Handle home-screen shortcut: start playback immediately
        if (launchIntent?.action == ACTION_SHORTCUT_PLAY) {
            StationShortcuts.reportPlayUsed(this)
            ContextCompat.startForegroundService(
                this,
                Intent(this, RadioPlaybackService::class.java).apply {
                    action = RadioPlaybackService.ACTION_PLAY
                    putExtra(RadioPlaybackService.EXTRA_PLAY_TRIGGER, PlayTrigger.SHORTCUT.label)
                }
            )
        }
        handlePlayFromSearch(launchIntent)
        // On a TV the phone layout is the wrong screen for every entry point (voice search,
        // station links): the search has already gone to the service above, so hand the
        // rest to the TV home and get out of the way.
        if (TvActivity.isTelevision(this)) {
            startActivity(TvActivity.forward(this, launchIntent))
            finish()
            return
        }
        handleDeepLink(launchIntent, readInstallReferrer = true)

        enableEdgeToEdge()
        setContent {
            SirTheme {
                RadioScreen(
                    modifier = Modifier.fillMaxSize(),
                    windowSizeClass = calculateWindowSizeClass(this),
                    viewModel = viewModel,
                    browserViewModel = browserViewModel,
                    castDeviceDetector = castDeviceDetector,
                    castFeatureManager = castFeatureManager,
                    settingsRepository = settingsRepository,
                    pendingStationId = pendingStationId,
                    onDeepLinkConsumed = { pendingStationId.value = null }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleDeepLink(intent, readInstallReferrer = false)
        handlePlayFromSearch(intent)
    }

    override fun onDestroy() {
        super.onDestroy()
        castDeviceDetector.release()
        castFeatureManager.release()
    }

    private fun handleDeepLink(intent: Intent?, readInstallReferrer: Boolean) {
        StationDeepLink.stationId(intent)?.let { id ->
            pendingStationId.value = id
            StationShortcuts.reportStationUsed(this, id)
        }
        val genre = StationDeepLink.welcomeGenre(intent)
        if (genre == null && !readInstallReferrer) return
        lifecycleScope.launch {
            // The welcome link is explicit for this launch, so it is applied before
            // the referrer and the referrer will not overwrite it.
            if (genre != null) applyWelcomeGenre(genre, settingsRepository)
            if (readInstallReferrer) applyInstallReferrer(settingsRepository, campaignGenreSource)
        }
    }

    /**
     * Voice search ("Play [station name]") when SIR wasn't already the active media
     * app — the system delivers this as a plain intent to whichever app declared the
     * MEDIA_PLAY_FROM_SEARCH filter, rather than through a session. When SIR *is*
     * already active, the same search instead reaches
     * RadioPlaybackService.onSetMediaItems via the session directly.
     */
    private fun handlePlayFromSearch(intent: Intent?) {
        val query = intent
            ?.takeIf { it.action == MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH }
            ?.getStringExtra(SearchManager.QUERY)
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: return
        ContextCompat.startForegroundService(
            this,
            Intent(this, RadioPlaybackService::class.java).apply {
                action = RadioPlaybackService.ACTION_PLAY_FROM_SEARCH
                putExtra(RadioPlaybackService.EXTRA_SEARCH_QUERY, query)
            }
        )
    }
}

/**
 * Root Compose UI for the handheld experience, wiring permissions, shortcuts, deep links,
 * first-run welcome, and the three-tab [SirAppShell].
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RadioScreen(
    windowSizeClass: WindowSizeClass,
    viewModel: RadioViewModel,
    browserViewModel: RadioBrowserViewModel,
    castFeatureManager: CastFeatureManager,
    settingsRepository: SettingsRepository,
    modifier: Modifier = Modifier,
    castDeviceDetector: CastDeviceDetector? = null,
    pendingStationId: StateFlow<String?> = MutableStateFlow(null),
    onDeepLinkConsumed: () -> Unit = {}
) {
    val context = LocalContext.current
    val inspectionMode = LocalInspectionMode.current

    // Shell state
    var selectedTab by rememberSaveable { mutableStateOf(SirTab.LISTEN) }
    var showLicenses by rememberSaveable { mutableStateOf(false) }
    var reportRequests by rememberSaveable { mutableIntStateOf(0) }

    // Cast state
    val castDevicesAvailable by castDeviceDetector?.castDevicesAvailable?.collectAsState()
        ?: remember { mutableStateOf(false) }
    val castModuleState by castFeatureManager.moduleState.collectAsState()

    // Auto-download Cast module when devices detected
    LaunchedEffect(castDevicesAvailable, castModuleState) {
        if (castDevicesAvailable && castModuleState is CastModuleState.NotInstalled) {
            val chromecastEnabled = settingsRepository.chromecastEnabled.first()
            if (chromecastEnabled) {
                castFeatureManager.installCastModule()
            }
        }
    }

    // Predictive back gesture: back from any tab returns to listen rather than exiting
    BackHandler(enabled = selectedTab != SirTab.LISTEN) {
        selectedTab = SirTab.LISTEN
    }

    if (inspectionMode) {
        RadioUi(
            modifier = modifier,
            isConnected = true,
            isPlaying = false,
            isBuffering = false,
            showSettingsButton = true,
            onToggle = {},
            onSettingsClick = {}
        )
        return
    }
    val uiState by viewModel.uiState.collectAsState()
    val browserState by browserViewModel.uiState.collectAsState()
    val yourStations by browserViewModel.yourStations.collectAsState()
    val savedStationIds = remember(browserState.savedStations) {
        browserState.savedStations.mapTo(HashSet()) { it.id }
    }
    // The stations "Hide from Recently Played" can act on: saved ones too, which stay on the
    // listen tab but leave the recents lists of the TV, the car and the watch.
    val hideableStationIds = remember(browserState.recentStations, browserState.hiddenRecentStationIds) {
        browserState.shownRecentStations.mapTo(HashSet()) { it.id }
    }

    // Runtime permission requests: POST_NOTIFICATIONS (API 33+), BLUETOOTH_CONNECT (API 31+)
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {}
    LaunchedEffect(Unit) {
        val toRequest = buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
                PackageManager.PERMISSION_GRANTED
            ) {
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) !=
                PackageManager.PERMISSION_GRANTED
            ) {
                add(Manifest.permission.BLUETOOTH_CONNECT)
            }
        }
        toRequest.takeIf { it.isNotEmpty() }?.let { permissionLauncher.launch(it.toTypedArray()) }
    }

    // Dynamic per-station home-screen shortcuts, ranked by play count so the shortcuts
    // that survive the launcher's cap are the ones actually worth a quick-launch slot.
    val mostPlayedStations by settingsRepository.mostPlayedSavedStations.collectAsState(initial = emptyList())
    LaunchedEffect(mostPlayedStations) {
        StationShortcuts.update(context, mostPlayedStations)
    }

    val pendingId by pendingStationId.collectAsState()
    LaunchedEffect(pendingId) {
        val id = pendingId ?: return@LaunchedEffect
        if (StationDeepLink.play(id, AppDirectory.instance, settingsRepository)) {
            selectedTab = SirTab.LISTEN
        }
        onDeepLinkConsumed()
    }

    SirAppShell(
        modifier = modifier,
        windowSizeClass = windowSizeClass,
        uiState = uiState,
        selectedTab = selectedTab,
        onSelectTab = { selectedTab = it },
        onToggle = { viewModel.togglePlayback() },
        onToggleFavorite = { viewModel.toggleFavorite() },
        heardTracks = browserState.heardTracks,
        onClearHeardTracks = { browserViewModel.clearHeardTracks() },
        settingsRepository = settingsRepository,
        castFeatureManager = castFeatureManager,
        onOpenLicenses = { showLicenses = true },
        onReportProblem = { reportRequests += 1 },
        yourStations = yourStations,
        listenSuggestions = listenSuggestions(yourStations),
        savedStationIds = savedStationIds,
        onPlayStation = browserViewModel::playStation,
        onStationSaveToggle = { station, isSaved ->
            if (isSaved) browserViewModel.removeStation(station.id) else browserViewModel.saveStation(station)
        },
        hideableStationIds = hideableStationIds,
        onHideRecentStation = { browserViewModel.hideRecentStation(it.id) },
        onUnhideRecentStation = { browserViewModel.unhideRecentStation(it.id) }
    )

    ShakeToReportHost(
        settingsRepository = settingsRepository,
        reportRequests = reportRequests,
        onReportRequest = { reportRequests = 0 }
    )

    // Open Source Licenses. This BackHandler is composed after (and thus takes dispatcher
    // priority over) the tab-reset handler above while the overlay is showing, so back closes
    // Licenses first rather than silently resetting the tab underneath it.
    if (showLicenses) {
        BackHandler(enabled = true) {
            showLicenses = false
        }
        LicensesScreen(onBack = { showLicenses = false })
    }

    // First-run welcome. The host waits until DataStore says the welcome is still due,
    // so returning users never see it flash. A chosen genre opens Browse on that tag;
    // leaving the chips off keeps the Listen tab.
    val genreOwner = LocalViewModelStoreOwner.current
    val linkedGenre by settingsRepository.browseGenreRequest.collectAsState()
    LaunchedEffect(linkedGenre) {
        val genre = linkedGenre ?: return@LaunchedEffect
        genreOwner?.let { owner ->
            selectBrowseGenre(genre, owner, AppDirectory.instance)
        }
        selectedTab = SirTab.BROWSE
        settingsRepository.consumeBrowseGenre()
    }
    if (!showLicenses) {
        FirstRunWelcomeHost(
            repository = settingsRepository,
            onChooseGenre = { genre ->
                genreOwner?.let { owner ->
                    selectBrowseGenre(genre, owner, AppDirectory.instance)
                }
                selectedTab = SirTab.BROWSE
            }
        )
    }

    // Metered network warning dialog (shown once per session on cellular)
    if (uiState.showMeteredWarning) {
        AlertDialog(
            onDismissRequest = { viewModel.dismissMeteredWarning() },
            title = { Text(stringResource(R.string.metered_network_title)) },
            text = { Text(stringResource(R.string.metered_network_message)) },
            confirmButton = {
                TextButton(onClick = { viewModel.dismissMeteredWarning() }) {
                    Text(stringResource(R.string.metered_network_dismiss))
                }
            }
        )
    }
}

/**
 * Popular stations for the listen tab of a listener who has few stations of their own yet
 * ([own] is `null` while those are still being read): something real to tap on a first run.
 * They come from the browse tab's view model, so the two tabs show the same list from one
 * request, and a listener with stations asks for nothing here. Which of them are shown, and
 * for how long, is the screen's business ([com.cascadiacollections.sir.ui.HeldSuggestions]).
 */
@Composable
private fun listenSuggestions(own: List<Station>?): List<Station> =
    if (wantsListenSuggestions(own)) popularStations() else emptyList()

@Composable
private fun popularStations(
    searchViewModel: SearchViewModel = viewModel(factory = SearchViewModel.Factory(AppDirectory.instance))
): List<Station> {
    val state by searchViewModel.uiState.collectAsState()
    return state.popularStations
}

/**
 * Selects [genre] on the activity's [SearchViewModel], the same instance Browse uses,
 * so the chip confirmed on the welcome is already loaded when that tab appears.
 * Allow-listed again here: this is the last step before a directory lookup.
 */
internal fun selectBrowseGenre(genre: String, owner: ViewModelStoreOwner, directory: RadioDirectory) {
    val allowed = allowListedGenre(genre) ?: return
    ViewModelProvider(
        owner,
        SearchViewModel.Factory(directory)
    )[SearchViewModel::class.java].selectGenre(Tag(allowed))
}

// --- Player extension ---

/** Whether the player is configured to play and has buffered past initial startup. */
internal val Player.isActuallyPlaying: Boolean
    get() = playWhenReady && playbackState == Player.STATE_READY

// --- Previews ---

@Preview(showBackground = true, name = "Idle")
@Composable
private fun RadioScreenPreview() {
    SirTheme {
        RadioUi(
            modifier = Modifier.fillMaxSize(),
            isConnected = true,
            isPlaying = false,
            isBuffering = false,
            showSettingsButton = true,
            onSettingsClick = {},
            onToggle = {}
        )
    }
}

@Preview(showBackground = true, name = "Playing with Metadata")
@Composable
private fun RadioScreenPlayingPreview() {
    SirTheme {
        RadioUi(
            modifier = Modifier.fillMaxSize(),
            isConnected = true,
            isPlaying = true,
            isBuffering = false,
            trackTitle = "Sweet Home Alabama",
            artist = "Lynyrd Skynyrd",
            showSettingsButton = true,
            onSettingsClick = {},
            onToggle = {}
        )
    }
}
