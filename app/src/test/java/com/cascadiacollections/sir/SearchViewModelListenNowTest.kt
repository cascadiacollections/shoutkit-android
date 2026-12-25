package com.cascadiacollections.sir

import androidx.lifecycle.SavedStateHandle
import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.hasSize
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import assertk.assertions.isFalse
import assertk.assertions.isTrue
import com.cascadiacollections.sir.core.directory.CachingRadioDirectory
import com.cascadiacollections.sir.core.directory.CuratedFallbackDirectory
import com.cascadiacollections.sir.core.directory.DiscoverySnapshot
import com.cascadiacollections.sir.core.directory.DiscoverySnapshotStore
import com.cascadiacollections.sir.core.directory.RadioDirectory
import com.cascadiacollections.sir.core.directory.SnapshotRadioDirectory
import com.cascadiacollections.sir.core.directory.Tag
import com.cascadiacollections.sir.core.model.Station
import com.cascadiacollections.sir.core.model.StationQuery
import java.io.IOException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test

/** The browse tab's idle state: genres, the popular grid, refresh and load states. */
@OptIn(ExperimentalCoroutinesApi::class)
class SearchViewModelListenNowTest {

    @get:Rule
    val coroutineRule = TestCoroutineRule()

    private val network = CountingDirectory()

    /** The production decorator chain over a counting fake, so cache behaviour is real. */
    private val directory: RadioDirectory = CuratedFallbackDirectory(
        CachingRadioDirectory(network, clock = { 0L }),
        curated = listOf(CURATED)
    )

    private fun viewModel(dir: RadioDirectory = directory) =
        SearchViewModel(dir, SavedStateHandle()).also(coroutineRule::registerViewModel)

    private fun test(block: suspend TestScope.() -> Unit) = runTest(coroutineRule.testDispatcher) {
        block()
    }

    @Test
    fun `popular stations load the top 24`() = test {
        val vm = viewModel()
        runCurrent()

        assertThat(network.topLimits).containsExactly(SearchViewModel.POPULAR_LIMIT)
        assertThat(vm.uiState.value.popularStations).containsExactly(station("live"))
        assertThat(vm.uiState.value.showsSavedStationsNotice).isFalse()
    }

    @Test
    fun `a forced refresh bypasses the directory cache`() = test {
        val vm = viewModel()
        runCurrent()
        // A second view model over the same chain is answered from the cache.
        viewModel()
        runCurrent()
        assertThat(network.topLimits).hasSize(1)
        assertThat(network.tagCalls).isEqualTo(1)

        network.top = Result.success(listOf(station("fresh")))
        network.tags = Result.success(listOf(Tag("techno", 1), Tag("usa", 1)))
        assertThat(vm.uiState.value.otherTags).isEmpty()
        vm.refresh()
        runCurrent()

        assertThat(network.topLimits).hasSize(2)
        assertThat(network.tagCalls).isEqualTo(2)
        assertThat(vm.uiState.value.popularStations).containsExactly(station("fresh"))
        // The refreshed tags are sorted again: the genre stays a chip, the place goes after them.
        assertThat(vm.uiState.value.otherTags).containsExactly(Tag("usa", 1))
        assertThat(vm.uiState.value.isRefreshing).isFalse()
    }

    @Test
    fun `a failed refresh keeps the stations shown and flags them`() = test {
        val vm = viewModel()
        runCurrent()

        network.top = Result.failure(IOException("offline"))
        network.tags = Result.failure(IOException("offline"))
        vm.refresh()
        runCurrent()

        val state = vm.uiState.value
        assertThat(state.popularStations).containsExactly(station("live"))
        assertThat(state.genres.first()).isEqualTo(Tag("techno", 1))
        assertThat(state.showsSavedStationsNotice).isTrue()
        assertThat(state.showsDirectoryUnavailable).isFalse()
        assertThat(state.isRefreshing).isFalse()

        // A later successful refresh clears the notice.
        network.top = Result.success(listOf(station("back")))
        vm.refresh()
        runCurrent()
        assertThat(vm.uiState.value.showsSavedStationsNotice).isFalse()
    }

    @Test
    fun `an offline first load shows the curated stations`() = test {
        network.top = Result.failure(IOException("offline"))
        val vm = viewModel()
        runCurrent()

        assertThat(vm.uiState.value.popularStations).containsExactly(CURATED)
        assertThat(vm.uiState.value.showsDirectoryUnavailable).isFalse()
    }

    @Test
    fun `nothing at all is directory unavailable, and try again reloads`() = test {
        network.top = Result.failure(IOException("offline"))
        val bare = CachingRadioDirectory(network, clock = { 0L })
        val vm = viewModel(bare)
        runCurrent()

        assertThat(vm.uiState.value.showsDirectoryUnavailable).isTrue()
        assertThat(vm.uiState.value.showsSavedStationsNotice).isFalse()

        network.top = Result.success(listOf(station("live")))
        vm.retryPopular()
        runCurrent()

        assertThat(vm.uiState.value.showsDirectoryUnavailable).isFalse()
        assertThat(vm.uiState.value.popularStations).containsExactly(station("live"))
    }

    @Test
    fun `coming back reloads popular stations that failed`() = test {
        network.top = Result.failure(IOException("offline"))
        val vm = viewModel(CachingRadioDirectory(network, clock = { 0L }))
        runCurrent()
        assertThat(vm.uiState.value.showsDirectoryUnavailable).isTrue()

        network.top = Result.success(listOf(station("live")))
        vm.retryFailed()
        runCurrent()

        assertThat(vm.uiState.value.showsDirectoryUnavailable).isFalse()
        assertThat(vm.uiState.value.popularStations).containsExactly(station("live"))
        vm.retryFailed()
        runCurrent()
        assertThat(network.topLimits).hasSize(2)
    }

    private class MemorySnapshotStore(var snapshot: DiscoverySnapshot?) : DiscoverySnapshotStore {
        override suspend fun read() = snapshot
        override suspend fun write(snapshot: DiscoverySnapshot) {
            this.snapshot = snapshot
        }
    }

    private fun TestScope.snapshotChain(ageMillis: Long): RadioDirectory {
        val now = 100 * HOUR
        val saved = DiscoverySnapshot(
            topStations = DiscoverySnapshot.StationsSection(
                SearchViewModel.POPULAR_LIMIT,
                now - ageMillis,
                listOf(station("saved"))
            ),
            topTags = DiscoverySnapshot.TagsSection(
                RadioDirectory.DEFAULT_TAG_LIMIT,
                now - ageMillis,
                listOf(Tag("trance", 1))
            )
        )
        return CuratedFallbackDirectory(
            SnapshotRadioDirectory(
                CachingRadioDirectory(network, clock = { 0L }),
                MemorySnapshotStore(saved),
                backgroundScope = this,
                clock = { now }
            ),
            curated = listOf(CURATED)
        )
    }

    @Test
    fun `a cold start paints a fresh snapshot with no request, even offline`() = test {
        network.top = Result.failure(IOException("offline"))
        network.tags = Result.failure(IOException("offline"))

        val vm = viewModel(snapshotChain(ageMillis = 1 * HOUR))
        runCurrent()

        assertThat(vm.uiState.value.popularStations).containsExactly(station("saved"))
        assertThat(vm.uiState.value.genres.first()).isEqualTo(Tag("trance", 1))
        assertThat(network.topLimits).isEmpty()
        assertThat(network.tagCalls).isEqualTo(0)
    }

    @Test
    fun `a stale snapshot is shown at once and replaced when the background refresh lands`() = test {
        network.tags = Result.success(listOf(Tag("techno", 1), Tag("usa", 1)))
        val vm = viewModel(snapshotChain(ageMillis = 7 * HOUR))

        // Both the stale answer and the revalidation ran (the dispatcher is unconfined).
        runCurrent()

        assertThat(network.topLimits).containsExactly(SearchViewModel.POPULAR_LIMIT)
        assertThat(vm.uiState.value.popularStations).containsExactly(station("live"))
        assertThat(vm.uiState.value.genres.first()).isEqualTo(Tag("techno", 1))
        assertThat(vm.uiState.value.otherTags).containsExactly(Tag("usa", 1))
        assertThat(vm.uiState.value.showsSavedStationsNotice).isFalse()
    }

    /** Counts what reaches "the network" beneath the cache. */
    private class CountingDirectory : RadioDirectory {
        var top: Result<List<Station>> = Result.success(listOf(station("live")))
        var tags: Result<List<Tag>> = Result.success(listOf(Tag("techno", 1)))
        val topLimits = mutableListOf<Int>()
        var tagCalls = 0

        override suspend fun search(query: StationQuery) = Result.success(emptyList<Station>())
        override suspend fun topStations(limit: Int): Result<List<Station>> {
            topLimits += limit
            return top
        }
        override suspend fun stationsByTag(tag: String, limit: Int) = Result.success(emptyList<Station>())
        override suspend fun getStation(id: String) = Result.success<Station?>(null)
        override suspend fun topTags(limit: Int): Result<List<Tag>> {
            tagCalls++
            return tags
        }
    }

    private companion object {
        val CURATED = station("curated")
        const val HOUR = 60 * 60 * 1000L

        fun station(id: String) = Station(id = id, name = id, url = "https://example.com/$id")
    }
}
