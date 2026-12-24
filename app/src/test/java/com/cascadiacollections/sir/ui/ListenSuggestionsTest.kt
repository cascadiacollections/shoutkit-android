package com.cascadiacollections.sir.ui

import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.isEmpty
import assertk.assertions.isFalse
import assertk.assertions.isTrue
import com.cascadiacollections.sir.core.model.Station
import org.junit.Test

class ListenSuggestionsTest {

    private fun station(id: String) = Station(id = id, name = id, url = "https://$id")
    private fun stations(vararg ids: String) = ids.map(::station)

    @Test
    fun `suggestions are for a listener with fewer than four stations, once those are known`() {
        assertThat(wantsListenSuggestions(null)).isFalse()
        assertThat(wantsListenSuggestions(emptyList())).isTrue()
        assertThat(wantsListenSuggestions(stations("a", "b", "c"))).isTrue()
        assertThat(wantsListenSuggestions(stations("a", "b", "c", "d"))).isFalse()
    }

    @Test
    fun `at most six are offered, none the listener has, none twice`() {
        val held = HeldSuggestions()
        val offered = stations("a", "p1", "p2", "p2", "p3", "p4", "p5", "p6", "p7")

        assertThat(held.hold(stations("a"), offered).map { it.id })
            .containsExactly("p1", "p2", "p3", "p4", "p5", "p6")
    }

    @Test
    fun `a suggestion that was played stays where it is`() {
        val held = HeldSuggestions()
        val offered = stations("p1", "p2", "p3")
        held.hold(stations("a"), offered)

        // "p1" was played, so it is now one of the listener's own.
        assertThat(held.hold(stations("a", "p1"), offered).map { it.id }).containsExactly("p1", "p2", "p3")
    }

    @Test
    fun `they stay when the listener reaches four stations and no more are offered`() {
        val held = HeldSuggestions()
        held.hold(stations("a", "b", "c"), stations("p1", "p2"))

        assertThat(held.hold(stations("a", "b", "c", "p1"), emptyList()).map { it.id }).containsExactly("p1", "p2")
    }

    @Test
    fun `a later list does not replace the one on screen`() {
        val held = HeldSuggestions()
        held.hold(emptyList(), stations("p1", "p2"))

        assertThat(held.hold(emptyList(), stations("p9", "p1")).map { it.id }).containsExactly("p1", "p2")
    }

    @Test
    fun `nothing is shown until something is offered`() {
        val held = HeldSuggestions()

        assertThat(held.hold(stations("a"), emptyList())).isEmpty()
        assertThat(held.hold(stations("a"), stations("p1")).map { it.id }).containsExactly("p1")
    }
}
