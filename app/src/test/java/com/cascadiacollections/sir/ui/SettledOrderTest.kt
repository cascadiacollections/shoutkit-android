package com.cascadiacollections.sir.ui

import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.isEmpty
import org.junit.Test

class SettledOrderTest {

    @Test
    fun `the first list is shown in its own order`() {
        val order = SettledOrder<String>()

        assertThat(order.settle(listOf("a", "b", "c")) { it }).containsExactly("a", "b", "c")
    }

    @Test
    fun `an item that moves to the front in the data stays where it was on screen`() {
        val order = SettledOrder<String>()
        order.settle(listOf("a", "b", "c")) { it }

        // "c" was played, so the data now lists it first.
        assertThat(order.settle(listOf("c", "a", "b")) { it }).containsExactly("a", "b", "c")
    }

    @Test
    fun `new items follow the ones already shown, in their own order`() {
        val order = SettledOrder<String>()
        order.settle(listOf("a", "b")) { it }

        assertThat(order.settle(listOf("y", "b", "x", "a")) { it }).containsExactly("a", "b", "y", "x")
    }

    @Test
    fun `an item that is gone is left out, and comes back to the place it had`() {
        val order = SettledOrder<String>()
        order.settle(listOf("a", "b", "c")) { it }

        // "b" is hidden, then the hide is undone.
        assertThat(order.settle(listOf("a", "c")) { it }).containsExactly("a", "c")
        assertThat(order.settle(listOf("b", "a", "c")) { it }).containsExactly("a", "b", "c")
    }

    @Test
    fun `an emptied list comes back in the order it had`() {
        val order = SettledOrder<String>()
        order.settle(listOf("a", "b")) { it }

        assertThat(order.settle(emptyList<String>()) { it }).isEmpty()
        assertThat(order.settle(listOf("b", "a", "c")) { it }).containsExactly("a", "b", "c")
    }

    @Test
    fun `items keep their latest value`() {
        val order = SettledOrder<Int>()
        order.settle(listOf(1 to "old", 2 to "two")) { it.first }

        assertThat(order.settle(listOf(2 to "two", 1 to "new")) { it.first })
            .containsExactly(1 to "new", 2 to "two")
    }
}
