package com.cascadiacollections.sir.core.directory

import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import assertk.assertions.isFalse
import assertk.assertions.isTrue
import com.cascadiacollections.sir.core.model.Station
import org.junit.Test

class SearchRankingTest {

    private fun station(name: String, id: String = name, url: String = "https://example.com/$id") =
        Station(id = id, name = name, url = url)

    private val keywordList =
        "SMOOTH JAZZ - Lounge, Chill, Bossa Nova, Best Jazz Hits 24/7 - Relax Music Radio Online"

    @Test
    fun `a keyword list sorts after station names, whatever the directory's order`() {
        val results = listOf(station(keywordList), station("Radio Swiss Jazz"), station("Jazz24"))

        assertThat(SearchRanking.rank("jazz", results).map { it.name })
            .containsExactly("Radio Swiss Jazz", "Jazz24", keywordList)
    }

    @Test
    fun `the exact name comes first`() {
        val results = listOf(station("NPR News"), station("Classical NPR"), station("npr"))

        assertThat(SearchRanking.rank("NPR", results).map { it.name })
            .containsExactly("npr", "NPR News", "Classical NPR")
    }

    @Test
    fun `a word that starts with the query beats a name that only contains it`() {
        val results = listOf(station("Comparadise FM"), station("Radio Paradise"), station("Paradise 104"))

        assertThat(SearchRanking.rank("par", results).map { it.name })
            .containsExactly("Radio Paradise", "Paradise 104", "Comparadise FM")
    }

    @Test
    fun `word starts use the full preceding Unicode code point`() {
        val afterLetter = station("𠮷FM")
        val afterDigit = station("𝟙FM")
        val afterVowelMark = station("हैFM")
        val afterSymbol = station("🎵FM")
        val afterSpace = station("Radio FM")
        val results = listOf(afterLetter, afterDigit, afterVowelMark, afterSymbol, afterSpace)

        assertThat(SearchRanking.rank("fm", results))
            .containsExactly(afterSymbol, afterSpace, afterLetter, afterDigit, afterVowelMark)
    }

    @Test
    fun `equal matches keep the directory's order`() {
        val results = listOf(station("KEXP 90.3 Seattle"), station("KEXP 91.7 Bay Area"), station("KEXP HD2"))

        assertThat(SearchRanking.rank("kexp", results)).isEqualTo(results)
    }

    @Test
    fun `a blank query changes nothing`() {
        val results = listOf(station("b"), station("a"))

        assertThat(SearchRanking.rank("  ", results)).isEqualTo(results)
    }

    @Test
    fun `sixty characters is still a station name`() {
        assertThat(SearchRanking.isKeywordList("x".repeat(60))).isFalse()
        assertThat(SearchRanking.isKeywordList("x".repeat(61))).isTrue()
    }

    @Test
    fun `local matches are saved stations in their order, then unsaved recents`() {
        val saved = listOf(station("KEXP 90.3 FM"), station("Radio Paradise"), station("KEXP Seattle"))
        val recents = listOf(station("kexp hd2"), station("KEXP Seattle"), station("FIP"))

        assertThat(SearchRanking.localMatches(" kexp ", saved, recents).map { it.name })
            .containsExactly("KEXP 90.3 FM", "KEXP Seattle", "kexp hd2")
    }

    @Test
    fun `nothing matches a blank query, and unplayable stations are not offered`() {
        val saved = listOf(station("KEXP"), Station(id = "x", name = "KEXP backup", url = ""))

        assertThat(SearchRanking.localMatches("", saved, emptyList())).isEmpty()
        assertThat(SearchRanking.localMatches("kexp", saved, emptyList()).map { it.name }).containsExactly("KEXP")
    }

    @Test
    fun `directory results drop the stations already listed, by id or stream`() {
        val local = listOf(
            station("KEXP", id = "uuid-1"),
            station("My KEXP", id = "imported:https://kexp.example/stream", url = "https://kexp.example/stream")
        )
        val results = listOf(
            station("KEXP 90.3", id = "uuid-1"),
            station("KEXP mirror", id = "uuid-2", url = "https://kexp.example/stream"),
            station("KEXP HD2", id = "uuid-3")
        )

        assertThat(SearchRanking.withoutLocal(results, local).map { it.id }).containsExactly("uuid-3")
        assertThat(SearchRanking.withoutLocal(results, emptyList())).isEqualTo(results)
    }

    @Test
    fun `a name is found without typing its accents`() {
        val radio = station("Rádio Comercial")
        val cafe = station("Café del Mar")

        assertThat(SearchRanking.localMatches("radio", listOf(radio, cafe), emptyList())).containsExactly(radio)
        assertThat(SearchRanking.localMatches("café", listOf(radio, cafe), emptyList())).containsExactly(cafe)
        assertThat(SearchRanking.localMatches("cafe del", emptyList(), listOf(cafe))).containsExactly(cafe)
    }

    @Test
    fun `search keeps vowel marks that distinguish names in Devanagari`() {
        val match = station("दिन")
        val other = station("दुन")
        val stations = listOf(other, match)

        assertThat(SearchRanking.localMatches("दिन", stations, emptyList())).containsExactly(match)
        assertThat(SearchRanking.rank("दिन", stations)).containsExactly(match, other)
    }

    @Test
    fun `an accented name ranks as the match it is`() {
        val exact = station("Rádio")
        val other = station("Top Radio Hits")

        assertThat(SearchRanking.rank("radio", listOf(other, exact))).containsExactly(exact, other)
    }
}
