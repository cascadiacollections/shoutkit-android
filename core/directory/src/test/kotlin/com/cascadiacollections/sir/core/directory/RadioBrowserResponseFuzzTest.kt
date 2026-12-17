package com.cascadiacollections.sir.core.directory

import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isFalse
import assertk.assertions.isLessThanOrEqualTo
import assertk.assertions.isTrue
import com.cascadiacollections.sir.core.model.StationQuery
import com.code_intelligence.jazzer.api.FuzzedDataProvider
import com.code_intelligence.jazzer.junit.FuzzTest
import java.io.File
import java.io.IOException
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.SerializationException
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * Fuzzes everything read from radio-browser.info, a volunteer-run directory of
 * community-edited records: response bodies, station names and favicons, the discovered
 * mirror list, and the snapshot of all that kept on disk.
 */
class RadioBrowserResponseFuzzTest {

    @FuzzTest
    fun responseBody(data: FuzzedDataProvider) {
        val limit = data.consumeInt(-1, 2 * StationQuery.MAX_LIMIT)
        val filters = StationSearchFilters(
            bitrateMinKbps = data.consumeInt(-1, 400),
            bitrateMaxKbps = data.consumeInt(-1, 400),
            countryCode = data.pickValue(COUNTRIES)
        )
        val body = data.consumeRemainingAsString()
        // OkHttp drops a leading byte order mark while decoding the body.
        val blank = body.removePrefix("﻿").isBlank()
        // Not JSON at all (a proxy's HTML page) is the mirror's fault too, and fails over.
        val first = body.trimStart('\uFEFF', ' ', '\t', '\r', '\n').firstOrNull()
        val failsOver = blank || (first != '[' && first != '{')
        transport.handler = { Reply.Http(body = body) }

        transport.requests.clear()
        val stations = runBlocking { directory.search(StationQuery("jazz", limit), filters) }
        // A blank or non-JSON body is a sick mirror and fails over; JSON that does not decode
        // would fail identically everywhere, so it is reported after a single request.
        assertThat(transport.requests.size).isEqualTo(if (failsOver) ATTEMPTS else 1)
        stations.fold(
            onSuccess = { found ->
                assertThat(found.size).isLessThanOrEqualTo(limit.coerceIn(1, StationQuery.MAX_LIMIT))
                for (station in found) {
                    assertThat(station.isPlayable).isTrue()
                    assertThat(station.name.isNotBlank() && station.id.isNotBlank(), "named, with an id").isTrue()
                    assertThat(station.streamUrl).isEqualTo(station.streamUrl.trim())
                    assertThat(filters.matches(station)).isTrue()
                    assertThat(station.name).isEqualTo(station.name.trim())
                    assertThat(station.favicon?.isBlank() ?: false).isFalse()
                    assertThat(station.favicon?.toHttpUrlOrNull()?.scheme == "http", "cleartext favicon").isFalse()
                }
            },
            onFailure = { assertExpected(it, failsOver) }
        )

        transport.requests.clear()
        val tags = runBlocking { directory.topTags(limit) }
        assertThat(transport.requests.size).isEqualTo(if (failsOver) ATTEMPTS else 1)
        tags.fold(
            onSuccess = { found ->
                for (tag in found) {
                    assertThat(tag.name.isEmpty()).isFalse()
                    assertThat(tag.name).isEqualTo(tag.name.trim())
                    assertThat(tag.displayName.isBlank()).isFalse()
                }
                // One chip per genre the user can tell apart (ShoutKit #329).
                val chips = found.map { it.displayName.lowercase(Locale.ROOT) }
                assertThat(chips.distinct()).isEqualTo(chips)
            },
            onFailure = { assertExpected(it, failsOver) }
        )
    }

    @FuzzTest
    fun stationNameAndFavicon(data: FuzzedDataProvider) {
        val raw = data.consumeRemainingAsString()

        val name = StationNameFormatter.normalize(raw)
        assertThat(name).isEqualTo(name.trim())
        assertThat(name.isEmpty(), "only a blank name normalizes to nothing").isEqualTo(raw.isBlank())
        if (name != raw.trim()) {
            assertThat('_' in name || "  " in name, "cleaned names have no underscores or runs of spaces").isFalse()
        }

        val favicon = StationNameFormatter.normalizeFavicon(raw)
        assertThat(favicon == null, "only a blank favicon normalizes to none").isEqualTo(raw.isBlank())
        assertThat(StationNameFormatter.normalizeFavicon(favicon), "normalizing twice changes nothing")
            .isEqualTo(favicon)
        // The upgrade to https points at the same resource. OkHttp prints a few hosts that
        // are not DNS names (`ó|ð` becomes `xn--|-…`) in a form it cannot read back; nothing
        // can be loaded from those either way, so they are skipped.
        val given = raw.trim().toHttpUrlOrNull()
        val upgraded = favicon?.toHttpUrlOrNull()
        if (given != null && upgraded != null) {
            assertThat(upgraded.scheme, "scheme of $favicon").isEqualTo("https")
            assertThat(upgraded.host, "host of $favicon").isEqualTo(given.host)
            assertThat(upgraded.encodedPath, "path of $favicon").isEqualTo(given.encodedPath)
            assertThat(upgraded.encodedQuery, "query of $favicon").isEqualTo(given.encodedQuery)
        }
    }

    @FuzzTest
    fun discoveredMirrors(data: FuzzedDataProvider) {
        val names = List(data.consumeInt(0, 4)) { data.consumeString(MAX_HOST_LENGTH) }

        val usable = names.mapNotNull { name ->
            val base = DiscoveringMirrorProvider.toBaseUrl(name) ?: return@mapNotNull null
            // Nothing but https and a plain DNS name: no port, path, credentials or query that
            // a malformed entry could use to send requests somewhere else.
            val host = base.removePrefix("https://")
            assertThat(base).isEqualTo("https://$host")
            assertThat(host.all { it in 'a'..'z' || it in '0'..'9' || it == '-' || it == '.' }).isTrue()
            assertThat(DiscoveringMirrorProvider.toBaseUrl(host)).isEqualTo(base)
            base.toHttpUrlOrNull()?.let { url ->
                assertThat(url.host).isEqualTo(host)
                assertThat(url.toString()).isEqualTo("$base/")
            }
            base
        }

        val provider = DiscoveringMirrorProvider(source = { names }, fallback = FALLBACK, shuffle = { it })
        val mirrors = runBlocking { provider.mirrors() }
        val expected = usable.distinct().ifEmpty { FALLBACK } - RotatingMirrorProvider.ALL_MIRRORS_HOST
        assertThat(mirrors).isEqualTo(expected + RotatingMirrorProvider.ALL_MIRRORS_HOST)
    }

    @FuzzTest
    fun storedSnapshot(data: FuzzedDataProvider) {
        snapshotFile.writeBytes(data.consumeRemainingAsBytes())

        // "Never throws for bad data": a file that does not decode reads as absent.
        val snapshot = runBlocking { FileDiscoverySnapshotStore(snapshotFile, Dispatchers.Unconfined).read() }

        if (snapshot != null) assertThat(snapshot.schemaVersion).isEqualTo(DiscoverySnapshot.SCHEMA_VERSION)
    }

    private fun assertExpected(failure: Throwable, mirrorFault: Boolean) {
        if (mirrorFault) {
            assertThat(failure is IOException, "a blank or non-JSON body is an I/O failure, was $failure").isTrue()
        } else {
            // kotlinx.serialization 1.13 reads past the end of a body that stops inside a quoted
            // number; the request still fails, with that exception as the reason.
            val decodeFailure = failure is SerializationException || failure is StringIndexOutOfBoundsException
            assertThat(decodeFailure, "a bad body is a decode failure, was $failure").isTrue()
        }
    }

    private companion object {
        const val ATTEMPTS = 2
        const val MAX_HOST_LENGTH = 40
        val COUNTRIES = listOf(null, "", "de", "US")
        val FALLBACK = listOf("https://fallback.example")
        val MIRRORS = listOf("https://m1.example", "https://m2.example")

        val transport = FakeTransport()
        val directory = RadioBrowserDirectory(
            httpClient = transport.client,
            mirrorProvider = RotatingMirrorProvider(MIRRORS, shuffle = { it }),
            ioDispatcher = Dispatchers.Unconfined,
            retryPolicy = RetryPolicy(maxAttempts = ATTEMPTS, baseDelayMs = 0)
        )
        val snapshotFile: File = File.createTempFile("discovery-snapshot", ".json").apply { deleteOnExit() }
    }
}
