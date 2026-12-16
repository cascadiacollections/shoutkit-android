package com.cascadiacollections.sir

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.CreationExtras
import com.cascadiacollections.sir.core.directory.DiscoveryUpdate
import com.cascadiacollections.sir.core.directory.RadioDirectory
import com.cascadiacollections.sir.core.directory.StationSearchFilters
import com.cascadiacollections.sir.core.directory.Tag
import com.cascadiacollections.sir.core.directory.search
import com.cascadiacollections.sir.core.model.Station
import com.cascadiacollections.sir.core.persistence.RecentShelfStore
import com.cascadiacollections.sir.core.persistence.StationCollections
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** What the result area of the browse tab is showing. */
sealed interface SearchPhase {
    /** Nothing asked: genre chips and popular stations. */
    data object Idle : SearchPhase

    /** A request is in flight (or about to be, once the debounce settles). */
    data object Searching : SearchPhase

    /** Directory or genre query succeeded with one or more matching [stations]. */
    data class Results(val stations: List<Station>) : SearchPhase

    /** The directory answered, with nothing. */
    data object Empty : SearchPhase

    /** The directory could not answer; [SearchViewModel.retry] repeats the same request. */
    data object Failed : SearchPhase
}

/**
 * Browse/search state, mirroring ShoutKit's search screen.
 *
 * [selectedGenre] non-null means genre mode: the field shows the genre's display name
 * and results come from a tag browse rather than a name search.
 */
data class SearchUiState(
    /** Current search input text (or the active genre's display name). */
    val query: String = "",
    /** Active genre filter chip, or `null` when performing a free-text or idle browse. */
    val selectedGenre: Tag? = null,
    /** Available genre tags displayed on the idle browse view. */
    val genres: List<Tag> = Tag.CURATED,
    /** Active bitrate, tag, and country refinements applied to search/genre queries. */
    val filters: StationSearchFilters = StationSearchFilters.NONE,
    /** Current state of the search/browse results area. */
    val phase: SearchPhase = SearchPhase.Idle,
    /** Popular stations grid shown while [phase] is [SearchPhase.Idle]. */
    val popularStations: List<Station> = emptyList(),
    /** Whether the initial popular stations load is currently in flight. */
    val isLoadingPopular: Boolean = false,
    /** The last attempt to load popular stations failed (whatever is shown is older). */
    val popularLoadFailed: Boolean = false,
    /** A pull-to-refresh is in flight. */
    val isRefreshing: Boolean = false,
    /** The Recently Played shelf: newest recents, minus the ones the user hid. */
    val recentShelf: List<Station> = emptyList()
) {
    /** Genre chips are offered when nothing is typed, and kept while browsing a genre. */
    val showsGenres: Boolean get() = query.isBlank() || selectedGenre != null

    /** ShoutKit titles the popular grid only when there is a shelf above it to separate it from. */
    val showsPopularHeader: Boolean get() = recentShelf.isNotEmpty()

    /** Nothing to show and the directory failed: "Directory unavailable" with a retry. */
    val showsDirectoryUnavailable: Boolean
        get() = popularLoadFailed && popularStations.isEmpty() && !isLoadingPopular && !isRefreshing

    /** A refresh failed over stations already on screen: keep them, say they are not live. */
    val showsSavedStationsNotice: Boolean get() = popularLoadFailed && popularStations.isNotEmpty()
}

/**
 * Drives the browse tab's search: search-as-you-type, genre browse and filters.
 *
 * Every request goes through one pipeline — debounced for typing, immediate for
 * everything else — collected with `collectLatest`, so a newer request always cancels
 * the one in flight. A generation counter additionally guards each write, because a
 * directory call can complete between the cancellation being requested and observed.
 *
 * Saving and playing stay on [RadioBrowserViewModel], which the library tab shares.
 */
@OptIn(FlowPreview::class)
class SearchViewModel(
    private val directory: RadioDirectory,
    private val shelfStore: RecentShelfStore? = null,
    private val savedState: SavedStateHandle = SavedStateHandle()
) : ViewModel() {

    private val _uiState = MutableStateFlow(SearchUiState())

    /** Reactive stream of [SearchUiState] driving the Browse tab. */
    val uiState: StateFlow<SearchUiState> = _uiState.asStateFlow()

    private sealed interface Request {
        val generation: Int

        data class Idle(override val generation: Int) : Request
        data class Name(
            val text: String,
            val filters: StationSearchFilters,
            val debounced: Boolean,
            override val generation: Int
        ) : Request
        data class Genre(val tag: Tag, val filters: StationSearchFilters, override val generation: Int) : Request
    }

    private val requests = Channel<Request>(Channel.UNLIMITED)

    /** Bumped for every request; only the newest may write results. Main-thread only. */
    private var generation = 0

    /** The trimmed text of the last name request, so whitespace-only edits are ignored. */
    private var lastNameText: String? = null

    /**
     * Whether [SearchUiState.genres] holds the directory's list rather than the curated one.
     * Declared before init, which starts the first genre load: initializers run in order.
     */
    private var hasLiveGenres = false
    private var genreJob: Job? = null

    init {
        viewModelScope.launch {
            requests.receiveAsFlow()
                .debounce { if (it is Request.Name && it.debounced) DEBOUNCE_MILLIS else 0L }
                .collectLatest(::execute)
        }
        // Subscribed first, so a background refresh that lands while the first load is still
        // in flight is never missed.
        observeDiscoveryUpdates()
        loadPopularStations()
        loadGenres()
        shelfStore?.let(::observeShelf)
        restoreSearch()
        viewModelScope.launch { _uiState.collect(::saveSearch) }
    }

    /**
     * A rotation keeps this view model, but when the system ends the process while the app
     * is in the background, only the saved state comes back: the genre or text being browsed
     * and its filters are asked again, so Browse doesn't come back empty.
     */
    private fun restoreSearch() {
        val filters = StationSearchFilters(
            bitrateMinKbps = savedState[KEY_MIN_KBPS],
            bitrateMaxKbps = savedState[KEY_MAX_KBPS],
            tag = savedState[KEY_FILTER_TAG],
            countryCode = savedState[KEY_COUNTRY]
        )
        if (filters.isActive) _uiState.update { it.copy(filters = filters) }
        val genre = savedState.get<String>(KEY_GENRE)
        val query = savedState.get<String>(KEY_QUERY).orEmpty()
        when {
            genre != null -> selectGenre(Tag(genre))
            query.isNotBlank() -> {
                _uiState.update { it.copy(query = query) }
                rerun()
            }
        }
    }

    private fun saveSearch(state: SearchUiState) {
        savedState[KEY_QUERY] = state.query
        savedState[KEY_GENRE] = state.selectedGenre?.name
        savedState[KEY_MIN_KBPS] = state.filters.bitrateMinKbps
        savedState[KEY_MAX_KBPS] = state.filters.bitrateMaxKbps
        savedState[KEY_FILTER_TAG] = state.filters.tag
        savedState[KEY_COUNTRY] = state.filters.countryCode
    }

    /**
     * A discovery answer can be served from the on-disk snapshot and refreshed in the
     * background afterwards (stale-while-revalidate, or the periodic worker). When that
     * fresher answer lands, swap it in so the grid does not keep showing the old one.
     */
    private fun observeDiscoveryUpdates() {
        viewModelScope.launch {
            directory.discoveryUpdates.collect { update ->
                when (update) {
                    is DiscoveryUpdate.TopStations -> if (update.limit == POPULAR_LIMIT) {
                        popularUpdates++
                        _uiState.update {
                            it.copy(popularStations = update.stations, popularLoadFailed = false)
                        }
                    }

                    is DiscoveryUpdate.TopTags -> if (update.limit == RadioDirectory.DEFAULT_TAG_LIMIT &&
                        update.tags.isNotEmpty()
                    ) {
                        genreUpdates++
                        hasLiveGenres = true
                        _uiState.update { it.copy(genres = update.tags) }
                    }
                }
            }
        }
    }

    /**
     * Discovery updates applied so far (main thread only). A load that started before an
     * update and finished after it holds the older answer — typically the stale snapshot
     * whose own revalidation produced the update — so it must not paint over it.
     */
    private var popularUpdates = 0
    private var genreUpdates = 0

    private fun observeShelf(store: RecentShelfStore) {
        viewModelScope.launch {
            combine(store.recentStations, store.hiddenRecentStationIds, StationCollections::recentShelf)
                .collect { shelf -> _uiState.update { it.copy(recentShelf = shelf) } }
        }
    }

    /**
     * Removes [station] from the Recently Played shelf only — the Library's history keeps it.
     * The tile goes at once rather than when the store echoes the write back.
     */
    fun hideFromRecentlyPlayed(station: Station) {
        val store = shelfStore ?: return
        _uiState.update { state ->
            state.copy(recentShelf = state.recentShelf.filterNot { it.id == station.id })
        }
        viewModelScope.launch { store.hideRecentStation(station.id) }
    }

    /** The snackbar's Undo for [hideFromRecentlyPlayed]. */
    fun undoHideFromRecentlyPlayed(station: Station) {
        val store = shelfStore ?: return
        viewModelScope.launch { store.unhideRecentStation(station.id) }
    }

    /**
     * Pull-to-refresh: reloads popular stations and genres past the directory's cache. A
     * failure keeps whatever is on screen and flags it ([SearchUiState.showsSavedStationsNotice]).
     */
    fun refresh() {
        if (_uiState.value.isRefreshing) return
        popularJob?.cancel()
        popularJob = viewModelScope.launch {
            _uiState.update { it.copy(isRefreshing = true) }
            val tags = async {
                directory.topTags(RadioDirectory.DEFAULT_TAG_LIMIT, forceRefresh = true)
            }
            val stations = directory.topStations(POPULAR_LIMIT, forceRefresh = true)
            tags.await().onSuccess { genres ->
                if (genres.isNotEmpty()) {
                    hasLiveGenres = true
                    _uiState.update { it.copy(genres = genres) }
                }
            }
            ensureActive()
            // A superseded load's flags are cleared here, since its own final write never ran.
            _uiState.update {
                it.withPopularResult(stations).copy(isRefreshing = false, isLoadingPopular = false)
            }
        }
    }

    /** "Try again" on the directory-unavailable state. */
    fun retryPopular() {
        if (_uiState.value.isLoadingPopular || _uiState.value.isRefreshing) return
        loadPopularStations()
    }

    /** The field changed. Clearing it resets to idle at once; typing searches by name. */
    fun onQueryChange(text: String) {
        val state = _uiState.value
        val trimmed = text.trim()

        if (trimmed.isEmpty()) {
            _uiState.update {
                it.copy(query = text, selectedGenre = null, phase = SearchPhase.Idle)
            }
            lastNameText = null
            submit(Request.Idle(nextGeneration()))
            return
        }

        val genre = state.selectedGenre
        if (genre != null && text == genre.displayName) {
            _uiState.update { it.copy(query = text) }
            return
        }

        if (genre == null && trimmed == lastNameText) {
            _uiState.update { it.copy(query = text) }
            return
        }

        _uiState.update {
            it.copy(
                query = text,
                selectedGenre = null,
                // Previous results stay up while the debounce settles; only an idle
                // screen switches straight to the spinner.
                phase = if (it.phase == SearchPhase.Idle) SearchPhase.Searching else it.phase
            )
        }
        requestName(trimmed, state.filters, debounced = true)
    }

    /** IME search action: run the current query now, skipping the debounce. */
    fun submit() {
        rerun()
    }

    /** Browses [tag]; tapping the selected genre again clears back to idle. */
    fun selectGenre(tag: Tag) {
        if (_uiState.value.selectedGenre?.name == tag.name) {
            onQueryChange("")
            return
        }
        lastNameText = null
        _uiState.update {
            it.copy(query = tag.displayName, selectedGenre = tag, phase = SearchPhase.Searching)
        }
        submit(Request.Genre(tag, _uiState.value.filters, nextGeneration()))
    }

    /** Applies [filters] and immediately re-runs the active search or genre query if changed. */
    fun setFilters(filters: StationSearchFilters) {
        if (filters == _uiState.value.filters) return
        _uiState.update { it.copy(filters = filters) }
        rerun()
    }

    /** Resets all search filters back to [StationSearchFilters.NONE]. */
    fun clearFilters() = setFilters(StationSearchFilters.NONE)

    /** Repeats the current request, in the same mode (name or genre). */
    fun retry() = rerun()

    /**
     * Back in the foreground, or back online: repeats whatever is still failed (a search or
     * genre browse, the popular stations, the live genre list), as ShoutKit does. Anything
     * that loaded is left alone, and playback is never touched.
     */
    fun retryFailed() {
        val state = _uiState.value
        if (state.phase == SearchPhase.Failed) rerun()
        if (state.popularLoadFailed && !state.isLoadingPopular && !state.isRefreshing) loadPopularStations()
        if (!hasLiveGenres && genreJob?.isActive != true) loadGenres()
    }

    private fun rerun() {
        val state = _uiState.value
        val genre = state.selectedGenre
        val trimmed = state.query.trim()
        when {
            genre != null -> {
                _uiState.update { it.copy(phase = SearchPhase.Searching) }
                submit(Request.Genre(genre, state.filters, nextGeneration()))
            }

            trimmed.isNotEmpty() -> {
                _uiState.update { it.copy(phase = SearchPhase.Searching) }
                requestName(trimmed, state.filters, debounced = false)
            }
        }
    }

    private fun requestName(text: String, filters: StationSearchFilters, debounced: Boolean) {
        lastNameText = text
        submit(Request.Name(text, filters, debounced, nextGeneration()))
    }

    private fun nextGeneration(): Int = ++generation

    private fun submit(request: Request) {
        requests.trySend(request)
    }

    private suspend fun execute(request: Request) {
        if (request.generation != generation) return
        val result = when (request) {
            is Request.Idle -> return

            is Request.Name -> {
                _uiState.update { it.copy(phase = SearchPhase.Searching) }
                directory.search(request.text, SEARCH_LIMIT, request.filters)
            }

            is Request.Genre -> {
                _uiState.update { it.copy(phase = SearchPhase.Searching) }
                directory.stationsByTag(request.tag.name, SEARCH_LIMIT, request.filters)
            }
        }
        // A directory call may swallow cancellation into its Result; never publish for a
        // request that has since been superseded.
        currentCoroutineContext().ensureActive()
        if (request.generation != generation) return
        val phase = result.fold(
            onSuccess = { if (it.isEmpty()) SearchPhase.Empty else SearchPhase.Results(it) },
            onFailure = { SearchPhase.Failed }
        )
        _uiState.update { it.copy(phase = phase) }
    }

    /** The in-flight popular-stations load or refresh; a newer one supersedes it. */
    private var popularJob: Job? = null

    /**
     * Seeds the idle screen with the directory's most-played stations. The curated fallback
     * answers offline, so a failure here means even that had nothing to give.
     */
    private fun loadPopularStations() {
        popularJob?.cancel()
        popularJob = viewModelScope.launch {
            _uiState.update { it.copy(isLoadingPopular = true) }
            val updatesBefore = popularUpdates
            val result = directory.topStations(POPULAR_LIMIT)
            ensureActive()
            val superseded = popularUpdates != updatesBefore && result.isSuccess
            _uiState.update {
                (
                    if (superseded) {
                        it
                    } else {
                        it.withPopularResult(
                            result
                        )
                    }
                    ).copy(isLoadingPopular = false, isRefreshing = false)
            }
        }
    }

    private fun SearchUiState.withPopularResult(result: Result<List<Station>>): SearchUiState = result.fold(
        onSuccess = { copy(popularStations = it, popularLoadFailed = false) },
        onFailure = { copy(popularLoadFailed = true) }
    )

    /** Replaces the curated genres with the live list; a failure keeps the curated ones. */
    private fun loadGenres() {
        genreJob = viewModelScope.launch {
            val updatesBefore = genreUpdates
            directory.topTags().onSuccess { tags ->
                if (tags.isNotEmpty() && genreUpdates == updatesBefore) {
                    hasLiveGenres = true
                    _uiState.update {
                        it.copy(genres = tags)
                    }
                }
            }
        }
    }

    /** [ViewModelProvider.Factory] constructing [SearchViewModel] with explicit dependencies. */
    class Factory(private val directory: RadioDirectory, private val shelfStore: RecentShelfStore? = null) :
        ViewModelProvider.Factory {
        override fun <T : ViewModel> create(modelClass: Class<T>, extras: CreationExtras): T {
            @Suppress("UNCHECKED_CAST")
            return SearchViewModel(directory, shelfStore, extras.createSavedStateHandle()) as T
        }
    }

    companion object {
        /** Debounce delay in milliseconds before executing a typed name search. */
        const val DEBOUNCE_MILLIS: Long = 300L

        /** Maximum stations requested per name search or genre browse query. */
        const val SEARCH_LIMIT: Int = 40

        /** ShoutKit's Listen Now grid size. */
        const val POPULAR_LIMIT: Int = 24

        private const val KEY_QUERY = "search.query"
        private const val KEY_GENRE = "search.genre"
        private const val KEY_MIN_KBPS = "search.minKbps"
        private const val KEY_MAX_KBPS = "search.maxKbps"
        private const val KEY_FILTER_TAG = "search.filterTag"
        private const val KEY_COUNTRY = "search.country"
    }
}
