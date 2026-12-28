package com.cascadiacollections.sir.core.persistence

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import com.cascadiacollections.sir.core.model.Station
import com.cascadiacollections.sir.core.playback.EqualizerPreset
import com.cascadiacollections.sir.core.playback.SleepTimerDuration
import com.cascadiacollections.sir.core.playback.StreamQuality
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.Json

private val settingsDataStore = AppScopedDataStore("settings")

/**
 * Settings repository using DataStore for persistence.
 */
class SettingsRepository(context: Context) :
    RecentShelfStore,
    SavedStationRefreshStore {

    private val dataStore: DataStore<Preferences> = settingsDataStore[context]

    private val streamQualityKey = intPreferencesKey("stream_quality")
    private val chromecastEnabledKey = booleanPreferencesKey("chromecast_enabled")
    private val sleepTimerMinutesKey = intPreferencesKey("sleep_timer_minutes")
    private val sleepTimerFiresAtKey = longPreferencesKey("sleep_timer_fires_at")
    private val equalizerPresetKey = intPreferencesKey("equalizer_preset")
    private val equalizerUseCustomBandsKey = booleanPreferencesKey("equalizer_use_custom_bands")
    private val equalizerCustomBandsKey = stringPreferencesKey("equalizer_custom_bands")
    private val customStreamUrlKey = stringPreferencesKey("custom_stream_url")
    private val savedStationsKey = stringPreferencesKey("saved_stations")
    private val recentStationsKey = stringPreferencesKey("recent_stations")
    private val selectedStationKey = stringPreferencesKey("selected_station")
    private val stationPlayCountsKey = stringPreferencesKey("station_play_counts")
    private val connectionPrewarmingEnabledKey =
        booleanPreferencesKey("connection_prewarming_enabled")
    private val loopFinishedBroadcastsKey = booleanPreferencesKey("loop_finished_broadcasts")
    private val skipAdBreaksKey = booleanPreferencesKey("skip_ad_breaks")
    private val reportPlaysToDirectoryKey = booleanPreferencesKey("report_plays_to_directory")
    private val fetchAlbumArtworkKey = booleanPreferencesKey("fetch_album_artwork")
    private val shakeToReportEnabledKey = booleanPreferencesKey("shake_to_report_enabled")
    private val spatialAudioKey = booleanPreferencesKey("spatial_audio")
    private val showVisualizerKey = booleanPreferencesKey("show_visualizer")
    private val hasCompletedFirstRunKey = booleanPreferencesKey("has_completed_first_run")
    private val firstRunGenreKey = stringPreferencesKey("first_run_genre")
    private val installReferrerCheckedKey = booleanPreferencesKey("install_referrer_checked")
    private val hiddenRecentStationIdsKey = stringSetPreferencesKey("hidden_recent_station_ids")

    /** Flow of the preferred bitrate/quality tier for the built-in SIR stream. */
    val streamQuality: Flow<StreamQuality> = dataStore.data.map { prefs ->
        StreamQuality.fromOrdinal(prefs[streamQualityKey] ?: 0)
    }

    /** Persists the preferred [quality] tier for the built-in SIR stream. */
    suspend fun setStreamQuality(quality: StreamQuality) {
        dataStore.edit { prefs -> prefs[streamQualityKey] = quality.ordinal }
    }

    /**
     * Flow of Chromecast enabled preference
     */
    val chromecastEnabled: Flow<Boolean> = dataStore.data.map { preferences ->
        preferences[chromecastEnabledKey] ?: false
    }

    /**
     * Set Chromecast enabled preference
     */
    suspend fun setChromecastEnabled(enabled: Boolean) {
        dataStore.edit { preferences ->
            preferences[chromecastEnabledKey] = enabled
        }
    }

    /**
     * Flow of sleep timer duration
     */
    val sleepTimerDuration: Flow<SleepTimerDuration> = dataStore.data.map { preferences ->
        SleepTimerDuration.fromMinutes(preferences[sleepTimerMinutesKey] ?: 0)
    }

    /**
     * Set sleep timer duration
     */
    suspend fun setSleepTimerDuration(duration: SleepTimerDuration) {
        dataStore.edit { preferences ->
            preferences[sleepTimerMinutesKey] = duration.minutes
        }
    }

    /**
     * Flow of the epoch-millis timestamp when the sleep timer will fire (0 = no timer active)
     */
    val sleepTimerFiresAt: Flow<Long> = dataStore.data.map { prefs ->
        prefs[sleepTimerFiresAtKey] ?: 0L
    }

    /**
     * Persist when the sleep timer will fire; pass 0 or negative to clear
     */
    suspend fun setSleepTimerFiresAt(epochMillis: Long) {
        dataStore.edit { prefs ->
            if (epochMillis <= 0L) {
                prefs.remove(sleepTimerFiresAtKey)
            } else {
                prefs[sleepTimerFiresAtKey] = epochMillis
            }
        }
    }

    /**
     * Ends the sleep timer: clears the deadline and puts the chosen duration back to Off, in
     * one transaction. The duration is what the timer button and the Settings chips show as
     * active, so a timer that fired or was cancelled must not leave it set.
     */
    suspend fun clearSleepTimer() {
        dataStore.edit { prefs ->
            prefs.remove(sleepTimerFiresAtKey)
            prefs[sleepTimerMinutesKey] = SleepTimerDuration.OFF.minutes
        }
    }

    /**
     * Flow of equalizer preset
     */
    val equalizerPreset: Flow<EqualizerPreset> = dataStore.data.map { preferences ->
        EqualizerPreset.fromOrdinal(preferences[equalizerPresetKey] ?: 0)
    }

    /** Whether the equalizer is using a custom band curve rather than [equalizerPreset]. */
    val equalizerUseCustomBands: Flow<Boolean> = dataStore.data.map { preferences ->
        preferences[equalizerUseCustomBandsKey] ?: false
    }

    /** The custom equalizer curve, one gain per UI slider (-1f..1f, 0f = flat). */
    val equalizerCustomBands: Flow<List<Float>> = dataStore.data
        .map { it[equalizerCustomBandsKey] }
        .distinctUntilChanged()
        .map { decodeFloatList(it) }

    /**
     * Set equalizer preset, exiting custom-band mode — a preset and a custom curve are
     * mutually exclusive, so picking one always supersedes the other.
     */
    suspend fun setEqualizerPreset(preset: EqualizerPreset) {
        dataStore.edit { preferences ->
            preferences[equalizerPresetKey] = preset.ordinal
            preferences[equalizerUseCustomBandsKey] = false
        }
    }

    /** Persists [bands] as the active equalizer curve, switching into custom-band mode. */
    suspend fun setEqualizerCustomBands(bands: List<Float>) {
        dataStore.edit { preferences ->
            preferences[equalizerCustomBandsKey] = Json.encodeToString(bands)
            preferences[equalizerUseCustomBandsKey] = true
        }
    }

    /**
     * Flow of custom stream URL (debug only feature)
     */
    val customStreamUrl: Flow<String?> = dataStore.data.map { preferences ->
        preferences[customStreamUrlKey]?.takeIf { it.isNotBlank() }
    }

    /**
     * Set custom stream URL (debug only feature)
     */
    suspend fun setCustomStreamUrl(url: String?) {
        dataStore.edit { preferences ->
            if (url.isNullOrBlank()) {
                preferences.remove(customStreamUrlKey)
            } else {
                preferences[customStreamUrlKey] = url
            }
        }
    }

    /**
     * Flow of the user's saved (favourite) stations.
     */
    override val savedStations: Flow<List<Station>> = decodedStations(savedStationsKey)

    /** Saved stations ordered by play count, with saved order breaking ties. */
    val mostPlayedSavedStations: Flow<List<Station>> = dataStore.data
        .map { preferences -> preferences[savedStationsKey] to preferences[stationPlayCountsKey] }
        .distinctUntilChanged()
        .map { (savedRaw, countsRaw) ->
            val counts = decodePlayCounts(countsRaw)
            StationCodec.decode(savedRaw).sortedByDescending { counts[it.id] ?: 0 }
        }

    /** Whether speculative connection prewarming is enabled. Disabled until measured. */
    val connectionPrewarmingEnabled: Flow<Boolean> = dataStore.data.map { preferences ->
        preferences[connectionPrewarmingEnabledKey] ?: false
    }

    /** Persists whether speculative connection prewarming is [enabled]. */
    suspend fun setConnectionPrewarmingEnabled(enabled: Boolean) {
        dataStore.edit { preferences ->
            preferences[connectionPrewarmingEnabledKey] = enabled
        }
    }

    /**
     * Whether a broadcast that genuinely finishes (a finite file, not a live stream) plays
     * again from the start rather than stopping. Off by default, matching ShoutKit.
     */
    val loopFinishedBroadcasts: Flow<Boolean> = dataStore.data.map { preferences ->
        preferences[loopFinishedBroadcastsKey] ?: false
    }

    /** Persists whether finite broadcasts loop when playback reaches the end. */
    suspend fun setLoopFinishedBroadcasts(enabled: Boolean) {
        dataStore.edit { preferences ->
            preferences[loopFinishedBroadcastsKey] = enabled
        }
    }

    /**
     * Whether marked HLS ad segments are skipped and metadata-announced ad breaks are muted.
     * Off by default so stream playback stays unaltered unless the listener opts in.
     */
    val skipAdBreaks: Flow<Boolean> = dataStore.data.map { preferences ->
        preferences[skipAdBreaksKey] ?: false
    }

    /** Persists whether ad-break skipping and muting is [enabled]. */
    suspend fun setSkipAdBreaks(enabled: Boolean) {
        dataStore.edit { preferences ->
            preferences[skipAdBreaksKey] = enabled
        }
    }

    /**
     * Whether an explicit play is reported to radio-browser (`/json/url/{uuid}`), which
     * the directory uses to rank popular stations. On by default, matching ShoutKit;
     * user-toggleable from the privacy section of settings.
     */
    val reportPlaysToDirectory: Flow<Boolean> = dataStore.data.map { preferences ->
        preferences[reportPlaysToDirectoryKey] ?: true
    }

    /** Persists whether explicit station plays are reported to the directory. */
    suspend fun setReportPlaysToDirectory(enabled: Boolean) {
        dataStore.edit { preferences ->
            preferences[reportPlaysToDirectoryKey] = enabled
        }
    }

    /**
     * Whether the current track's artist and title are sent to Apple's iTunes Search API to
     * find its cover art. On by default, matching ShoutKit; when off, no request is made.
     */
    val fetchAlbumArtwork: Flow<Boolean> = dataStore.data.map { preferences ->
        preferences[fetchAlbumArtworkKey] ?: true
    }

    /** Persists whether track album artwork lookups are [enabled]. */
    suspend fun setFetchAlbumArtwork(enabled: Boolean) {
        dataStore.edit { preferences ->
            preferences[fetchAlbumArtworkKey] = enabled
        }
    }

    /**
     * Whether shaking the device opens the problem-report sheet. [defaultIfUnset] is the
     * build's default (on for debug and pre-release, off for release) until the user
     * changes the Settings toggle, which is then persisted for every later launch.
     */
    fun shakeToReportEnabled(defaultIfUnset: Boolean): Flow<Boolean> = dataStore.data.map { preferences ->
        preferences[shakeToReportEnabledKey] ?: defaultIfUnset
    }

    /** Persists whether shake-to-report is [enabled], overriding the build default. */
    suspend fun setShakeToReportEnabled(enabled: Boolean) {
        dataStore.edit { preferences ->
            preferences[shakeToReportEnabledKey] = enabled
        }
    }

    /**
     * Whether Now Playing shows the live level meter. On by default, as in ShoutKit. The meter
     * also hides itself when the system asks for reduced motion, whatever this says.
     */
    val showVisualizer: Flow<Boolean> = dataStore.data.map { preferences ->
        preferences[showVisualizerKey] ?: true
    }

    /** Persists whether the live audio level meter is [enabled] on Now Playing. */
    suspend fun setShowVisualizer(enabled: Boolean) {
        dataStore.edit { preferences ->
            preferences[showVisualizerKey] = enabled
        }
    }

    /** Whether playback is spatialized on headphones that support it. Off by default, as in ShoutKit. */
    val spatialAudioEnabled: Flow<Boolean> = dataStore.data.map { preferences ->
        preferences[spatialAudioKey] ?: false
    }

    /** Persists whether spatial audio rendering is [enabled] on supported headphones. */
    suspend fun setSpatialAudioEnabled(enabled: Boolean) {
        dataStore.edit { preferences ->
            preferences[spatialAudioKey] = enabled
        }
    }

    /**
     * Whether the one-time first-run welcome has been dismissed. Absent means "not yet",
     * so existing installs see the welcome once after upgrading, which is intended.
     */
    val hasCompletedFirstRun: Flow<Boolean> = dataStore.data.map { preferences ->
        preferences[hasCompletedFirstRunKey] ?: false
    }

    /** Marks whether the first-run welcome sheet has been [completed]. */
    suspend fun setHasCompletedFirstRun(completed: Boolean) {
        dataStore.edit { preferences ->
            preferences[hasCompletedFirstRunKey] = completed
        }
    }

    /**
     * Genre preset for the first-run welcome, or null when nothing has set one.
     * Callers store only an allow-listed tag; this value never leaves the device.
     */
    val firstRunGenre: Flow<String?> = dataStore.data.map { preferences ->
        preferences[firstRunGenreKey]
    }

    /** Persists [genre], or clears the preset when [genre] is null. */
    suspend fun setFirstRunGenre(genre: String?) {
        dataStore.edit { preferences ->
            if (genre == null) preferences.remove(firstRunGenreKey) else preferences[firstRunGenreKey] = genre
        }
    }

    /**
     * A genre Browse should open right now. In memory only — a welcome link after
     * the first run — and never written to DataStore.
     */
    private val browseGenreRequestState = MutableStateFlow<String?>(null)

    /** Pending in-memory genre tag that Browse should navigate to once consumed. */
    val browseGenreRequest: StateFlow<String?> = browseGenreRequestState.asStateFlow()

    /** Queues [genre] for the Browse screen to open on next display. */
    fun offerBrowseGenre(genre: String) {
        browseGenreRequestState.value = genre
    }

    /** Clears the pending [browseGenreRequest] after Browse has handled it. */
    fun consumeBrowseGenre() {
        browseGenreRequestState.value = null
    }

    /**
     * Whether this install has already consulted the Play Install Referrer.
     * The referrer string itself is never stored; this flag only stops a second read.
     */
    val installReferrerChecked: Flow<Boolean> = dataStore.data.map { preferences ->
        preferences[installReferrerCheckedKey] ?: false
    }

    /** Records whether the Play Install Referrer check has been performed. */
    suspend fun setInstallReferrerChecked(checked: Boolean) {
        dataStore.edit { preferences ->
            preferences[installReferrerCheckedKey] = checked
        }
    }

    /**
     * Flow of recently played stations, newest first.
     */
    override val recentStations: Flow<List<Station>> = decodedStations(recentStationsKey)

    override val hiddenRecentStationIds: Flow<Set<String>> = dataStore.data.map { preferences ->
        preferences[hiddenRecentStationIdsKey].orEmpty()
    }

    override suspend fun hideRecentStation(stationId: String) {
        dataStore.edit { preferences ->
            val recentIds = StationCodec.decode(preferences[recentStationsKey]).map { it.id }
            if (stationId in recentIds) {
                preferences[hiddenRecentStationIdsKey] = preferences[hiddenRecentStationIdsKey].orEmpty() + stationId
            }
        }
    }

    override suspend fun unhideRecentStation(stationId: String) {
        dataStore.edit { preferences ->
            preferences.putHiddenRecentIds(preferences[hiddenRecentStationIdsKey].orEmpty() - stationId)
        }
    }

    /**
     * Adds a station to favourites, refreshing directory metadata if already saved.
     */
    suspend fun saveStation(station: Station) = editStations(savedStationsKey) { current ->
        StationCollections.addFavorite(current, station)
    }

    /**
     * Removes a favourite by station id, dropping its play count with it rather than
     * leaving a stale entry for `selectStation` to prune on some later, unrelated call.
     */
    suspend fun removeStation(stationId: String) {
        dataStore.edit { preferences ->
            val updated = StationCollections.removeFavorite(
                StationCodec.decode(preferences[savedStationsKey]),
                stationId
            )
            preferences[savedStationsKey] = StationCodec.encode(updated)
            preferences.putPlayCounts(decodePlayCounts(preferences[stationPlayCountsKey]) - stationId)
        }
    }

    /**
     * Saves the currently selected station — "Favorite this station" from a shortcut,
     * Assistant or the notification heart — reading the selection and writing favourites
     * in one transaction, so it can never save a station the selection has moved away
     * from. Add-only unless [toggle], which unsaves an already saved station (dropping its
     * play count, as [removeStation] does). See [FavoriteCurrentStation] for the outcomes.
     */
    suspend fun favoriteSelectedStation(toggle: Boolean = false): FavoriteCurrentStation.Outcome {
        var outcome: FavoriteCurrentStation.Outcome = FavoriteCurrentStation.Outcome.NothingSelected
        dataStore.edit { preferences ->
            val saved = StationCodec.decode(preferences[savedStationsKey])
            val selected = StationCodec.decode(preferences[selectedStationKey]).firstOrNull()
            val decided = FavoriteCurrentStation.decide(selected, saved, toggle)
            outcome = decided
            val updated = FavoriteCurrentStation.apply(saved, decided)
            if (updated != saved) preferences[savedStationsKey] = StationCodec.encode(updated)
            if (decided is FavoriteCurrentStation.Outcome.Removed) {
                preferences.putPlayCounts(decodePlayCounts(preferences[stationPlayCountsKey]) - decided.station.id)
            }
        }
        return outcome
    }

    // No standalone `recordRecentStation`: recents are written by `selectStation` inside
    // the same transaction as the selection. A separate entry point could record a play
    // the selection never saw, which is exactly the divergence that transaction prevents.

    /**
     * The station the user last chose to play, or `null` when playing the app's own
     * stream. Persisted so the choice survives process death and is visible to the
     * playback service, the widget and the tile without an explicit hand-off.
     */
    val selectedStation: Flow<Station?> = dataStore.data
        .map { it[selectedStationKey] }
        .distinctUntilChanged()
        .map { StationCodec.decode(it).firstOrNull() }

    /**
     * Selects [station] for playback and records it as recently played.
     *
     * Both writes happen in one transaction so a crash can never leave a station
     * playing that is missing from the recents list.
     */
    suspend fun selectStation(station: Station) {
        dataStore.edit { preferences ->
            preferences[selectedStationKey] = StationCodec.encode(listOf(station))

            // Play counts exist only to rank `mostPlayedSavedStations`, so they are bounded
            // to currently-saved stations: unsaving one drops its count on the next
            // selection instead of leaving the map to grow across every station ever played.
            val savedIds = StationCodec.decode(preferences[savedStationsKey]).map { it.id }.toSet()
            val counts = decodePlayCounts(preferences[stationPlayCountsKey]).filterKeys {
                it in savedIds
            }
            val updatedCounts = if (station.id in savedIds) {
                counts + (
                    station.id to (
                        counts[station.id]?.let {
                            if (it == Int.MAX_VALUE) it else it + 1
                        } ?: 1
                        )
                    )
            } else {
                counts
            }
            preferences.putPlayCounts(updatedCounts)

            val recents = StationCollections.recordRecent(
                StationCodec.decode(preferences[recentStationsKey]),
                station
            )
            preferences[recentStationsKey] = StationCodec.encode(recents)
            preferences.putHiddenRecentIds(
                StationCollections.hiddenAfterPlay(preferences[hiddenRecentStationIdsKey].orEmpty(), recents, station)
            )
        }
        // After the write commits, so an observer never acts on a selection that failed.
        selections.tryEmit(station)
    }

    /**
     * Reverts to the app's own stream.
     */
    suspend fun clearSelectedStation() {
        dataStore.edit { preferences -> preferences.remove(selectedStationKey) }
    }

    /** Removes one station from the recently played list (and its shelf-hidden flag). */
    suspend fun removeRecentStation(stationId: String) {
        dataStore.edit { preferences ->
            val recents = StationCollections.removeRecent(
                StationCodec.decode(preferences[recentStationsKey]),
                stationId
            )
            preferences[recentStationsKey] = StationCodec.encode(recents)
            preferences.putHiddenRecentIds(preferences[hiddenRecentStationIdsKey].orEmpty() - stationId)
        }
    }

    /**
     * Puts [station] back in the recently played list at [index], for undoing a removal.
     * Does nothing when it is already there, for instance because it was played again.
     *
     * [hidden] is whether it was hidden from the shelf when it was removed. Removing drops
     * that flag, so without it the undo would bring a hidden station back onto the shelf,
     * the car, the TV and the watch.
     */
    suspend fun restoreRecentStation(station: Station, index: Int, hidden: Boolean = false) {
        dataStore.edit { preferences ->
            val recents = StationCodec.decode(preferences[recentStationsKey])
            if (recents.any { it.id == station.id }) return@edit
            val restored = recents.toMutableList().apply { add(index.coerceIn(0, size), station) }
            preferences[recentStationsKey] = StationCodec.encode(restored)
            if (hidden) {
                preferences.putHiddenRecentIds(preferences[hiddenRecentStationIdsKey].orEmpty() + station.id)
            }
        }
    }

    /**
     * Clears the recently played list, e.g. from the privacy settings.
     */
    suspend fun clearRecentStations() {
        dataStore.edit { preferences ->
            preferences.remove(recentStationsKey)
            preferences.remove(hiddenRecentStationIdsKey)
        }
    }

    /**
     * Moves the favourite at [from] to [to] (e.g. an accessibility "Move up" action) in one
     * transaction. New favourites still append to the end via [saveStation].
     */
    suspend fun moveSavedStation(from: Int, to: Int) = editStations(savedStationsKey) { current ->
        StationCollections.moveFavorite(current, from, to)
    }

    /** Persists the order the user dragged favourites into, in one transaction. */
    suspend fun reorderSavedStations(orderedIds: List<String>) = editStations(savedStationsKey) { current ->
        StationCollections.reorderFavorites(current, orderedIds)
    }

    /**
     * Saves playlist stations in one transaction. Each call used to read, decode and
     * rewrite the whole favourites document, so a long import was quadratic.
     */
    suspend fun importPlaylistStations(imported: List<Station>): StationCollections.MergeResult {
        var result = StationCollections.MergeResult(emptyList(), added = 0, skipped = imported.size)
        if (imported.isEmpty()) return result
        dataStore.edit { preferences ->
            result = StationCollections.mergePlaylist(
                StationCodec.decode(preferences[savedStationsKey]),
                imported
            )
            if (result.added > 0) {
                preferences[savedStationsKey] = StationCodec.encode(result.stations)
            }
        }
        return result
    }

    /**
     * Merges [imported] favourites (e.g. from a ShoutKit JSON backup) by station id,
     * appending new ones at the end, in one transaction. Returns what was added/skipped.
     */
    suspend fun importSavedStations(imported: List<Station>): StationCollections.MergeResult {
        var result = StationCollections.MergeResult(emptyList(), added = 0, skipped = 0)
        dataStore.edit { preferences ->
            result = StationCollections.mergeFavorites(
                StationCodec.decode(preferences[savedStationsKey]),
                imported
            )
            preferences[savedStationsKey] = StationCodec.encode(result.stations)
        }
        return result
    }

    /**
     * Background refresh of saved stations from the directory ([SavedStationRefresh] decides
     * what may change). The current selection is deliberately not touched: re-pointing it
     * would make the playback service switch streams mid-listen.
     */
    override suspend fun refreshSavedStations(fetched: List<Station>): Int {
        var updated = 0
        dataStore.edit { preferences ->
            val result = SavedStationRefresh.merge(StationCodec.decode(preferences[savedStationsKey]), fetched)
            updated = result.updated
            if (result.updated > 0) preferences[savedStationsKey] = StationCodec.encode(result.stations)
        }
        return updated
    }

    /**
     * Decodes a station list only when that preference string changes. DataStore emits
     * the whole file on every edit, and re-decoding favourites or recents for an
     * unrelated toggle made every collector look like the list had changed.
     */
    private fun decodedStations(key: Preferences.Key<String>): Flow<List<Station>> = dataStore.data
        .map { it[key] }
        .distinctUntilChanged()
        .map { StationCodec.decode(it) }

    /**
     * Read-modify-write inside a single DataStore transaction so concurrent edits
     * from the UI and the playback service cannot clobber each other.
     */
    private suspend fun editStations(key: Preferences.Key<String>, transform: (List<Station>) -> List<Station>) {
        dataStore.edit { preferences ->
            val updated = transform(StationCodec.decode(preferences[key]))
            preferences[key] = StationCodec.encode(updated)
        }
    }

    /** Decodes a JSON float list, discarding it entirely if it's unreadable. */
    private fun decodeFloatList(raw: String?): List<Float> = raw?.let {
        runCatching { Json.decodeFromString<List<Float>>(it) }.getOrNull()
    } ?: emptyList()

    /** Play counts keyed by station id; unreadable or negative entries are discarded. */
    private fun decodePlayCounts(raw: String?): Map<String, Int> =
        raw?.let { runCatching { Json.decodeFromString<Map<String, Int>>(it) }.getOrNull() }
            ?.filterValues { it >= 0 }
            ?: emptyMap()

    private fun MutablePreferences.putHiddenRecentIds(ids: Set<String>) {
        if (ids.isEmpty()) remove(hiddenRecentStationIdsKey) else this[hiddenRecentStationIdsKey] = ids
    }

    /** Removes the preference entirely once empty rather than persisting an empty "{}". */
    private fun MutablePreferences.putPlayCounts(counts: Map<String, Int>) {
        if (counts.isEmpty()) remove(stationPlayCountsKey) else this[stationPlayCountsKey] = Json.encodeToString(counts)
    }

    companion object {
        private val selections = MutableSharedFlow<Station>(
            extraBufferCapacity = 16,
            onBufferOverflow = BufferOverflow.DROP_OLDEST
        )

        /**
         * Every station passed to [selectStation] in this process, emitted once the
         * selection is persisted.
         *
         * `selectStation` is the single path by which a user starts a station — the phone
         * UI, Android Auto, shortcuts, deep links and voice search all go through it, while
         * resume, reconnect and retry never do — so this is the one place to observe
         * "the user chose to play this". Process-wide rather than per instance because
         * the activity, the service and the app each build their own repository. Not
         * replayed: a late subscriber does not see earlier selections.
         */
        val stationSelections: SharedFlow<Station> = selections.asSharedFlow()
    }
}
