package com.cascadiacollections.sir

import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.isEmpty
import com.cascadiacollections.sir.core.model.Station
import org.junit.Test

/** The Android TV Recent shelf follows the phone's Recently Played shelf. */
class TvRecentShelfTest {

    private fun station(id: String) = Station(id = id, name = "Station $id", url = "https://example.com/$id")

    @Test
    fun `a station hidden on the phone is not on the TV Recent shelf`() {
        val recents = listOf(station("a"), station("b"), station("c"))

        assertThat(TvActivity.recentShelf(recents, hiddenIds = setOf("b")).map { it.id })
            .containsExactly("a", "c")
    }

    @Test
    fun `the shelf holds the ten most recent stations`() {
        val recents = (1..12).map { station("s$it") }

        assertThat(TvActivity.recentShelf(recents, hiddenIds = emptySet()).map { it.id })
            .containsExactly(*(1..10).map { "s$it" }.toTypedArray())
    }

    @Test
    fun `the shelf stays empty until the hidden stations are known`() {
        assertThat(TvActivity.recentShelf(listOf(station("a")), hiddenIds = null)).isEmpty()
    }
}
