@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package com.cascadiacollections.sir.ui

import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.ExposedDropdownMenu
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberSliderState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import com.cascadiacollections.sir.BuildConfig
import com.cascadiacollections.sir.CastFeatureManager
import com.cascadiacollections.sir.CastModuleState
import com.cascadiacollections.sir.R
import com.cascadiacollections.sir.RadioPlaybackService
import com.cascadiacollections.sir.TimeToFirstAudio
import com.cascadiacollections.sir.core.persistence.SettingsRepository
import com.cascadiacollections.sir.core.playback.EqualizerCurves
import com.cascadiacollections.sir.core.playback.EqualizerPreset
import com.cascadiacollections.sir.core.playback.SleepTimerDuration
import com.cascadiacollections.sir.core.playback.StationUrls
import com.cascadiacollections.sir.core.playback.StreamConfig
import com.cascadiacollections.sir.ui.theme.SirTheme
import java.text.NumberFormat
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

/**
 * Settings surface, rendered inline as a tab of the app shell.
 *
 * Stays in `:app` rather than moving to a feature module because it is bound to the
 * Cast dynamic feature, the playback service and `BuildConfig.DEBUG` — extracting it
 * today would move the coupling rather than remove it.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsContent(
    settingsRepository: SettingsRepository,
    castFeatureManager: CastFeatureManager,
    modifier: Modifier = Modifier,
    onOpenLicenses: () -> Unit = {},
    onReportProblem: () -> Unit = {}
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    val chromecastEnabled by settingsRepository.chromecastEnabled.collectAsState(initial = false)
    val castModuleState by castFeatureManager.moduleState.collectAsState()
    val sleepTimerDuration by settingsRepository.sleepTimerDuration.collectAsState(initial = SleepTimerDuration.OFF)
    val equalizerPreset by settingsRepository.equalizerPreset.collectAsState(initial = EqualizerPreset.NORMAL)
    val equalizerUseCustomBands by settingsRepository.equalizerUseCustomBands.collectAsState(initial = false)
    val equalizerCustomBands by settingsRepository.equalizerCustomBands.collectAsState(initial = emptyList())
    val customStreamUrl by settingsRepository.customStreamUrl.collectAsState(initial = null)
    val savedStations by settingsRepository.savedStations.collectAsState(initial = emptyList())
    val reportPlays by settingsRepository.reportPlaysToDirectory.collectAsState(initial = true)
    val fetchAlbumArtwork by settingsRepository.fetchAlbumArtwork.collectAsState(initial = true)

    var customStreamText by remember { mutableStateOf(customStreamUrl ?: "") }
    var streamPresetExpanded by remember { mutableStateOf(false) }
    LaunchedEffect(customStreamUrl) {
        customStreamText = customStreamUrl ?: ""
    }

    // Sliders show whichever curve is actually in effect: the persisted custom bands
    // when in custom mode, otherwise the selected preset's curve sampled for display.
    // Not kept in sync while the user is actively dragging (see onGainsChange below) —
    // only preset/mode switches from elsewhere should snap the sliders to a new curve.
    var equalizerBandGains by remember {
        mutableStateOf(EqualizerCurves.displayGainsFor(EqualizerPreset.NORMAL))
    }
    LaunchedEffect(equalizerPreset, equalizerUseCustomBands, equalizerCustomBands) {
        equalizerBandGains = if (equalizerUseCustomBands) {
            // Normalized rather than used as-is: a persisted curve could be a different
            // length (an older install, a test fixture) or carry out-of-range values,
            // and the sliders below assume exactly CUSTOM_BAND_COUNT entries in -1f..1f.
            EqualizerCurves.normalizeCustomBands(equalizerCustomBands)
        } else {
            EqualizerCurves.displayGainsFor(equalizerPreset)
        }
    }

    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(bottom = 32.dp)
    ) {
        // Sleep Timer
        SettingsSectionHeading(
            text = stringResource(R.string.sleep_timer),
            padding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 8.dp)
        )
        ChoiceChipRow(
            options = SleepTimerDuration.entries,
            selected = sleepTimerDuration,
            label = { stringResource(it.labelRes) },
            onSelect = { duration -> scope.launch { applySleepTimer(context, settingsRepository, duration) } }
        )

        Spacer(modifier = Modifier.height(16.dp))

        // Equalizer
        SettingsSectionHeading(
            text = stringResource(R.string.equalizer),
            padding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 8.dp)
        )
        // A chip per preset. While the sliders hold a curve of the listener's own, none is
        // selected and "Custom" leads the row; picking a preset replaces that curve.
        ChoiceChipRow(
            options = EqualizerPreset.entries,
            selected = equalizerPreset.takeUnless { equalizerUseCustomBands },
            label = { stringResource(it.labelRes) },
            leadingLabel = stringResource(R.string.equalizer_preset_custom).takeIf { equalizerUseCustomBands },
            onSelect = { preset ->
                scope.launch {
                    settingsRepository.setEqualizerPreset(preset)
                    context.startService(
                        Intent(context, RadioPlaybackService::class.java).apply {
                            action = RadioPlaybackService.ACTION_SET_EQUALIZER
                            putExtra(RadioPlaybackService.EXTRA_EQUALIZER_PRESET, preset.ordinal)
                        }
                    )
                }
            }
        )

        EqualizerBandSliders(
            gains = equalizerBandGains,
            onGainsChange = { updated ->
                equalizerBandGains = updated
                // Live audio feedback while dragging — not persisted per-tick; see
                // onGainsSettled for the single write once the drag ends.
                context.startService(
                    Intent(context, RadioPlaybackService::class.java).apply {
                        action = RadioPlaybackService.ACTION_SET_EQUALIZER_BANDS
                        putExtra(RadioPlaybackService.EXTRA_EQUALIZER_BANDS, updated.toFloatArray())
                    }
                )
            },
            onGainsSettled = { settled ->
                scope.launch { settingsRepository.setEqualizerCustomBands(settled) }
            },
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp)
        )

        PlaybackSettingsSection(settingsRepository)

        // No stream quality selector: all three StreamQuality values currently resolve to
        // the same SHOUTcast mount, so the control could not change anything. The enum and
        // its persisted value stay — StreamSourceResolver reads them for the default
        // stream — but the service no longer carries an intent to set them. Restore both
        // together if alternate mounts appear.

        Spacer(modifier = Modifier.height(8.dp))
        HorizontalDivider()

        // Chromecast toggle. Omitted entirely when the build cannot cast — the FOSS
        // flavor ships no Play delivery client, so a disabled switch would be a control
        // the user can never satisfy. The trailing divider goes with it so the section
        // above does not end in two rules.
        if (castModuleState !is CastModuleState.Unavailable) {
            val castStatusText = when (castModuleState) {
                is CastModuleState.Installed -> stringResource(R.string.chromecast_enabled)

                is CastModuleState.Installing -> {
                    val progress = (castModuleState as CastModuleState.Installing).progress
                    "${stringResource(R.string.chromecast_downloading)} ${(progress * 100).toInt()}%"
                }

                is CastModuleState.Failed -> stringResource(R.string.chromecast_not_available)

                CastModuleState.NotInstalled, CastModuleState.Unavailable -> null
            }
            if (castModuleState is CastModuleState.Installing) {
                // The status line says it is downloading; the indicator is left out when the
                // system removes animations, because it would stop on one shape and say nothing.
                val reduceMotion = rememberReduceMotion()
                ListItem(
                    supportingContent = castStatusText?.let { { Text(it) } },
                    trailingContent = if (reduceMotion) {
                        null
                    } else {
                        { LoadingIndicator(modifier = Modifier.size(24.dp)) }
                    }
                ) {
                    Text(stringResource(R.string.enable_chromecast))
                }
            } else {
                // Installed cannot be undone from here: the switch stays on and disabled.
                val installed = castModuleState is CastModuleState.Installed
                SettingsSwitchItem(
                    title = stringResource(R.string.enable_chromecast),
                    summary = castStatusText,
                    checked = installed || chromecastEnabled,
                    enabled = !installed,
                    onCheckedChange = { enabled ->
                        scope.launch {
                            settingsRepository.setChromecastEnabled(enabled)
                            if (enabled) castFeatureManager.installCastModule()
                        }
                    }
                )
            }

            HorizontalDivider()
        }

        // Privacy
        SettingsSectionHeading(stringResource(R.string.privacy_heading))
        SettingsSwitchItem(
            title = stringResource(R.string.report_plays),
            summary = stringResource(R.string.report_plays_summary),
            checked = reportPlays,
            onCheckedChange = { enabled -> scope.launch { settingsRepository.setReportPlaysToDirectory(enabled) } }
        )
        SettingsSwitchItem(
            title = stringResource(R.string.fetch_album_artwork),
            summary = stringResource(R.string.fetch_album_artwork_summary),
            checked = fetchAlbumArtwork,
            onCheckedChange = { enabled -> scope.launch { settingsRepository.setFetchAlbumArtwork(enabled) } }
        )

        // Privacy Policy
        TextButton(
            onClick = {
                context.startActivity(
                    Intent(Intent.ACTION_VIEW, resources.getString(R.string.privacy_policy_url).toUri())
                )
            },
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
        ) {
            Text(stringResource(R.string.privacy_policy))
        }

        FeedbackSettingsSection(
            settingsRepository = settingsRepository,
            onReportProblem = onReportProblem
        )

        // About (version, source, issues, data attribution, open source licenses)
        AboutSettingsSection(onOpenLicenses = onOpenLicenses)

        // Debug-only: Custom Stream URL
        if (BuildConfig.DEBUG) {
            val defaultPresetLabel = stringResource(R.string.stream_override_default)
            val presetOptions = remember(defaultPresetLabel, savedStations) {
                listOf(
                    defaultPresetLabel to null
                ) + StreamConfig.FALLBACK_TEST_STREAMS.map { stream ->
                    stream.name to stream.url
                } + savedStations.map { station ->
                    station.name to station.url
                }
            }
            val selectedPresetLabel = presetOptions.firstOrNull {
                it.second == customStreamUrl
            }?.first
                ?: stringResource(R.string.stream_override_custom)

            HorizontalDivider()
            Spacer(modifier = Modifier.height(8.dp))

            SettingsSectionHeading(
                text = stringResource(R.string.debug_options),
                padding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                color = MaterialTheme.colorScheme.error
            )

            // Debug builds only, so not translated: the last time to first audio.
            val ttfa by TimeToFirstAudio.last.collectAsState()
            Text(
                text = ttfa?.let {
                    "Time to first audio: ${it.millis} ms (${it.bucket}), connection " +
                        "${it.warmth.name.lowercase()}, ${it.network.name.lowercase()}, ${it.trigger.label}"
                } ?: "Time to first audio: not measured yet",
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
            )

            Text(
                text = stringResource(R.string.stream_override_presets),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 4.dp)
            )
            ExposedDropdownMenuBox(
                expanded = streamPresetExpanded,
                onExpandedChange = { streamPresetExpanded = it },
                modifier = Modifier.padding(horizontal = 16.dp)
            ) {
                OutlinedTextField(
                    value = selectedPresetLabel,
                    onValueChange = {},
                    readOnly = true,
                    trailingIcon = {
                        ExposedDropdownMenuDefaults.TrailingIcon(expanded = streamPresetExpanded)
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable)
                )
                ExposedDropdownMenu(
                    expanded = streamPresetExpanded,
                    onDismissRequest = { streamPresetExpanded = false }
                ) {
                    presetOptions.forEach { (label, url) ->
                        DropdownMenuItem(
                            text = { Text(label) },
                            onClick = {
                                streamPresetExpanded = false
                                scope.launch {
                                    settingsRepository.setCustomStreamUrl(url)
                                    customStreamText = url ?: ""
                                    val message = if (url == null) {
                                        resources.getString(R.string.custom_stream_reset)
                                    } else {
                                        resources.getString(R.string.custom_stream_saved)
                                    }
                                    Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
                                }
                            }
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            Text(
                text = stringResource(R.string.custom_stream_url),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 4.dp)
            )
            OutlinedTextField(
                value = customStreamText,
                onValueChange = { customStreamText = it },
                placeholder = { Text(stringResource(R.string.custom_stream_hint)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)
            )
            customStreamUrl?.let {
                Text(
                    text = stringResource(R.string.custom_stream_active),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(start = 16.dp, top = 4.dp)
                )
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                TextButton(
                    onClick = {
                        scope.launch {
                            settingsRepository.setCustomStreamUrl(null)
                            customStreamText = ""
                            Toast.makeText(
                                context,
                                resources.getString(R.string.custom_stream_reset),
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    },
                    enabled = customStreamUrl != null
                ) {
                    Text(stringResource(R.string.reset_to_default))
                }
                TextButton(
                    onClick = {
                        // Pasted URLs routinely carry surrounding whitespace. Untrimmed it
                        // both failed the scheme check on a leading space and, on a trailing
                        // one, was persisted into the stream URL where it only surfaced later
                        // as a playback failure.
                        // Held to the rule every station address is (StationUrls), not a prefix.
                        val candidate = customStreamText.trim()
                        if (StationUrls.isStationUrl(candidate)) {
                            scope.launch {
                                settingsRepository.setCustomStreamUrl(candidate)
                                Toast.makeText(
                                    context,
                                    resources.getString(R.string.custom_stream_saved),
                                    Toast.LENGTH_LONG
                                ).show()
                            }
                        } else {
                            Toast.makeText(
                                context,
                                resources.getString(R.string.add_station_url_invalid),
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    },
                    enabled = customStreamText.isNotBlank() && customStreamText != customStreamUrl
                ) {
                    Text(stringResource(R.string.save))
                }
            }
        }
    }
}

private val EQUALIZER_LABEL_MIN_WIDTH = 72.dp

/** The equalizer sliders' touch target height: the 48 dp minimum (the thumb is 44 dp). */
private val EQUALIZER_SLIDER_TARGET_HEIGHT = 48.dp

/**
 * Accessibility steps per unit of gain: a swipe moves a slider 0.1, a twentieth of its -1..1
 * track (5 %), the step Compose already takes for a continuous slider.
 */
private const val EQUALIZER_ACCESSIBILITY_STEPS_PER_UNIT = 10

/** Where [gain] (-1..1, 0 = flat) sits along an equalizer slider's track, 0..1: flat is 0.5. */
internal fun equalizerTrackFraction(gain: Float): Float = ((gain + 1f) / 2f).coerceIn(0f, 1f)

/**
 * [target] on the grid accessibility steps move along (0.1, 5 % of the track), within -1..1.
 * A swipe from a dragged-to value such as 0.137 then lands on 0.2, so swipes can bring a band
 * back to exactly flat.
 */
internal fun snapEqualizerGain(target: Float): Float {
    val steps = (target * EQUALIZER_ACCESSIBILITY_STEPS_PER_UNIT).roundToInt()
    return (steps.toFloat() / EQUALIZER_ACCESSIBILITY_STEPS_PER_UNIT).coerceIn(-1f, 1f)
}

private val EQUALIZER_BAND_LABEL_RES = listOf(
    R.string.equalizer_band_bass,
    R.string.equalizer_band_low_mid,
    R.string.equalizer_band_mid,
    R.string.equalizer_band_high_mid,
    R.string.equalizer_band_treble
)

/**
 * Visual, real-time-adjustable equalizer band display.
 *
 * [gains] are one per band (-1f..1f, 0f = flat) — either the selected preset's curve
 * sampled for display, or the persisted custom curve. Dragging any slider reports every
 * intermediate value via [onGainsChange] (for live audio feedback) and the final value
 * via [onGainsSettled] (for a single persisted write instead of one per drag tick).
 */
@Composable
internal fun EqualizerBandSliders(
    gains: List<Float>,
    onGainsChange: (List<Float>) -> Unit,
    onGainsSettled: (List<Float>) -> Unit,
    modifier: Modifier = Modifier
) {
    // Slider's onValueChangeFinished lambda can be invoked from a composition older
    // than the latest onValueChange-driven recomposition — rememberUpdatedState keeps
    // this pointed at the current gains regardless, so the settled value can't be one
    // tick stale relative to what onValueChange last reported.
    val latestGains by rememberUpdatedState(gains)
    val locale = LocalConfiguration.current.locales[0]
    val percent = remember(locale) { NumberFormat.getPercentInstance(locale) }

    Column(modifier = modifier) {
        val labels = gains.indices.map { index ->
            stringResource(EQUALIZER_BAND_LABEL_RES.getOrElse(index) { R.string.equalizer_band_mid })
        }
        val labelStyle = MaterialTheme.typography.labelSmall
        // As wide as the widest band name, never under 72 dp, so the sliders line up and a
        // large font size does not break "Low-Mid" across two lines.
        val textMeasurer = rememberTextMeasurer()
        val density = LocalDensity.current
        val labelWidth = remember(labels, labelStyle, density) {
            val widest = labels.maxOfOrNull { textMeasurer.measure(it, labelStyle).size.width } ?: 0
            maxOf(EQUALIZER_LABEL_MIN_WIDTH, with(density) { widest.toDp() })
        }
        gains.forEachIndexed { index, gain ->
            val label = labels[index]
            Row(verticalAlignment = Alignment.CenterVertically) {
                // The slider carries the band's name, so TalkBack reads "Bass, slider" in one
                // stop instead of the name and then an unnamed slider.
                Text(
                    text = label,
                    style = labelStyle,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    modifier = Modifier
                        .width(labelWidth)
                        .clearAndSetSemantics {}
                )
                val sliderState = rememberSliderState(value = gain, trackRange = -1f..1f)
                sliderState.value = gain
                val interactionSource = remember { MutableInteractionSource() }
                Slider(
                    state = sliderState,
                    onValueChange = { updated ->
                        onGainsChange(gains.toMutableList().apply { this[index] = updated })
                    },
                    onValueChangeFinished = { onGainsSettled(latestGains) },
                    modifier = Modifier
                        .weight(1f)
                        .semantics {
                            contentDescription = label
                            // Slider's own state is the raw gain ("0.0"). The sliders show no
                            // number, so say where the thumb sits along the track as a
                            // percentage (flat is 50 %), Compose's default for progress.
                            stateDescription = percent.format(equalizerTrackFraction(gain))
                            // TalkBack's swipes come here: one step is 0.1 (5 %), snapped to that
                            // grid. Slider's own action would settle the gains from before the
                            // change, so this reports the new gains to both callbacks itself.
                            setProgress { target ->
                                val current = latestGains
                                val snapped = snapEqualizerGain(target)
                                if (index !in current.indices || snapped == current[index]) {
                                    return@setProgress false
                                }
                                val updated = current.toMutableList().apply { this[index] = snapped }
                                onGainsChange(updated)
                                onGainsSettled(updated)
                                true
                            }
                        },
                    interactionSource = interactionSource,
                    thumb = {
                        // Slider already reserves 48 dp of layout, but its accessibility node and
                        // touch area are only as tall as the 44 dp thumb. The default thumb in a
                        // 48 dp slot brings them to the minimum target, with the thumb, the
                        // track and the row height unchanged.
                        Box(
                            modifier = Modifier.height(EQUALIZER_SLIDER_TARGET_HEIGHT),
                            contentAlignment = Alignment.Center
                        ) {
                            SliderDefaults.Thumb(interactionSource = interactionSource)
                        }
                    }
                )
            }
        }
    }
}

/**
 * One choice out of a few, as chips that wrap onto as many rows as they need: every option is
 * on screen and one tap away, where a dropdown hid them behind a field and a row that scrolled
 * sideways hid the last of them past the edge. The selected chip carries a check mark, so the
 * choice does not rest on its tint. [leadingLabel], when set, is a selected chip ahead of the
 * options for a state none of them names (the equalizer's "Custom").
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun <T> ChoiceChipRow(
    options: List<T>,
    selected: T?,
    label: @Composable (T) -> String,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    leadingLabel: String? = null
) {
    FlowRow(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (leadingLabel != null) {
            ChoiceChip(text = leadingLabel, isSelected = true, onClick = {})
        }
        options.forEach { option ->
            ChoiceChip(text = label(option), isSelected = option == selected, onClick = { onSelect(option) })
        }
    }
}

@Composable
private fun ChoiceChip(text: String, isSelected: Boolean, onClick: () -> Unit) {
    FilterChip(
        selected = isSelected,
        onClick = onClick,
        label = { Text(text) },
        leadingIcon = if (isSelected) {
            { Icon(Icons.Default.Check, null, Modifier.size(FilterChipDefaults.IconSize)) }
        } else {
            null
        }
    )
}

/**
 * Sets the sleep timer everywhere it has to be set: the persisted choice, the playback
 * service's running timer, and a toast saying what happened. Shared by Settings and the
 * button beside the play control.
 */
internal suspend fun applySleepTimer(
    context: Context,
    settingsRepository: SettingsRepository,
    duration: SleepTimerDuration
) {
    settingsRepository.setSleepTimerDuration(duration)
    context.startService(
        Intent(context, RadioPlaybackService::class.java).apply {
            action = RadioPlaybackService.ACTION_SET_SLEEP_TIMER
            putExtra(RadioPlaybackService.EXTRA_SLEEP_TIMER_MINUTES, duration.minutes)
        }
    )
    val message = if (duration == SleepTimerDuration.OFF) {
        context.getString(R.string.sleep_timer_off)
    } else {
        context.getString(R.string.sleep_timer_set, context.getString(duration.labelRes))
    }
    Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
}

@Preview(showBackground = true, name = "Settings", widthDp = 400, heightDp = 800)
@Composable
private fun SettingsPreview() {
    SirTheme {
        Column(
            modifier = Modifier
                .verticalScroll(rememberScrollState())
                .padding(bottom = 32.dp)
        ) {
            SettingsSectionHeading(
                text = stringResource(R.string.sleep_timer),
                padding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 8.dp)
            )
            ChoiceChipRow(
                options = SleepTimerDuration.entries,
                selected = SleepTimerDuration.THIRTY,
                label = { stringResource(it.labelRes) },
                onSelect = {}
            )
            Spacer(modifier = Modifier.height(16.dp))
            SettingsSectionHeading(
                text = stringResource(R.string.equalizer),
                padding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 8.dp)
            )
            ChoiceChipRow(
                options = EqualizerPreset.entries,
                selected = EqualizerPreset.NORMAL,
                label = { stringResource(it.labelRes) },
                onSelect = {}
            )
            EqualizerBandSliders(
                gains = EqualizerCurves.displayGainsFor(EqualizerPreset.NORMAL),
                onGainsChange = {},
                onGainsSettled = {},
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp)
            )
            HorizontalDivider()
            SettingsSectionHeading(stringResource(R.string.privacy_heading))
            SettingsSwitchItem(
                title = stringResource(R.string.report_plays),
                summary = stringResource(R.string.report_plays_summary),
                checked = true,
                onCheckedChange = {}
            )
            SettingsSwitchItem(
                title = stringResource(R.string.fetch_album_artwork),
                summary = stringResource(R.string.fetch_album_artwork_summary),
                checked = true,
                onCheckedChange = {}
            )
            AboutSettingsSection(onOpenLicenses = {})
        }
    }
}

@Preview(showBackground = true, name = "Equalizer bands")
@Composable
private fun EqualizerBandSlidersPreview() {
    SirTheme {
        EqualizerBandSliders(
            gains = listOf(0.4f, 0.2f, 0f, -0.1f, 0.3f),
            onGainsChange = {},
            onGainsSettled = {},
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp)
        )
    }
}
