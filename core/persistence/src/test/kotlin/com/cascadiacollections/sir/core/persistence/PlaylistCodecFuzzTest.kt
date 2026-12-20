package com.cascadiacollections.sir.core.persistence

import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isFalse
import assertk.assertions.isNotNull
import assertk.assertions.isNull
import assertk.assertions.isTrue
import com.cascadiacollections.sir.core.model.Station
import com.code_intelligence.jazzer.api.FuzzedDataProvider
import com.code_intelligence.jazzer.junit.FuzzTest
import okhttp3.HttpUrl.Companion.toHttpUrl

/**
 * Fuzzes [PlaylistCodec] with what it is given in the app: the text of a file the user picked
 * to import, the contents of the "add station" URL field, and saved stations to export.
 */
class PlaylistCodecFuzzTest {

    @FuzzTest
    fun parseM3u(data: FuzzedDataProvider) {
        val text = data.consumeRemainingAsString()

        val stations = PlaylistCodec.parseM3u(text)

        for (station in stations) {
            assertThat(isHttpUrl(station.url), "only http(s) lines are stations").isTrue()
            assertThat(station.url, "one whole line").isEqualTo(station.url.trim())
            assertThat(station.url.any { it == '\n' || it == '\r' }).isFalse()
            assertThat(station.id).isEqualTo("imported:${station.url}")
            assertThat(station.name.isBlank()).isFalse()
            assertThat(station.isPlayable).isTrue()
        }
        // What was imported can be exported and imported again without gaining, losing or
        // reordering stations.
        val again = PlaylistCodec.parseM3u(PlaylistCodec.toM3u(stations))
        assertThat(again.map { it.url }).isEqualTo(stations.map { it.url })
        assertThat(again.map { it.name }).isEqualTo(stations.map { it.name.trim() })
    }

    @FuzzTest
    fun parsePls(data: FuzzedDataProvider) {
        val text = data.consumeRemainingAsString()

        val stations = PlaylistCodec.parsePls(text)

        for (station in stations) {
            assertThat(station.url.isBlank()).isFalse()
            assertThat(station.url).isEqualTo(station.url.trim())
            assertThat(text.contains(station.url), "the URL is a File entry of the playlist").isTrue()
            assertThat(station.id).isEqualTo("imported:${station.url}")
            assertThat(station.name.isBlank()).isFalse()
        }
        // The sniffing that routes a picked file here must cope with the same text.
        if (PlaylistCodec.looksLikePls(text)) {
            assertThat(text.contains("[playlist]", ignoreCase = true)).isTrue()
        }
    }

    @FuzzTest
    fun exportedStationsImportBack(data: FuzzedDataProvider) {
        val stations = List(data.consumeInt(0, MAX_STATIONS)) {
            // Names may contain line breaks. Encode arbitrary path data as a URL segment
            // so even a NUL or backslash produces an address a user could have saved.
            val name = data.consumeString(MAX_NAME_LENGTH)
            val path = data.consumeString(MAX_NAME_LENGTH)
            val url = "${data.pickValue(SCHEMES)}host.example/".toHttpUrl()
                .newBuilder()
                .addPathSegment(path)
                .build()
                .toString()
            Station(id = "imported:$url", name = name, url = url)
        }

        val imported = PlaylistCodec.parseM3u(PlaylistCodec.toM3u(stations))

        assertThat(imported.map { it.url }, "one station per exported station, in order")
            .isEqualTo(stations.map { it.url })
        stations.zip(imported).forEach { (exported, back) ->
            val singleLine = exported.name.none { it == '\n' || it == '\r' }
            if (singleLine && exported.name.isNotBlank()) assertThat(back.name).isEqualTo(exported.name.trim())
        }
    }

    @FuzzTest
    fun stationForUrl(data: FuzzedDataProvider) {
        val name = data.consumeString(MAX_NAME_LENGTH)
        val input = data.consumeRemainingAsString()

        val url = PlaylistCodec.normalizeStreamUrl(input)
        val station = PlaylistCodec.stationForUrl(input, name)

        if (url == null) {
            assertThat(station).isNull()
            return
        }
        // Accepted means usable as it stands: an absolute http(s) URL with a host, as OkHttp
        // (which opens it) reads it. Not java.net.URI, which refuses `a_b.example` and IDN hosts
        // that every other rule takes (StationUrlRulesFuzzTest).
        assertThat(url.any(Char::isWhitespace)).isFalse()
        val parsed = url.toHttpUrl()
        assertThat(parsed.scheme in setOf("http", "https")).isTrue()
        assertThat(parsed.host.isEmpty()).isFalse()
        assertThat(PlaylistCodec.normalizeStreamUrl(url), "normalizing twice changes nothing").isEqualTo(url)

        assertThat(station).isNotNull()
        checkNotNull(station)
        assertThat(station.url).isEqualTo(url)
        assertThat(station.id).isEqualTo("imported:$url")
        assertThat(station.isPlayable).isTrue()
        assertThat(station.name.isBlank(), "a station always has a name to show").isFalse()
        if (name.isNotBlank()) assertThat(station.name).isEqualTo(name.trim())
    }

    private fun isHttpUrl(url: String) = SCHEMES.any { url.startsWith(it, ignoreCase = true) }

    private companion object {
        const val MAX_STATIONS = 4
        const val MAX_NAME_LENGTH = 24
        val SCHEMES = listOf("http://", "https://")
    }
}
