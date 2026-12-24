package com.cascadiacollections.sir.ui

import com.cascadiacollections.sir.core.model.Station

/** With fewer stations of their own than this, the listen tab adds popular ones. */
internal const val LISTEN_SUGGESTIONS_BELOW = 4

/** How many popular stations the listen tab offers. */
internal const val LISTEN_SUGGESTIONS = 6

/**
 * Whether the listen tab offers popular stations to a listener with [own] stations (`null`
 * while those are still being read): only while they have few of their own, so a listener
 * with a handful asks the directory for nothing here.
 */
internal fun wantsListenSuggestions(own: List<Station>?): Boolean = own != null && own.size < LISTEN_SUGGESTIONS_BELOW

/**
 * Keeps the listen tab's popular stations still for one visit of the screen.
 *
 * Playing a suggestion makes it one of the listener's own stations, which would take it out
 * of the suggestions, slide the others into its place and, at the fourth station, remove them
 * all, under a finger that is still trying them. So the first stations offered are the ones
 * shown until the screen is opened again: at most [count] of them, none the listener had
 * when they arrived, none twice.
 */
internal class HeldSuggestions(private val count: Int = LISTEN_SUGGESTIONS) {
    private var held: List<Station> = emptyList()

    /** The suggestions to show, given the listener's [own] stations and what is [offered] now. */
    fun hold(own: List<Station>, offered: List<Station>): List<Station> {
        if (held.isEmpty() && offered.isNotEmpty()) {
            val mine = own.mapTo(HashSet()) { it.id }
            held = offered.asSequence()
                .filterNot { it.id in mine }
                .distinctBy { it.id }
                .take(count)
                .toList()
        }
        return held
    }
}
