@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3WindowSizeClassApi::class)

package com.cascadiacollections.sir.ui

import android.content.Intent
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
import com.cascadiacollections.sir.CastFeatureManager
import com.cascadiacollections.sir.CastModuleState
import com.cascadiacollections.sir.LiveAudioLevels
import com.cascadiacollections.sir.R
import com.cascadiacollections.sir.RadioUiState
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
 * tab changes; each tab supplies content only. The mini player is hidden on the listen tab,
 * where the full transport controls are already on screen, but stays mounted (with an idle
 * placeholder) on every other tab so its slot never changes height as playback state changes.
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
    onReportProblem: () -> Unit = {}
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    var showTrackHistory by remember { mutableStateOf(false) }
    var showRecentlyHeard by remember { mutableStateOf(false) }
    val chromecastEnabled by settingsRepository.chromecastEnabled.collectAsState(initial = false)
    val showVisualizer by settingsRepository.showVisualizer.collectAsState(initial = true)
    val sleepTimer by settingsRepository.sleepTimerDuration.collectAsState(initial = SleepTimerDuration.OFF)
    val scope = rememberCoroutineScope()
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
                        label = { Text(stringResource(tab.labelRes)) },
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
                    TopAppBar(
                        // Material's top app bar does not mark its title as a heading.
                        title = {
                            Text(
                                text = stringResource(selectedTab.labelRes),
                                modifier = Modifier.semantics { heading() }
                            )
                        },
                        actions = {
                            if (uiState.isPlaying && uiState.trackTitle != null) {
                                IconButton(onClick = {
                                    val shareText = listOfNotNull(uiState.trackTitle, uiState.artist)
                                        .joinToString(" — ")
                                    context.startActivity(
                                        Intent.createChooser(
                                            Intent(Intent.ACTION_SEND).apply {
                                                type = "text/plain"
                                                putExtra(
                                                    Intent.EXTRA_TEXT,
                                                    resources.getString(R.string.share_now_playing, shareText)
                                                )
                                            },
                                            null
                                        )
                                    )
                                }) {
                                    Icon(
                                        imageVector = Icons.Default.Share,
                                        contentDescription = stringResource(R.string.share),
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            // The history belongs to what is playing, so it lives with the player.
                            if (selectedTab == SirTab.LISTEN && uiState.trackHistory.isNotEmpty()) {
                                IconButton(onClick = { showTrackHistory = true }) {
                                    Icon(
                                        imageVector = Icons.Default.History,
                                        contentDescription = stringResource(R.string.track_history_title),
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            if (chromecastEnabled && castModuleState !is CastModuleState.Unavailable) {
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
                },
                bottomBar = {
                    // Always mounted (outside Listen, which already shows full transport controls
                    // inline) so the bar's height never changes as playback starts/stops — only its
                    // content swaps between the idle placeholder and the live now-playing row.
                    if (selectedTab != SirTab.LISTEN) {
                        MiniPlayer(
                            state = uiState,
                            onToggle = onToggle,
                            onClick = { onSelectTab(SirTab.LISTEN) },
                            showVisualizer = showVisualizer,
                            audioLevels = LiveAudioLevels.levels
                        )
                    }
                },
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
                        onToggle = onToggle
                    )

                    SirTab.BROWSE -> BrowseScreen(
                        settingsRepository = settingsRepository,
                        playbackStatus = uiState.status,
                        playbackFailure = uiState.displayedFailure,
                        modifier = contentModifier
                    )

                    SirTab.LIBRARY -> LibraryScreen(
                        settingsRepository = settingsRepository,
                        playbackStatus = uiState.status,
                        playbackFailure = uiState.displayedFailure,
                        onOpenRecentlyHeard = { showRecentlyHeard = true },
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
