package com.cascadiacollections.sir.core.directory

import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.containsNone
import assertk.assertions.isEqualTo
import assertk.assertions.isFalse
import assertk.assertions.isNull
import assertk.assertions.isTrue
import org.junit.Test

class GenreCurationTest {

    /** The directory's real top tags on 24 December 2026, in its order. */
    private val liveTopTags = listOf(
        "pop", "usa", "united states", "music", "news", "rock", "south-america", "western-europe",
        "talk", "hits", "dance", "1980s", "oldies", "public radio", "classical", "jazz",
        "entretenimiento", "1990s", "radio", "christian", "electronic", "top 40", "brazil",
        "estación", "de", "germany", "local", "community radio", "méxico", "norteamérica", "fm",
        "classic hits", "country", "br", "classic rock", "música", "moi merino",
        "adult contemporary", "co", "español", "house", "latinoamérica", "religious", "colombia",
        "central-america", "local radio", "local news", "gospel"
    ).map { Tag(it) }

    @Test
    fun `countries, regions, languages and filler are dropped from the live list`() {
        val names = GenreCuration.curate(liveTopTags).map { it.name }

        assertThat(names).containsNone(
            "usa", "united states", "music", "south-america", "western-europe", "entretenimiento",
            "radio", "brazil", "estación", "de", "germany", "local", "méxico", "norteamérica", "fm",
            "br", "música", "moi merino", "co", "español", "latinoamérica", "colombia",
            "central-america", "local radio", "local news"
        )
    }

    @Test
    fun `what is left out of the genres is kept apart, in the directory's order`() {
        val tags = listOf(Tag("pop", 9), Tag("usa", 8), Tag("music", 7), Tag("1980s", 6), Tag("español", 5))

        assertThat(GenreCuration.others(tags).map { it.name }).containsExactly("usa", "music", "español")
        // Every tag is offered once: as a genre or after them.
        assertThat((GenreCuration.curate(tags).take(2) + GenreCuration.others(tags)).map { it.name })
            .containsExactly("pop", "1980s", "usa", "music", "español")
    }

    @Test
    fun `genres keep the directory's order`() {
        val names = GenreCuration.curate(liveTopTags).map { it.name }

        assertThat(names).containsExactly(
            "pop", "news", "rock", "talk", "hits", "dance", "1980s", "oldies", "public radio",
            "classical", "jazz", "1990s", "christian", "electronic", "top 40", "community radio",
            "classic hits", "country", "classic rock", "adult contemporary", "house", "religious",
            "gospel"
        )
    }

    @Test
    fun `two spellings of one genre make one chip, the directory's first`() {
        val curated = GenreCuration.curate(
            (listOf("1980s", "80s", "hip-hop", "hip hop", "Rock", "rock") + bundled()).map { Tag(it) }
        )

        assertThat(curated.map { it.name }.take(3)).containsExactly("1980s", "hip-hop", "Rock")
    }

    @Test
    fun `a short live list is topped up with bundled genres it does not already have`() {
        val curated = GenreCuration.curate(listOf(Tag("jazz", 10), Tag("usa", 9), Tag("1980s", 8)))

        assertThat(curated.take(2)).containsExactly(Tag("jazz", 10), Tag("1980s", 8))
        // "jazz" and "80s" are not repeated from the bundled list.
        assertThat(curated.count { it.name == "jazz" }).isEqualTo(1)
        assertThat(curated.map { it.name }).containsNone("80s", "usa")
        assertThat(curated.size).isEqualTo(2 + Tag.CURATED.size - 2)
    }

    @Test
    fun `an empty list gives the bundled genres`() {
        assertThat(GenreCuration.curate(emptyList())).isEqualTo(Tag.CURATED)
    }

    @Test
    fun `every bundled genre is a genre`() {
        Tag.CURATED.forEach { assertThat(GenreCuration.isGenre(it.name), name = it.name).isTrue() }
    }

    @Test
    fun `places are not genres`() {
        listOf("usa", "United States", "south-america", "de", "español", "music", "fm", "")
            .forEach { assertThat(GenreCuration.isGenre(it), name = it).isFalse() }
    }

    private fun bundled() = Tag.CURATED.map { it.name }

    @Test
    fun `a station's genre is its first tag that is one`() {
        assertThat(GenreCuration.primaryGenre(listOf("aac", "1930", "jazz", "blues"))?.name).isEqualTo("jazz")
        assertThat(GenreCuration.primaryGenre(listOf("Public Radio", "news"))?.displayName).isEqualTo("Public Radio")
    }

    @Test
    fun `a station with no genre among its tags has none`() {
        assertThat(GenreCuration.primaryGenre(listOf("hls", "california", "usa"))).isNull()
        assertThat(GenreCuration.primaryGenre(emptyList())).isNull()
    }
}
