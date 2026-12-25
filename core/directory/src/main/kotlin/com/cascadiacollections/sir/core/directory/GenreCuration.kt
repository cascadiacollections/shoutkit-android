package com.cascadiacollections.sir.core.directory

/**
 * Turns the directory's most-used tags into a list of genres worth a chip.
 *
 * radio-browser tags are free text, so its top tags mix genres with countries ("usa",
 * "brazil"), regions ("south-america"), languages ("español"), country codes ("de", "br")
 * and filler ("music", "radio", "fm"). Close to half of the top 48 are not genres, and a
 * listener who taps "Usa" gets an arbitrary slice of one country, not a kind of radio.
 *
 * The rule is an allow-list rather than a block-list: the set of places and filler words is
 * open-ended, the set of genres people browse by is not. The directory still decides the
 * order (most stations first) and which of the known genres are offered at all.
 */
object GenreCuration {

    /** Fewer live genres than this and the bundled ones are added after them. */
    const val MINIMUM_GENRES: Int = 12

    /**
     * The genres among [tags], in the directory's order, one per genre: "1980s" and "80s"
     * are the same chip, and the first one the directory lists wins. When fewer than
     * [MINIMUM_GENRES] survive, [Tag.CURATED] genres not already present follow them.
     */
    fun curate(tags: List<Tag>): List<Tag> {
        val seen = HashSet<String>()
        val genres = tags.filter { tag ->
            val key = canonical(tag.name)
            key in GENRES && seen.add(key)
        }
        if (genres.size >= MINIMUM_GENRES) return genres
        return genres + Tag.CURATED.filter { seen.add(canonical(it.name)) }
    }

    /**
     * The [tags] that [curate] leaves out, in the directory's order: places, languages and
     * filler. Not worth a chip up front, but a listener could browse by any of them before
     * the genres were curated, so they are still offered after the genres.
     */
    fun others(tags: List<Tag>): List<Tag> = tags.filterNot { canonical(it.name) in GENRES }

    /** Whether [name] is a genre the browse chips offer. */
    fun isGenre(name: String): Boolean = canonical(name) in GENRES

    /**
     * The first of a station's [tags] that is a genre, for a one-word "what kind of station is
     * this". Stations tag themselves with codecs, years and places as readily as with genres
     * ("aac", "1930", "california"), so the first tag alone is often not an answer. `null`
     * when none of the tags is a genre.
     */
    fun primaryGenre(tags: List<String>): Tag? = tags.firstOrNull(::isGenre)?.let(::Tag)

    /** Lower-cased, single-spaced, hyphens as spaces, with spelling variants folded together. */
    private fun canonical(name: String): String {
        val normalized = name.trim().lowercase().replace('-', ' ').replace('_', ' ')
            .split(' ').filter { it.isNotEmpty() }.joinToString(" ")
        return ALIASES[normalized] ?: normalized
    }

    private val ALIASES: Map<String, String> = mapOf(
        "1960s" to "60s",
        "1970s" to "70s",
        "1980s" to "80s",
        "1990s" to "90s",
        "2000s" to "00s",
        "hiphop" to "hip hop",
        "rap" to "hip hop",
        "rnb" to "r&b",
        "r'n'b" to "r&b",
        "chill" to "chillout",
        "chill out" to "chillout",
        "sport" to "sports",
        "children" to "kids",
        "electronica" to "electronic",
        "alternative rock" to "alternative",
        "heavy metal" to "metal",
        "top40" to "top 40",
        "drum and bass" to "drum & bass",
        "dnb" to "drum & bass"
    )

    private val GENRES: Set<String> = setOf(
        "pop", "rock", "jazz", "classical", "news", "talk", "electronic", "dance", "hip hop",
        "country", "ambient", "chillout", "lounge", "oldies", "60s", "70s", "80s", "90s", "00s",
        "indie", "alternative", "metal", "reggae", "blues", "soul", "funk", "r&b", "disco",
        "house", "techno", "trance", "edm", "drum & bass", "dubstep", "folk", "world", "latin",
        "salsa", "reggaeton", "k pop", "j pop", "anime", "soundtrack", "gospel", "christian",
        "religious", "sports", "comedy", "kids", "classic rock", "classic hits", "hits",
        "top 40", "adult contemporary", "easy listening", "smooth jazz", "punk", "hard rock",
        "soft rock", "opera", "instrumental", "new age", "public radio", "community radio",
        "college radio", "culture", "bollywood", "schlager", "christmas"
    )
}
