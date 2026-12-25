package com.cascadiacollections.sir

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.cascadiacollections.sir.core.directory.RadioDirectory
import com.cascadiacollections.sir.core.directory.search
import com.cascadiacollections.sir.core.model.Station
import com.cascadiacollections.sir.core.persistence.FavoritesBackupCodec
import com.cascadiacollections.sir.core.persistence.HeardTrack
import com.cascadiacollections.sir.core.persistence.PlaylistCodec
import com.cascadiacollections.sir.core.persistence.SettingsRepository
import com.cascadiacollections.sir.core.persistence.TrackHistoryRepository
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** UI state backing station search, saved/recent collections, and heard track history. */
data class RadioBrowserUiState(
    /** Current search input text. */
    val searchQuery: String = "",
    /** Stations returned by the active search or initial browse seed. */
    val searchResults: List<Station> = emptyList(),
    /** Whether a directory request is currently in flight. */
    val isLoading: Boolean = false,
    /** Human-readable search error or validation message, or `null` when clear. */
    val error: String? = null,
    /** User's saved (favourite) stations in display order. */
    val savedStations: List<Station> = emptyList(),
    /** Recently played stations ordered newest first. */
    val recentStations: List<Station> = emptyList(),
    /** Ids of recents the listener hid from "Recently Played" (the Library's history keeps them). */
    val hiddenRecentStationIds: Set<String> = emptySet(),
    /** Directory ID of the currently selected station, or `null` for the built-in stream. */
    val selectedStationId: String? = null,
    /** Persisted Recently Heard tracks, newest first. */
    val heardTracks: List<HeardTrack> = emptyList()
) {
    /** [recentStations] without the ones hidden from "Recently Played": what the recents lists show. */
    val shownRecentStations: List<Station>
        get() = if (hiddenRecentStationIds.isEmpty()) {
            recentStations
        } else {
            recentStations.filterNot { it.id in hiddenRecentStationIds }
        }
}

/** Outcome of [RadioBrowserViewModel.importPlaylist], reported back to the UI for a toast. */
sealed interface PlaylistImportResult {
    /** Import succeeded, reporting how many stations were [added] vs [skipped] as duplicates/unplayable. */
    data class Imported(val added: Int, val skipped: Int) : PlaylistImportResult

    /** The imported file contained no playable station entries. */
    data object Empty : PlaylistImportResult

    /** The file was a favourites backup this build can't read (bad JSON or schema). */
    data object Unreadable : PlaylistImportResult
}

/**
 * Drives the station discovery surface.
 *
 * Depends only on the [RadioDirectory] boundary, so caching, mirror rotation and
 * curated fallback are swappable without touching the UI layer.
 */
class RadioBrowserViewModel(
    private val directory: RadioDirectory,
    private val settingsRepository: SettingsRepository,
    private val trackHistoryRepository: TrackHistoryRepository? = null
) : ViewModel() {

    private val _uiState = MutableStateFlow(RadioBrowserUiState())

    /** Reactive snapshot of browser search results, library collections, and track history. */
    val uiState: StateFlow<RadioBrowserUiState> = _uiState.asStateFlow()

    /**
     * The Listen tab's "Your stations": favourites in the listener's own order, then recently
     * played stations that are not saved, newest first, minus the ones hidden from the recents.
     * The same rule Android Auto's "Your Stations" uses ([AutoBrowseTree.yourStations]), so the
     * phone and the car list the same stations in the same order.
     *
     * `null` until the saved stations, recents and hidden ids have all been read, so the
     * screen can tell "nothing yet" from "still loading" and never flashes its empty state.
     */
    val yourStations: StateFlow<List<Station>?> = combine(
        settingsRepository.savedStations,
        settingsRepository.recentStations,
        settingsRepository.hiddenRecentStationIds
    ) { saved, recents, hidden ->
        // Saved stations first, but never so many that the newest played ones have no tile:
        // that tile is the only place a station can be hidden from the recently played lists.
        val savedShown = AutoBrowseTree.yourStations(saved, emptyList(), emptySet(), YOUR_STATIONS_LIMIT)
        val limit = maxOf(YOUR_STATIONS_LIMIT, savedShown.size + RECENT_SLOTS_KEPT)
        AutoBrowseTree.yourStations(savedShown, recents, hidden, limit)
    }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /** The in-flight browse seed, cancelled as soon as the user runs a real search. */
    private var seedJob: Job? = null

    /** The in-flight search, cancelled when another search or blank submission supersedes it. */
    private var searchJob: Job? = null
    private var searchGeneration = 0

    init {
        // These three collectors, the browse seed and search all write _uiState
        // concurrently. `update` applies each change to the value current at the moment
        // it commits; `value = value.copy(...)` read, copied and wrote as three separate
        // steps, so two collectors emitting together could each build on the same
        // snapshot and the second would silently drop the first's field.
        viewModelScope.launch {
            settingsRepository.savedStations.collect { stations ->
                _uiState.update { it.copy(savedStations = stations) }
            }
        }
        viewModelScope.launch {
            settingsRepository.recentStations.collect { stations ->
                _uiState.update { it.copy(recentStations = stations) }
            }
        }
        viewModelScope.launch {
            settingsRepository.hiddenRecentStationIds.collect { ids ->
                _uiState.update { it.copy(hiddenRecentStationIds = ids) }
            }
        }
        viewModelScope.launch {
            settingsRepository.selectedStation.collect { station ->
                _uiState.update { it.copy(selectedStationId = station?.id) }
            }
        }
        trackHistoryRepository?.let { history ->
            viewModelScope.launch {
                history.tracks.collect { tracks ->
                    _uiState.update { it.copy(heardTracks = tracks) }
                }
            }
        }
        loadTopStations()
    }

    /**
     * Seeds browse with the directory's most-played stations so the tab opens with
     * something to listen to rather than an empty prompt.
     *
     * A failure here is silent: the curated fallback already answers with bundled
     * stations when the network is down, and an error banner on a screen the user has
     * not asked anything of yet is noise. Searching surfaces errors normally.
     *
     * The job is retained so [search] can cancel it. Both this and a search write
     * `isLoading`, so a seed that outlived the user's first search would otherwise clear
     * the flag underneath it and drop the spinner mid-search.
     */
    private fun loadTopStations() {
        seedJob = viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true) }
            val result = directory.topStations()
            // Cancellation can land between the request returning and this write; without
            // the check a superseded seed would still publish its results and clear the
            // loading state that now belongs to the search.
            ensureActive()
            _uiState.update { current ->
                current.copy(
                    searchResults = result.getOrDefault(current.searchResults),
                    isLoading = false
                )
            }
        }
    }

    /** Updates the in-progress search [query] without executing a directory request. */
    fun updateSearchQuery(query: String) {
        _uiState.update { it.copy(searchQuery = query) }
    }

    /** Executes a directory search for the current [RadioBrowserUiState.searchQuery]. */
    fun search() {
        // Any in-flight seed or earlier search is superseded and must not overwrite the state
        // of this submission.
        seedJob?.cancel()
        seedJob = null
        searchJob?.cancel()
        searchJob = null
        val generation = ++searchGeneration

        val query = _uiState.value.searchQuery.trim()
        if (query.isEmpty()) {
            _uiState.update {
                it.copy(searchResults = emptyList(), isLoading = false, error = "Enter a search query")
            }
            return
        }

        searchJob = viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, error = null) }

            val result = directory.search(query)
            ensureActive()
            if (generation != searchGeneration) return@launch
            result
                .onSuccess { stations ->
                    _uiState.update {
                        it.copy(
                            searchResults = stations,
                            isLoading = false,
                            error = if (stations.isEmpty()) "No stations found" else null
                        )
                    }
                }
                .onFailure { e ->
                    _uiState.update {
                        it.copy(
                            searchResults = emptyList(),
                            isLoading = false,
                            error = e.message ?: "Search failed"
                        )
                    }
                }
        }
    }

    /**
     * Makes [station] the stream being played. The playback service observes the
     * persisted selection, so no direct hand-off to the service is needed.
     */
    fun playStation(station: Station) {
        if (!station.isPlayable) return
        viewModelScope.launch {
            settingsRepository.selectStation(station)
        }
    }

    /**
     * Reverts to the app's own stream. Without this, selecting a directory station
     * would be a one-way door.
     */
    fun playDefaultStream() {
        viewModelScope.launch {
            settingsRepository.clearSelectedStation()
        }
    }

    /** Adds [station] to saved favourites or refreshes its metadata in place. */
    fun saveStation(station: Station) {
        viewModelScope.launch {
            settingsRepository.saveStation(station)
        }
    }

    /**
     * Saves [station] (built by [PlaylistCodec.stationForUrl]) unless a favourite with its
     * id is already saved, and reports whether it was added. Unlike [saveStation] this
     * never overwrites an existing favourite's name.
     */
    fun addStationByUrl(station: Station, onResult: (added: Boolean) -> Unit) {
        viewModelScope.launch {
            onResult(settingsRepository.importSavedStations(listOf(station)).added > 0)
        }
    }

    /** Removes the saved station with [stationId] from favourites. */
    fun removeStation(stationId: String) {
        viewModelScope.launch {
            settingsRepository.removeStation(stationId)
        }
    }

    /**
     * Undoes [removeStation]: saves [station] again and puts the favourites back in
     * [orderedIds], the order they had before. Its play count is not restored.
     */
    fun restoreSavedStation(station: Station, orderedIds: List<String>) {
        viewModelScope.launch {
            settingsRepository.saveStation(station)
            settingsRepository.reorderSavedStations(orderedIds)
        }
    }

    /** Undoes [removeRecentStation], putting [station] back at [index], hidden again if it was. */
    fun restoreRecentStation(station: Station, index: Int, hidden: Boolean = false) {
        viewModelScope.launch {
            settingsRepository.restoreRecentStation(station, index, hidden)
        }
    }

    /** Returns `true` when [station] is present in [RadioBrowserUiState.savedStations]. */
    fun isStationSaved(station: Station): Boolean = _uiState.value.savedStations.any {
        it.id == station.id
    }

    /** Removes the station with [stationId] from recently played history. */
    fun removeRecentStation(stationId: String) {
        viewModelScope.launch {
            settingsRepository.removeRecentStation(stationId)
        }
    }

    /**
     * Takes the recently played station with [stationId] out of "Your stations" (and Android
     * Auto's list). The Library's history keeps it, and playing it again brings it back.
     */
    fun hideRecentStation(stationId: String) {
        viewModelScope.launch {
            settingsRepository.hideRecentStation(stationId)
        }
    }

    /** Undoes [hideRecentStation]. */
    fun unhideRecentStation(stationId: String) {
        viewModelScope.launch {
            settingsRepository.unhideRecentStation(stationId)
        }
    }

    /** Clears all recently played stations from persisted history. */
    fun clearRecentStations() {
        viewModelScope.launch {
            settingsRepository.clearRecentStations()
        }
    }

    /**
     * Parses [text] as an M3U ([isPls] false) or PLS ([isPls] true) playlist and saves
     * any station whose URL isn't already saved. Dedupes by URL rather than id, since
     * imported entries carry no radio-browser id to match against.
     */
    fun importPlaylist(text: String, isPls: Boolean, onResult: (PlaylistImportResult) -> Unit) {
        viewModelScope.launch {
            val parsed = if (isPls) PlaylistCodec.parsePls(text) else PlaylistCodec.parseM3u(text)
            if (parsed.isEmpty()) {
                onResult(PlaylistImportResult.Empty)
                return@launch
            }

            val result = settingsRepository.importPlaylistStations(parsed)
            onResult(PlaylistImportResult.Imported(added = result.added, skipped = result.skipped))
        }
    }

    /** Moves the saved station at [from] to [to] (accessibility move actions). */
    fun moveSavedStation(from: Int, to: Int) {
        viewModelScope.launch {
            settingsRepository.moveSavedStation(from, to)
        }
    }

    /** Persists the saved-station order the user dragged into. */
    fun reorderSavedStations(orderedIds: List<String>) {
        viewModelScope.launch {
            settingsRepository.reorderSavedStations(orderedIds)
        }
    }

    /** Clears the persisted Recently Heard history (and with it Top Tracks). */
    fun clearHeardTracks() {
        viewModelScope.launch {
            trackHistoryRepository?.clear()
        }
    }

    /**
     * Imports a picked file, deciding by content (then extension) whether it is a
     * ShoutKit-compatible JSON favourites backup or an M3U/PLS playlist.
     */
    fun importStations(text: String, fileName: String?, onResult: (PlaylistImportResult) -> Unit) {
        if (FavoritesBackupCodec.looksLikeBackup(text, fileName)) {
            importFavoritesBackup(text, onResult)
        } else {
            val isPls = fileName?.endsWith(".pls", ignoreCase = true) == true || PlaylistCodec.looksLikePls(text)
            importPlaylist(text, isPls = isPls, onResult)
        }
    }

    /**
     * Merges a JSON favourites backup by station id — already-saved stations are skipped,
     * new ones appended in the backup's order — in a single transaction.
     *
     * A ShoutKit favourite can carry no stream URL; like ShoutKit, those are looked up by
     * id in the directory. Any that cannot be resolved (offline, or gone from the
     * directory) count as skipped rather than being saved as unplayable rows.
     */
    fun importFavoritesBackup(text: String, onResult: (PlaylistImportResult) -> Unit) {
        viewModelScope.launch {
            val stations = try {
                FavoritesBackupCodec.decode(text)
            } catch (_: IllegalArgumentException) {
                // SerializationException and UnsupportedSchemaException both extend it.
                onResult(PlaylistImportResult.Unreadable)
                return@launch
            }
            if (stations.isEmpty()) {
                onResult(PlaylistImportResult.Empty)
                return@launch
            }
            val playable = resolveUnplayable(stations)
            val unresolved = stations.size - playable.size
            val result = settingsRepository.importSavedStations(playable)
            onResult(PlaylistImportResult.Imported(added = result.added, skipped = result.skipped + unresolved))
        }
    }

    /**
     * [stations] with each entry that has no stream URL replaced by its directory record,
     * keeping the backup's name and artwork when it has them; entries the directory
     * cannot supply are dropped.
     */
    private suspend fun resolveUnplayable(stations: List<Station>): List<Station> {
        val missing = stations.filterNot { it.isPlayable }.map { it.id }
        if (missing.isEmpty()) return stations
        val found = directory.getStations(missing).getOrNull().orEmpty().associateBy { it.id }
        return stations.mapNotNull { station ->
            if (station.isPlayable) return@mapNotNull station
            found[station.id]?.takeIf { it.isPlayable }?.let { fetched ->
                fetched.copy(
                    name = station.name.takeUnless {
                        it.isBlank() || it == station.id
                    } ?: fetched.name,
                    favicon = station.favicon ?: fetched.favicon,
                    tags = station.tags.ifBlank { fetched.tags }
                )
            }
        }
    }

    /** Renders the saved stations, in order, as a ShoutKit-compatible JSON backup. */
    fun exportFavoritesBackup(): String = FavoritesBackupCodec.encode(_uiState.value.savedStations)

    /** Renders the current saved stations as M3U text for export/backup. */
    fun exportPlaylist(): String = PlaylistCodec.toM3u(_uiState.value.savedStations)

    companion object {
        /**
         * How many stations the Listen tab offers, and how many saved ones at most: enough for a
         * few screens, not the whole library. [RECENT_SLOTS_KEPT] can add to it.
         */
        const val YOUR_STATIONS_LIMIT: Int = 24

        /**
         * Tiles kept for recently played stations when saved ones would fill the list: as many
         * as the Recently Played shelf this list replaced used to show. Not a cap: with few
         * saved stations, recently played ones fill the rest of [YOUR_STATIONS_LIMIT].
         */
        const val RECENT_SLOTS_KEPT: Int = 5
    }

    /** [ViewModelProvider.Factory] constructing [RadioBrowserViewModel] with explicit dependencies. */
    class Factory(
        private val directory: RadioDirectory,
        private val settingsRepository: SettingsRepository,
        private val trackHistoryRepository: TrackHistoryRepository? = null
    ) : ViewModelProvider.Factory {
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            @Suppress("UNCHECKED_CAST")
            return RadioBrowserViewModel(directory, settingsRepository, trackHistoryRepository) as T
        }
    }
}
