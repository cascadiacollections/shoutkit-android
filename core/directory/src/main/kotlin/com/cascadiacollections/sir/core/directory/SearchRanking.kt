package com.cascadiacollections.sir.core.directory

import com.cascadiacollections.sir.core.model.Station
import java.text.Normalizer

/**
 * Orders name-search results for someone looking for a station they already have in mind.
 *
 * The directory answers a name search with every station whose name contains the text, most
 * clicked first. Station names are free text, and some are a paragraph of keywords ("Smooth
 * Jazz - Lounge - Chill - Best Jazz Hits 24/7 ..."), so a search for "jazz" can put those ahead
 * of stations that are simply called jazz, and each took most of a screen. The rules, in order:
 *
 * 1. A name that is a station name comes before one that is a keyword list.
 * 2. A name that is the query comes first, then names where the query starts a word
 *    ("Radio **Par**adise" for "par"), then names that only contain it.
 * 3. Otherwise the directory's order (popularity) stands: the sort is stable.
 */
object SearchRanking {

    /** Longer than this and a name is treated as a keyword list, not a station name. */
    const val KEYWORD_LIST_LENGTH: Int = 60

    /** [results] reordered for [query]; the same stations, none added or dropped. */
    fun rank(query: String, results: List<Station>): List<Station> {
        val text = fold(query.trim())
        if (text.isEmpty()) return results
        return results.sortedBy { score(text, it.name) }
    }

    /**
     * Stations the listener already has whose name matches [query]: saved ones in their own
     * order, then recently played ones that are not saved. These need no network, so they can
     * be offered at once and when the directory cannot answer.
     */
    fun localMatches(query: String, saved: List<Station>, recents: List<Station>): List<Station> {
        val text = fold(query.trim())
        if (text.isEmpty()) return emptyList()
        val seen = HashSet<String>()
        return (saved + recents).filter { station ->
            station.isPlayable && fold(station.name).contains(text, ignoreCase = true) && seen.add(station.id)
        }
    }

    /** [results] without the stations already listed in [local], matched by id or stream URL. */
    fun withoutLocal(results: List<Station>, local: List<Station>): List<Station> {
        if (local.isEmpty()) return results
        val ids = local.mapTo(HashSet()) { it.id }
        val urls = local.flatMapTo(HashSet()) { listOf(it.url, it.urlResolved) }.apply { remove("") }
        return results.filterNot { it.id in ids || it.url in urls || it.urlResolved in urls }
    }

    /**
     * [text] without accents on Latin letters, so "radio" finds "Rádio Comercial". Keep marks
     * in other scripts, where they can be distinct vowels or other parts of a word.
     */
    private fun fold(text: String): String {
        if (text.all { it.code < FIRST_NON_ASCII }) return text
        val decomposed = Normalizer.normalize(text, Normalizer.Form.NFD)
        val folded = LATIN_WITH_MARKS.replace(decomposed, "$1")
        return Normalizer.normalize(folded, Normalizer.Form.NFC)
    }

    /** [query] is already folded. */
    private fun score(query: String, name: String): Int {
        val trimmed = fold(name.trim())
        val match = when {
            trimmed.equals(query, ignoreCase = true) -> EXACT
            startsAWord(trimmed, query) -> WORD_START
            trimmed.contains(query, ignoreCase = true) -> CONTAINS
            else -> NO_MATCH
        }
        return if (isKeywordList(trimmed)) match + KEYWORD_LIST_PENALTY else match
    }

    /** Whether [name] is long enough to be a list of keywords rather than a station's name. */
    fun isKeywordList(name: String): Boolean = name.trim().length > KEYWORD_LIST_LENGTH

    private val LATIN_WITH_MARKS = Regex("(\\p{IsLatin})\\p{M}+")
    private const val FIRST_NON_ASCII = 0x80

    private fun startsAWord(name: String, query: String): Boolean {
        var index = name.indexOf(query, ignoreCase = true)
        while (index >= 0) {
            if (index == 0 || !isWordContinuation(name.codePointBefore(index))) return true
            index = name.indexOf(query, index + 1, ignoreCase = true)
        }
        return false
    }

    private fun isWordContinuation(codePoint: Int): Boolean = Character.isLetterOrDigit(codePoint) ||
        when (Character.getType(codePoint)) {
            Character.NON_SPACING_MARK.toInt(),
            Character.COMBINING_SPACING_MARK.toInt(),
            Character.ENCLOSING_MARK.toInt() -> true

            else -> false
        }

    private const val EXACT = 0
    private const val WORD_START = 1
    private const val CONTAINS = 2
    private const val NO_MATCH = 3
    private const val KEYWORD_LIST_PENALTY = 10
}
