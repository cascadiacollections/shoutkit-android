package com.cascadiacollections.sir.core.directory

import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import assertk.assertions.isFailure
import assertk.assertions.isInstanceOf
import assertk.assertions.isNotEmpty
import assertk.assertions.isSuccess
import com.cascadiacollections.sir.core.model.Station
import com.cascadiacollections.sir.core.model.StationQuery
import java.io.IOException
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.Test

/** The composed chain from [RadioDirectories], and [RadioDirectory]'s default methods. */
class RadioDirectoriesTest {

    private val uuid = "96062a7b-0601-11e8-ae97-52543be04c81"

    private val record =
        """[{"stationuuid":"$uuid","name":"Jazz FM","url":"https://s.example/a","tags":"jazz"}]"""

    @Test
    fun `the composed chain answers, caches, and falls back to bundled stations`() = runTest {
        var up = true
        val transport = FakeTransport { if (up) Reply.Http(body = record) else Reply.Http(code = 404) }
        val directory = RadioDirectories.create(
            httpClient = transport.client,
            userAgent = RadioBrowserDirectory.userAgent("9.9"),
            mirrorProvider = RotatingMirrorProvider(listOf("https://m1.example"), shuffle = { it })
        )

        assertThat(directory.search("jazz").getOrThrow().map { it.id }).containsExactly(uuid)
        assertThat(directory.search("jazz").getOrThrow().map { it.id }).containsExactly(uuid)
        assertThat(transport.requests.size).isEqualTo(1)
        assertThat(transport.requests.single().header("User-Agent").orEmpty()).isEqualTo(
            "SIR-Android/9.9 (+https://github.com/cascadiacollections/shoutkit-android)"
        )

        up = false
        // Not cached, and the mirror refuses: bundled jazz stations answer instead.
        val fallback = directory.stationsByTag("jazz").getOrThrow()
        assertThat(fallback).isNotEmpty()
        assertThat(fallback.all { it.id.startsWith("curated-") || it.id == "sir-default" }).isEqualTo(true)
        // A forced refresh never hides the failure behind bundled data.
        assertThat(directory.topStations(10, forceRefresh = true)).isFailure()
    }

    @Test
    fun `the directory client has short timeouts and discovery is wired by default`() {
        val client = RadioDirectories.defaultHttpClient()

        assertThat(client.connectTimeoutMillis).isEqualTo(10_000)
        assertThat(client.readTimeoutMillis).isEqualTo(15_000)
        assertThat(client.callTimeoutMillis).isEqualTo(20_000)
        assertThat(RadioDirectories.discoveringMirrorProvider(client)).isInstanceOf<DiscoveringMirrorProvider>()
    }

    /** Implements only what [RadioDirectory] requires. */
    private class MinimalDirectory(private val stations: Result<List<Station>>) : RadioDirectory {
        val lookups = mutableListOf<String>()

        override suspend fun search(query: StationQuery): Result<List<Station>> = stations

        override suspend fun topStations(limit: Int): Result<List<Station>> = stations

        override suspend fun stationsByTag(tag: String, limit: Int): Result<List<Station>> = stations

        override suspend fun getStation(id: String): Result<Station?> {
            lookups += id
            return stations.map { list -> list.firstOrNull { it.id == id } }
        }
    }

    @Test
    fun `default methods filter locally and degrade to no data`() = runTest {
        val us = Station(id = "a", name = "A", url = "https://a", countryCode = "US", bitrate = 64)
        val de = Station(id = "b", name = "B", url = "https://b", countryCode = "DE", bitrate = 320)
        val directory = MinimalDirectory(Result.success(listOf(us, de)))
        val germany = StationSearchFilters(countryCode = "de")

        assertThat(directory.search(StationQuery("x"), germany).getOrThrow()).containsExactly(de)
        assertThat(directory.stationsByTag("x", 10, StationSearchFilters(bitrateMinKbps = 128)).getOrThrow())
            .containsExactly(de)
        assertThat(directory.topStations(10, forceRefresh = true).getOrThrow()).containsExactly(us, de)
        assertThat(directory.topTags().getOrThrow()).isEmpty()
        assertThat(directory.topTags(5, forceRefresh = true).getOrThrow()).isEmpty()
        assertThat(directory.reportClick(uuid)).isSuccess()
        assertThat(directory.discoveryUpdates.toList()).isEmpty()

        assertThat(directory.getStations(listOf("b", "b", "zzz")).getOrThrow()).containsExactly(de)
        assertThat(directory.lookups).containsExactly("b", "zzz")
    }

    @Test
    fun `the default batch lookup fails when any single lookup fails`() = runTest {
        val directory = MinimalDirectory(Result.failure(IOException("down")))

        assertThat(directory.getStations(listOf("a"))).isFailure().isInstanceOf<IOException>()
    }
}
