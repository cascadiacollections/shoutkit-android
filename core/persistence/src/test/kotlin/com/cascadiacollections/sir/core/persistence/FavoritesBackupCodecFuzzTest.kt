package com.cascadiacollections.sir.core.persistence

import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isFalse
import assertk.assertions.isTrue
import com.cascadiacollections.sir.core.model.Station
import com.code_intelligence.jazzer.api.FuzzedDataProvider
import com.code_intelligence.jazzer.junit.FuzzTest
import java.net.URI
import java.util.Locale
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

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
            assertThat(station.name).isEqualTo(station.name.trim())
            assertThat(station.tags).isEqualTo(station.tags.trim())
            // What an import saves is backed up with the app's data: never a file:,
            // javascript: or host-less stream, and only https artwork (ShoutKit #329).
            if (station.url.isNotEmpty()) {
                assertThat(webUrl(station.url, "http", "https"), "an http(s) stream with a host").isTrue()
            }
            station.favicon?.let { assertThat(webUrl(it, "https"), "https artwork with a host").isTrue() }
        }

        // Exporting what was imported and importing that again loses nothing the format carries.
        val again = FavoritesBackupCodec.decode(FavoritesBackupCodec.encode(stations))
        assertThat(again.map(::carried)).isEqualTo(stations.map(::carried))
    }

    private fun webUrl(text: String, vararg schemes: String): Boolean {
        val uri = runCatching { URI(text) }.getOrNull()
        val scheme = text.substringBefore(':', missingDelimiterValue = "").lowercase(Locale.ROOT)
        // java.net.URI has no host for some names OkHttp accepts (`a_b.example`), so the
        // authority stands in for it; either way it must be there as written.
        val authority = uri?.rawAuthority ?: text.substringAfter("://", "").substringBefore('/')
        return scheme in schemes && text.startsWith("$scheme://", ignoreCase = true) &&
            authority.substringAfterLast('@').isNotEmpty() && text.toHttpUrlOrNull() != null
    }

    /** What a backup entry holds of a station: one genre, and no URL when there is none to play. */
    private fun carried(station: Station): Station = station.copy(
        url = station.url.ifBlank { "" },
        tags = station.tagList.firstOrNull().orEmpty()
    )
}
