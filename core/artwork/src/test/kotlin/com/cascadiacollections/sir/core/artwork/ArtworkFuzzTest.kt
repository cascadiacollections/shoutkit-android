package com.cascadiacollections.sir.core.artwork

import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isFalse
import assertk.assertions.isLessThanOrEqualTo
import assertk.assertions.isTrue
import com.code_intelligence.jazzer.api.FuzzedDataProvider
import com.code_intelligence.jazzer.junit.FuzzTest
import java.util.Locale

/**
 * Fuzzes what the artwork pipeline takes from outside the app: the iTunes Search response,
 * the track text and region its request is built from, the first bytes of an image
 * download, and the station name a placeholder monogram is derived from.
 */
class ArtworkFuzzTest {

    @FuzzTest
    fun searchResponse(data: FuzzedDataProvider) {
        val body = data.consumeRemainingAsString()

        val art = try {
            ITunesSearch.parse(body)
        } catch (_: IllegalArgumentException) {
            // SerializationException is one, and the lookup catches nothing wider.
            return
        }

        if (art != null) {
            assertThat(art.artworkUrl.isBlank()).isFalse()
            assertThat(ITunesSearch.upscale(art.artworkUrl), "already the large rendition").isEqualTo(art.artworkUrl)
            assertThat(art.trackViewUrl?.isBlank() ?: false).isFalse()
        }
    }

    @FuzzTest
    fun searchRequest(data: FuzzedDataProvider) {
        val country = if (data.consumeBoolean()) data.consumeString(MAX_COUNTRY_LENGTH) else null
        val artist = data.consumeString(MAX_TERM_LENGTH)
        val title = data.consumeRemainingAsString()

        val storefront = ITunesSearch.storefront(country)
        assertThat(storefront.length == 2 && storefront.all { it in 'A'..'Z' }, "storefront <$storefront>").isTrue()

        val url = ITunesSearch.searchUrl(artist, title, country)
        assertThat(url.host).isEqualTo("itunes.apple.com")
        assertThat(url.encodedPath).isEqualTo("/search")
        assertThat(url.queryParameterNames).isEqualTo(setOf("term", "media", "entity", "limit", "country"))
        assertThat(url.queryParameter("country")).isEqualTo(storefront)
        // Unpaired surrogates have no UTF-8 form, so only well-formed text is compared.
        val term = "${artist.trim()} ${title.trim()}"
        if (term == String(term.toByteArray())) assertThat(url.queryParameter("term")).isEqualTo(term)
    }

    @FuzzTest
    fun webPageSniffing(data: FuzzedDataProvider) {
        val mimeType = data.pickValue(MIME_TYPES)
        val head = data.consumeRemainingAsBytes()

        val isWebPage = WebPageArtworkGuard.isWebPage(mimeType, head)

        if (mimeType != null && mimeType.lowercase() in HTML_TYPES) assertThat(isWebPage).isTrue()
        // What comes before the markup does not hide it: a byte order mark, then whitespace.
        val startsWithBom = head.size >= UTF8_BOM.size && head.copyOf(UTF8_BOM.size).contentEquals(UTF8_BOM)
        if (!startsWithBom) {
            assertThat(WebPageArtworkGuard.isWebPage(mimeType, UTF8_BOM + head), "with a byte order mark")
                .isEqualTo(isWebPage)
            assertThat(WebPageArtworkGuard.isWebPage(mimeType, " \r\n".toByteArray() + head), "after whitespace")
                .isEqualTo(isWebPage)
        }
    }

    @FuzzTest
    fun monogram(data: FuzzedDataProvider) {
        val id = if (data.consumeBoolean()) data.consumeString(MAX_TERM_LENGTH) else null
        val name = data.consumeRemainingAsString()

        val monogram = StationMonogram.of(id, name)

        assertThat(monogram.initials.isEmpty()).isFalse()
        // Uppercasing spells a few letters as several ("ß" as "SS", "ŉ" as "ʼN"), so only
        // names without one of those are held to the two characters the tile has room for.
        if (name.none { it.toString().uppercase(Locale.ROOT).length > 1 }) {
            assertThat(monogram.initials.codePointCount(0, monogram.initials.length), "<${monogram.initials}>")
                .isLessThanOrEqualTo(2)
        }
        assertThat(monogram.hue >= 0f && monogram.hue < 360f, "hue ${monogram.hue}").isTrue()
        assertThat(StationMonogram.of(id, name), "stable for the same station").isEqualTo(monogram)
        assertThat(StationMonogram.hue(id?.takeIf { it.isNotBlank() } ?: name)).isEqualTo(monogram.hue)
    }

    @FuzzTest
    fun lruCacheMatchesReferenceModel(data: FuzzedDataProvider) {
        val maxSize = data.consumeInt(1, 4)
        val cache = LruCache<Int, Int?>(maxSize)
        // The reference: keys in use order, least recently used first.
        val model = ArrayList<Pair<Int, Int?>>()
        repeat(data.consumeInt(0, MAX_STEPS)) { step ->
            val key = data.consumeInt(0, 5)
            val known = model.indexOfFirst { it.first == key }
            when (data.consumeInt(0, 2)) {
                0 -> {
                    val value = step.takeIf { data.consumeBoolean() }
                    cache[key] = value
                    if (known >= 0) model.removeAt(known)
                    model += key to value
                    if (model.size > maxSize) model.removeAt(0)
                }

                1 -> {
                    assertThat(cache[key]).isEqualTo(model.getOrNull(known)?.second)
                    if (known >= 0) model += model.removeAt(known)
                }

                else -> assertThat(cache.contains(key)).isEqualTo(known >= 0)
            }
            assertThat(cache.size()).isEqualTo(model.size)
            assertThat(cache.size()).isLessThanOrEqualTo(maxSize)
        }
        // Reading every key the model holds, oldest first, must find each one still cached.
        for ((key, value) in model.toList()) {
            assertThat(cache.contains(key)).isTrue()
            assertThat(cache[key]).isEqualTo(value)
        }
    }

    private companion object {
        const val MAX_COUNTRY_LENGTH = 4
        const val MAX_TERM_LENGTH = 32
        const val MAX_STEPS = 32
        val HTML_TYPES = setOf("text/html", "application/xhtml+xml")
        val MIME_TYPES = listOf(null, "", "image/png", "text/html", "TEXT/HTML", "application/xhtml+xml", "text/plain")
        val UTF8_BOM = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())
    }
}
