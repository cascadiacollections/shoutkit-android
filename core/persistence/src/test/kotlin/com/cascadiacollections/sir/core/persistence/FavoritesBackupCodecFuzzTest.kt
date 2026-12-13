package com.cascadiacollections.sir.core.persistence

import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isFalse
import assertk.assertions.isTrue
import com.cascadiacollections.sir.core.model.Station
import com.code_intelligence.jazzer.api.FuzzedDataProvider
import com.code_intelligence.jazzer.junit.FuzzTest

/**
 * Fuzzes [FavoritesBackupCodec] with the text of a backup file the user picked to import,
 * which may have been written by ShoutKit, by another build, or by hand.
 */
class FavoritesBackupCodecFuzzTest {

    @FuzzTest
    fun decode(data: FuzzedDataProvider) {
        val fileName = if (data.consumeBoolean()) "favorites.json" else null
        val text = data.consumeRemainingAsString()

        FavoritesBackupCodec.looksLikeBackup(text, fileName)
        val stations = try {
            FavoritesBackupCodec.decode(text)
        } catch (_: IllegalArgumentException) {
            // The documented failures (SerializationException, UnsupportedSchemaException) are
            // both IllegalArgumentExceptions, and that is all the importer catches.
            return
        }

        assertThat(FavoritesBackupCodec.looksLikeBackup(text, fileName = null), "sniffed as a backup").isTrue()
        assertThat(stations.map { it.id }.distinct().size, "ids are unique").isEqualTo(stations.size)
        for (station in stations) {
            assertThat(station.id.isBlank()).isFalse()
            assertThat(station.name.isBlank()).isFalse()
            assertThat(station.favicon?.isBlank() ?: false).isFalse()
            assertThat(station.tags).isEqualTo(station.tags.trim())
        }

        // Exporting what was imported and importing that again loses nothing the format carries.
        val again = FavoritesBackupCodec.decode(FavoritesBackupCodec.encode(stations))
        assertThat(again.map(::carried)).isEqualTo(stations.map(::carried))
    }

    /** What a backup entry holds of a station: one genre, and no URL when there is none to play. */
    private fun carried(station: Station): Station = station.copy(
        url = station.url.ifBlank { "" },
        tags = station.tagList.firstOrNull().orEmpty()
    )
}
