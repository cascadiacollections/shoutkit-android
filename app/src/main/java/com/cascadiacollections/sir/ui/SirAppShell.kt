@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3WindowSizeClassApi::class)

package com.cascadiacollections.sir.ui

import android.content.Intent
import android.content.res.Resources
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteItem
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteScaffold
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteType
import androidx.compose.material3.windowsizeclass.ExperimentalMaterial3WindowSizeClassApi
import androidx.compose.material3.windowsizeclass.WindowSizeClass
import androidx.compose.material3.windowsizeclass.WindowWidthSizeClass
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import com.cascadiacollections.sir.CastFeatureManager
import com.cascadiacollections.sir.CastModuleState
import com.cascadiacollections.sir.LiveAudioLevels
import com.cascadiacollections.sir.R
import com.cascadiacollections.sir.RadioUiState
import com.cascadiacollections.sir.core.model.Station
import com.cascadiacollections.sir.core.persistence.HeardTrack
import com.cascadiacollections.sir.core.persistence.SettingsRepository
import com.cascadiacollections.sir.core.playback.SleepTimerDuration
import com.cascadiacollections.sir.displayedFailure
import com.cascadiacollections.sir.status
import com.cascadiacollections.sir.ui.icons.History
import kotlinx.coroutines.launch

/**
 * The four-tab app shell.
 *
 * The shell owns the scaffold so that the mini player and navigation chrome persist across
 * tab changes; each tab supplies content only. The mini player is hidden on the listen tab
 * while the player card is on screen, and shown there once the card has scrolled out of sight
 * (a tap on it then brings the card back); it stays mounted (with an idle placeholder) on
 * every other tab so its slot never changes height as playback state changes.
 *
 * The listen tab shows [yourStations] under the player (`null` while they are being read);
 * hiding one of them offers an Undo in the shell's snackbar. [listenSuggestions] are popular
 * stations to offer under them while the listener has few of their own.
 *
 * Navigation renders as a bottom bar on compact widths and a rail on medium/expanded widths
 * (tablets, unfolded foldables) via [NavigationSuiteScaffold], driven by [windowSizeClass]
 * computed once by the caller.
 */
@Composable
fun SirAppShell(
    uiState: RadioUiState,
    selectedTab: SirTab,
    onSelectTab: (SirTab) -> Unit,
    onToggle: () -> Unit,
    heardTracks: List<HeardTrack>,
    onClearHeardTracks: () -> Unit,
    settingsRepository: SettingsRepository,
    castFeatureManager: CastFeatureManager,
    onOpenLicenses: () -> Unit,
    windowSizeClass: WindowSizeClass,
    modifier: Modifier = Modifier,
    onToggleFavorite: () -> Unit = {},
    onReportProblem: () -> Unit = {},
    yourStations: List<Station>? = emptyList(),
    savedStationIds: Set<String> = emptySet(),
    onPlayStation: (Station) -> Unit = {},
    onStationSaveToggle: (Station, Boolean) -> Unit = { _, _ -> },
    onHideRecentStation: (Station) -> Unit = {},
    onUnhideRecentStation: (Station) -> Unit = {},
    listenSuggestions: List<Station> = emptyList(),
    hideableStationIds: Set<String> = emptySet()
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    var showTrackHistory by remember { mutableStateOf(false) }
    var showRecentlyHeard by remember { mutableStateOf(false) }
    val chromecastEnabled by settingsRepository.chromecastEnabled.collectAsState(initial = false)
    val showVisualizer by settingsRepository.showVisualizer.collectAsState(initial = true)
    val sleepTimer by settingsRepository.sleepTimerDuration.collectAsState(initial = SleepTimerDuration.OFF)
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    var focusBrowseSearch by remember { mutableStateOf(false) }
    // The listen tab's player card has scrolled away; and a count of the requests to bring it back.
    var listenPlayerOffScreen by remember { mutableStateOf(false) }
    var listenScrollToTop by remember { mutableIntStateOf(0) }
    // "Find stations" is a search: straight to Browse's field, keyboard up.
    val findStations = {
        focusBrowseSearch = true
        onSelectTab(SirTab.BROWSE)
    }
    val castModuleState by castFeatureManager.moduleState.collectAsState()
    val isWideLayout = windowSizeClass.widthSizeClass != WindowWidthSizeClass.Compact
    val layoutType = if (isWideLayout) {
        NavigationSuiteType.NavigationRail
    } else {
        NavigationSuiteType.NavigationBar
    }

    // A Box so the Recently Heard overlay stacks over the whole shell, nav chrome included.
    Box(modifier = modifier) {
        NavigationSuiteScaffold(
            modifier = Modifier.fillMaxSize(),
            navigationItems = {
                SirTab.entries.forEach { tab ->
                    NavigationSuiteItem(
                        selected = tab == selectedTab,
                        onClick = { onSelectTab(tab) },
                        icon = {
                            // The label below names the tab; describing the icon as well made
                            // TalkBack say "Listen, Listen".
                            Icon(imageVector = tab.icon, contentDescription = null)
                        },
                        // Heavier on the selected tab: the indicator behind its icon is a
                        // tint a shade from the bar, which is not much to go on by itself.
                        label = {
                            Text(
                                text = stringResource(tab.labelRes),
                                fontWeight = if (tab == selectedTab) FontWeight.Bold else null
                            )
                        },
                        navigationSuiteType = layoutType
                    )
                }
            },
            navigationSuiteType = layoutType,
            // In the rail (landscape phones, tablets) the four tabs sit in the middle of the
            // edge, within reach of a thumb, instead of bunched under the status bar.
            navigationItemVerticalArrangement = Arrangement.Center
        ) {
            Scaffold(
                topBar = {
                    // Browse's search field is its top bar (see BrowseContent).
                    if (selectedTab != SirTab.BROWSE) {
                        ShellTopBar(
                            selectedTab = selectedTab,
                            uiState = uiState,
                            showCast = chromecastEnabled && castModuleState !is CastModuleState.Unavailable,
                            onShowTrackHistory = { showTrackHistory = true }
                        )
                    }
                },
                bottomBar = {
                    // Always mounted outside Listen, so the bar's height never changes as playback
                    // starts/stops — only its content swaps between the idle placeholder and the
                    // live now-playing row. On Listen the player card has the controls, until it
                    // is scrolled out of sight: then the bar stands in for it.
                    if (showsMiniPlayer(selectedTab, listenPlayerOffScreen)) {
                        MiniPlayer(
                            state = uiState,
                            onToggle = onToggle,
                            onClick = {
                                if (selectedTab == SirTab.LISTEN) listenScrollToTop++ else onSelectTab(SirTab.LISTEN)
                            },
                            showVisualizer = showVisualizer,
                            audioLevels = LiveAudioLevels.levels
                        )
                    }
                },
                snackbarHost = { SnackbarHost(snackbarHostState) },
                containerColor = MaterialTheme.colorScheme.background
            ) { paddingValues ->
                val contentModifier = Modifier
                    .fillMaxSize()
                    .padding(paddingValues)

                when (selectedTab) {
                    SirTab.LISTEN -> ListenScreen(
                        state = uiState,
                        modifier = contentModifier,
                        isWideLayout = isWideLayout,
                        showVisualizer = showVisualizer,
                        audioLevels = LiveAudioLevels.levels,
                        onToggleFavorite = onToggleFavorite,
                        sleepTimer = sleepTimer,
                        onSleepTimer = { duration ->
                            scope.launch { applySleepTimer(context, settingsRepository, duration) }
                        },
                        stations = yourStations,
                        savedStationIds = savedStationIds,
                        onPlayStation = onPlayStation,
                        onSaveToggle = onStationSaveToggle,
                        onHideStation = { station ->
                            onHideRecentStation(station)
                            scope.launch {
                                snackbarHostState.offerUndo(
                                    message = resources.getString(R.string.recently_played_removed),
                                    undoLabel = resources.getString(R.string.undo),
                                    onUndo = { onUnhideRecentStation(station) }
                                )
                            }
                        },
                        onFindStations = findStations,
                        suggestions = listenSuggestions,
                        hideableStationIds = hideableStationIds,
                        scrollToTop = listenScrollToTop,
                        onPlayerOffScreen = { listenPlayerOffScreen = it },
                        onToggle = onToggle
                    )

                    SirTab.BROWSE -> BrowseScreen(
                        settingsRepository = settingsRepository,
                        playbackStatus = uiState.status,
                        playbackFailure = uiState.displayedFailure,
                        focusSearch = focusBrowseSearch,
                        onSearchFocus = { focusBrowseSearch = false },
                        // Browse has no top bar of its own, so Cast sits with its search field.
                        searchBarActions = {
                            if (chromecastEnabled && castModuleState !is CastModuleState.Unavailable) {
                                CastButton()
                            }
                        },
                        modifier = contentModifier
                    )

                    SirTab.LIBRARY -> LibraryScreen(
                        settingsRepository = settingsRepository,
                        playbackStatus = uiState.status,
                        playbackFailure = uiState.displayedFailure,
                        onOpenRecentlyHeard = { showRecentlyHeard = true },
                        onFindStations = findStations,
                        modifier = contentModifier
                    )

                    SirTab.SETTINGS -> SettingsContent(
                        settingsRepository = settingsRepository,
                        castFeatureManager = castFeatureManager,
                        modifier = contentModifier,
                        onOpenLicenses = onOpenLicenses,
                        onReportProblem = onReportProblem
                    )
                }
            }
        }

        // Full-screen drill-in from the Library tab. Composed after the scaffold so it draws on
        // top, and its BackHandler is registered last so back closes it before any tab reset.
        if (showRecentlyHeard) {
            BackHandler { showRecentlyHeard = false }
            RecentlyHeardScreen(
                tracks = heardTracks,
                onBack = { showRecentlyHeard = false },
                onClear = onClearHeardTracks,
                modifier = Modifier.fillMaxSize()
            )
        }
    }

    if (showTrackHistory) {
        TrackHistorySheet(
            history = uiState.trackHistory,
            onDismiss = { showTrackHistory = false }
        )
    }
}

/**
 * The title bar of every tab but Browse. The listen tab's actions (share, track history, the
 * overflow) keep their places whatever is playing.
 */
@Composable
internal fun ShellTopBar(
    selectedTab: SirTab,
    uiState: RadioUiState,
    showCast: Boolean,
    onShowTrackHistory: () -> Unit
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    TopAppBar(
        // Material's top app bar does not mark its title as a heading.
        title = {
            Text(
                text = stringResource(selectedTab.labelRes),
                modifier = Modifier.semantics { heading() }
            )
        },
        actions = {
            // Sharing and the history are about what is on the player, so they are
            // offered beside it, always in the same places: a button that comes and
            // goes moves its neighbours from under a thumb.
            if (selectedTab == SirTab.LISTEN) {
                IconButton(
                    onClick = {
                        val shareText = uiState.shareContent().text(resources)
                        context.startActivity(
                            Intent.createChooser(
                                Intent(Intent.ACTION_SEND).apply {
                                    type = "text/plain"
                                    putExtra(Intent.EXTRA_TEXT, shareText)
                                },
                                null
                            )
                        )
                    }
                ) {
                    Icon(
                        imageVector = Icons.Default.Share,
                        contentDescription = stringResource(R.string.share)
                    )
                }
                IconButton(
                    enabled = uiState.trackHistory.isNotEmpty(),
                    onClick = onShowTrackHistory
                ) {
                    Icon(
                        imageVector = Icons.Default.History,
                        contentDescription = stringResource(R.string.track_history_title)
                    )
                }
            }
            if (showCast) {
                CastButton()
            }
            if (selectedTab == SirTab.LISTEN) {
                NowPlayingOverflow(trackViewUrl = uiState.trackViewUrl)
            }
        },
        colors = TopAppBarDefaults.topAppBarColors(
            containerColor = MaterialTheme.colorScheme.background
        )
    )
}

/**
 * Whether the mini player is shown: on every tab but Listen, whose card has the controls, and
 * on Listen once that card has scrolled out of reach.
 */
internal fun showsMiniPlayer(selectedTab: SirTab, listenPlayerOffScreen: Boolean): Boolean =
    selectedTab != SirTab.LISTEN || listenPlayerOffScreen

/** What the listen tab's Share sends. */
internal sealed interface ShareContent {
    /** A track that is playing now: "Now playing on Shoutkit: <title — artist>". */
    data class Track(val line: String) : ShareContent

    /** A station that is chosen, with nothing to say about a track: "Listen to <name> on Shoutkit". */
    data class StationOnly(val name: String) : ShareContent

    /** No station chosen: the app's name. */
    data object App : ShareContent
}

/**
 * What Share sends: the track while one is playing, otherwise the station, so there is always
 * something to share and the button is never dead, and "now playing" is only said of
 * something that is.
 */
internal fun RadioUiState.shareContent(): ShareContent {
    val track = listOfNotNull(trackTitle, artist).joinToString(" — ")
    val name = station?.name?.takeIf { it.isNotBlank() }
    return when {
        isPlaying && track.isNotEmpty() -> ShareContent.Track(track)
        name != null -> ShareContent.StationOnly(name)
        else -> ShareContent.App
    }
}

private fun ShareContent.text(resources: Resources): String = when (this) {
    is ShareContent.Track -> resources.getString(R.string.share_now_playing, line)
    is ShareContent.StationOnly -> resources.getString(R.string.share_station, name)
    ShareContent.App -> resources.getString(R.string.station_name)
}

/**
 * Shows [message] with an [undoLabel] action and calls [onUndo] if it is taken. One undo at a
 * time: a second one replaces the first's snackbar.
 */
internal suspend fun SnackbarHostState.offerUndo(message: String, undoLabel: String, onUndo: () -> Unit) {
    currentSnackbarData?.dismiss()
    val result = showSnackbar(message = message, actionLabel = undoLabel, duration = SnackbarDuration.Short)
    if (result == SnackbarResult.ActionPerformed) onUndo()
}
