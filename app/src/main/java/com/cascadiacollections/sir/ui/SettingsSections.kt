package com.cascadiacollections.sir.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import com.cascadiacollections.sir.BuildConfig
import com.cascadiacollections.sir.R
import com.cascadiacollections.sir.SpatialAudio
import com.cascadiacollections.sir.core.persistence.SettingsRepository
import com.cascadiacollections.sir.report.ShakeToReportDefaults
import kotlinx.coroutines.launch

/**
 * Settings → Playback: options that change how playback starts rather than how it sounds.
 * The sleep timer and equalizer above it predate the heading and stay where they are.
 */
@Composable
internal fun PlaybackSettingsSection(settingsRepository: SettingsRepository, modifier: Modifier = Modifier) {
    val scope = rememberCoroutineScope()
    val prewarm by settingsRepository.connectionPrewarmingEnabled.collectAsState(initial = false)
    val loopBroadcasts by settingsRepository.loopFinishedBroadcasts.collectAsState(initial = false)
    val skipAdBreaks by settingsRepository.skipAdBreaks.collectAsState(initial = false)
    val spatialAudio by settingsRepository.spatialAudioEnabled.collectAsState(initial = false)
    val showVisualizer by settingsRepository.showVisualizer.collectAsState(initial = true)
    val context = LocalContext.current
    val spatialSupported = remember { SpatialAudio.isSupported(context) }

    Column(modifier = modifier) {
        SettingsSectionHeading(stringResource(R.string.playback_heading))
        // Read once at launch by SirApp, so a change takes effect from the next launch.
        SettingsSwitchItem(
            title = stringResource(R.string.prewarm_connections),
            summary = stringResource(R.string.prewarm_connections_summary),
            checked = prewarm,
            onCheckedChange = { enabled -> scope.launch { settingsRepository.setConnectionPrewarmingEnabled(enabled) } }
        )
        // Read live by RadioPlaybackService, so a change applies to whatever is playing now.
        SettingsSwitchItem(
            title = stringResource(R.string.loop_finished_broadcasts),
            summary = stringResource(R.string.loop_finished_broadcasts_summary),
            checked = loopBroadcasts,
            onCheckedChange = { enabled -> scope.launch { settingsRepository.setLoopFinishedBroadcasts(enabled) } }
        )
        // Read live by RadioPlaybackService (HLS playlist parser + ICY metadata muter).
        SettingsSwitchItem(
            title = stringResource(R.string.skip_ad_breaks),
            summary = stringResource(R.string.skip_ad_breaks_summary),
            checked = skipAdBreaks,
            onCheckedChange = { enabled -> scope.launch { settingsRepository.setSkipAdBreaks(enabled) } }
        )
        // Only where the device has a spatializer; read live by RadioPlaybackService.
        if (spatialSupported) {
            SettingsSwitchItem(
                title = stringResource(R.string.spatial_audio),
                summary = stringResource(R.string.spatial_audio_summary),
                checked = spatialAudio,
                onCheckedChange = { enabled -> scope.launch { settingsRepository.setSpatialAudioEnabled(enabled) } }
            )
        }
        // Read live by Now Playing. Not tied to battery saver: the meter is about ten small FFTs
        // a second, and stopping it there made the bars look broken on iOS.
        SettingsSwitchItem(
            title = stringResource(R.string.show_visualizer),
            summary = stringResource(R.string.show_visualizer_summary),
            checked = showVisualizer,
            onCheckedChange = { enabled -> scope.launch { settingsRepository.setShowVisualizer(enabled) } }
        )
    }
}

/**
 * Settings → Feedback: shake-to-report toggle and an accessible Report a Problem row
 * that opens the same sheet without using the accelerometer.
 */
@Composable
internal fun FeedbackSettingsSection(
    settingsRepository: SettingsRepository,
    onReportProblem: () -> Unit,
    modifier: Modifier = Modifier
) {
    val scope = rememberCoroutineScope()
    val defaultEnabled = remember {
        ShakeToReportDefaults.enabledByDefault(
            debug = BuildConfig.DEBUG,
            versionName = BuildConfig.VERSION_NAME,
            buildType = BuildConfig.BUILD_TYPE
        )
    }
    val shakeEnabledFlow = remember(settingsRepository, defaultEnabled) {
        settingsRepository.shakeToReportEnabled(defaultEnabled)
    }
    val shakeEnabled by shakeEnabledFlow.collectAsState(initial = defaultEnabled)

    Column(modifier = modifier) {
        HorizontalDivider(modifier = Modifier.padding(top = 8.dp))
        SettingsSectionHeading(stringResource(R.string.feedback_heading))
        SettingsSwitchItem(
            title = stringResource(R.string.shake_to_report),
            summary = stringResource(R.string.shake_to_report_summary),
            checked = shakeEnabled,
            onCheckedChange = { enabled ->
                scope.launch { settingsRepository.setShakeToReportEnabled(enabled) }
            }
        )
        ListItem(
            modifier = Modifier.clickable(onClick = onReportProblem),
            supportingContent = { Text(stringResource(R.string.report_problem_summary)) }
        ) {
            Text(stringResource(R.string.report_problem))
        }
    }
}

/** Settings → About, at the end of the screen. */
@Composable
internal fun AboutSettingsSection(onOpenLicenses: () -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current

    Column(modifier = modifier) {
        HorizontalDivider(modifier = Modifier.padding(top = 8.dp))
        SettingsSectionHeading(stringResource(R.string.about_heading))
        ListItem(
            supportingContent = {
                Text(
                    stringResource(
                        R.string.about_version_value,
                        BuildConfig.VERSION_NAME,
                        BuildConfig.VERSION_CODE,
                        BuildConfig.GIT_COMMIT
                    )
                )
            }
        ) {
            Text(stringResource(R.string.about_version))
        }
        AboutLink(R.string.about_source_code) { context.openUrl(R.string.about_source_code_url) }
        AboutLink(R.string.about_report_issue) { context.openUrl(R.string.about_report_issue_url) }
        // ShoutKit's "Support Holmdel" link. FOSS builds only: Google Play's payments policy
        // restricts steering users to outside payment, and nothing here is gated on it anyway.
        if (BuildConfig.FLAVOR == "foss") {
            AboutLink(R.string.about_support) { context.openUrl(R.string.about_support_url) }
        }
        AboutLink(R.string.about_station_data) { context.openUrl(R.string.about_station_data_url) }
        AboutLink(R.string.open_source_licenses, onOpenLicenses)
    }
}

/**
 * A section title, marked as a heading so TalkBack's heading navigation can jump between
 * sections. [padding] defaults to the spacing between sections.
 */
@Composable
internal fun SettingsSectionHeading(
    text: String,
    modifier: Modifier = Modifier,
    padding: PaddingValues = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 8.dp),
    color: Color = MaterialTheme.colorScheme.onSurface
) {
    Text(
        text = text,
        // The same title as the sections of the other tabs (SectionHeader).
        style = MaterialTheme.typography.titleMedium,
        color = color,
        modifier = modifier
            .padding(padding)
            .semantics { heading() }
    )
}

/**
 * A settings row that toggles [checked] wherever it is tapped, with the switch as its
 * indicator. TalkBack stops on it once and reads the title, the summary and the state;
 * a switch with its own `onCheckedChange` was a second stop with no name ("Off, switch").
 */
@Composable
internal fun SettingsSwitchItem(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    summary: String? = null,
    enabled: Boolean = true
) {
    ListItem(
        modifier = modifier.toggleable(
            value = checked,
            enabled = enabled,
            role = Role.Switch,
            onValueChange = onCheckedChange
        ),
        supportingContent = summary?.let { { Text(it) } },
        trailingContent = { Switch(checked = checked, onCheckedChange = null, enabled = enabled) }
    ) {
        Text(title)
    }
}

@Composable
private fun AboutLink(labelRes: Int, onClick: () -> Unit) {
    ListItem(
        modifier = Modifier.clickable(onClick = onClick)
    ) {
        Text(stringResource(labelRes))
    }
}

private fun Context.openUrl(urlRes: Int) {
    try {
        startActivity(Intent(Intent.ACTION_VIEW, getString(urlRes).toUri()))
    } catch (_: ActivityNotFoundException) {
        // No browser installed; nothing sensible to fall back to.
    }
}
