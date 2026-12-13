package com.cascadiacollections.sir.core.persistence

import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isFalse
import assertk.assertions.isLessThanOrEqualTo
import assertk.assertions.isTrue
import com.cascadiacollections.sir.core.model.Station
import com.code_intelligence.jazzer.api.FuzzedDataProvider
import com.code_intelligence.jazzer.junit.FuzzTest
import java.util.TimeZone

/**
 * Fuzzes what is read back from DataStore, where a blob can be truncated, hand-edited or
 * written by another build, and the list rules applied to it ([StationCollections],
 * [HeardTracks], [TopTracks]) over arbitrary sequences of edits.
 */
class StoredCollectionsFuzzTest {

    @FuzzTest
    fun decodeStoredJson(data: FuzzedDataProvider) {
        val raw = data.consumeRemainingAsString()

        // Both decoders are total: unreadable input is an empty list, never an exception.
        val stations = StationCodec.decode(raw)
        assertThat(StationCodec.decode(StationCodec.encode(stations))).isEqualTo(stations)
        val tracks = HeardTracks.decode(raw)
        assertThat(HeardTracks.decode(HeardTracks.encode(tracks))).isEqualTo(tracks)

        // Whatever decoded is safe to show and to rank.
        for (station in stations) {
            assertThat(station.displayLabel.startsWith(station.name)).isTrue()
            assertThat(station.tagList.none(String::isBlank)).isTrue()
            assertThat(station.isPlayable).isEqualTo(station.streamUrl.isNotBlank())
        }
        for (track in tracks) {
            val nothingToCopy = track.title.isBlank() && track.artist.isNullOrBlank()
            assertThat(track.copyText.isBlank()).isEqualTo(nothingToCopy)
        }
        TopTracks.rank(tracks, TopTracksTimeframe.MONTH, nowMillis = 0L, timeZone = UTC)
    }

    @FuzzTest
    fun favoritesSurviveAnyEditSequence(data: FuzzedDataProvider) {
        var favorites = emptyList<Station>()
        repeat(data.consumeInt(0, MAX_STEPS)) {
            val before = favorites
            when (data.consumeInt(0, 5)) {
                0 -> {
                    val station = station(data)
                    favorites = StationCollections.addFavorite(before, station)
                    assertThat(favorites.single { it.id == station.id }).isEqualTo(station)
                    assertThat(favorites.map { it.id } - station.id).isEqualTo(before.map { it.id } - station.id)
                }

                1 -> {
                    val id = station(data).id
                    favorites = StationCollections.removeFavorite(before, id)
                    assertThat(favorites).isEqualTo(before.filterNot { it.id == id })
                }

                2 -> {
                    // Indices come from UI that can be stale, so any pair must be survivable.
                    favorites = StationCollections.moveFavorite(before, data.consumeInt(-2, 9), data.consumeInt(-2, 9))
                    assertThat(favorites.sortedBy { it.id }).isEqualTo(before.sortedBy { it.id })
                }

                3 -> {
                    val order = List(data.consumeInt(0, 6)) { station(data).id }
                    favorites = StationCollections.reorderFavorites(before, order)
                    assertThat(favorites.sortedBy { it.id }, "a reorder never adds or drops")
                        .isEqualTo(before.sortedBy { it.id })
                    val placed = order.distinct().filter { id -> before.any { it.id == id } }
                    assertThat(favorites.map { it.id }.take(placed.size)).isEqualTo(placed)
                }

                4 -> {
                    val imported = List(data.consumeInt(0, 4)) { station(data) }
                    val merged = StationCollections.mergeFavorites(before, imported)
                    favorites = merged.stations
                    assertThat(merged.added + merged.skipped).isEqualTo(imported.size)
                    assertThat(favorites.take(before.size), "saved stations are never touched").isEqualTo(before)
                    assertThat(favorites.size).isEqualTo(before.size + merged.added)
                }

                else -> {
                    val imported = List(data.consumeInt(0, 4)) { station(data) }
                    val merged = StationCollections.mergePlaylist(before, imported)
                    favorites = merged.stations
                    assertThat(merged.added + merged.skipped).isEqualTo(imported.size)
                    assertThat(favorites.map { it.id }.take(before.size)).isEqualTo(before.map { it.id })
                }
            }
            assertThat(favorites.map { it.id }.distinct().size, "one row per station id").isEqualTo(favorites.size)
        }
    }

    @FuzzTest
    fun heardTracksHistory(data: FuzzedDataProvider) {
        val limit = data.consumeInt(1, 6)
        var history = emptyList<HeardTrack>()
        repeat(data.consumeInt(0, MAX_STEPS)) {
            val track = HeardTrack(
                title = data.pickValue(TITLES),
                artist = data.pickValue(ARTISTS),
                stationId = data.pickValue(STATION_IDS),
                stationName = "Station",
                timestampMillis = data.consumeLong(0, 1_000),
                artworkUrl = data.pickValue(ARTWORK)
            )
            val before = history
            history = if (data.consumeBoolean()) {
                HeardTracks.record(before, track, limit)
            } else {
                HeardTracks.attachArtwork(before, track.title, track.artist, track.stationId, "https://art.example/b")
                    .also { assertThat(it.size, "artwork never adds a row").isEqualTo(before.size) }
            }
            assertThat(history.size).isLessThanOrEqualTo(limit)
            // Either the front entry was added, pushing the rest down (and the oldest out at
            // the cap), or it was merged or left alone; older entries never move otherwise.
            val older = history.drop(1)
            assertThat(older == before.take(older.size) || older == before.drop(1), "older entries keep their order")
                .isTrue()
        }
        assertThat(history.any { it.title.isBlank() && it.artist.isNullOrBlank() }).isFalse()

        val ranked = TopTracks.rank(history, TopTracksTimeframe.ALL_TIME, nowMillis = 0L, timeZone = UTC)
        val rankable = history.filter { it.title.isNotBlank() && !it.artist.isNullOrBlank() }
        assertThat(ranked.sumOf { it.playCount }, "every rankable hearing is counted once").isEqualTo(rankable.size)
        assertThat(ranked.map { it.title.lowercase() to it.artist.lowercase() }.distinct().size).isEqualTo(ranked.size)
        assertThat(ranked.zipWithNext().all { (a, b) -> a.playCount >= b.playCount }, "most played first").isTrue()
    }

    /** A station drawn from a small pool, so ids and URLs collide as often as they differ. */
    private fun station(data: FuzzedDataProvider): Station {
        val id = data.consumeInt(0, 5)
        return Station(
            id = if (id == 0) "" else "id-$id",
            name = "Station ${data.consumeInt(0, 2)}",
            url = "https://stream.example/${data.consumeInt(0, 3)}"
        )
    }

    private companion object {
        const val MAX_STEPS = 24
        val UTC: TimeZone = TimeZone.getTimeZone("UTC")
        val TITLES = listOf("", " ", "Dreams", "dreams", "1901")
        val ARTISTS = listOf(null, "", "Fleetwood Mac", "FLEETWOOD MAC", "Phoenix")
        val STATION_IDS = listOf(null, "a", "b")
        val ARTWORK = listOf(null, "https://art.example/a")
    }
}
