package com.cascadiacollections.sir.ui

/**
 * Keeps a list still under the listener's finger.
 *
 * "Your stations" follows what was played last, so playing a station moves it to the front.
 * If the screen followed along, the tile just tapped would jump away and a second tap would
 * land on a different station. [settle] keeps every item that was already on screen in the
 * place it had, leaves out the ones that are gone, and adds new ones after them. An item that
 * comes back (a "hide" that was undone) returns to the place it had. A fresh holder (the
 * screen is opened again) takes the list's real order.
 */
internal class SettledOrder<K> {
    /** Every key shown since the holder was made, in the order shown, those now absent included. */
    private var order: List<K> = emptyList()

    /** [items] in the order they were last shown, with newcomers at the end, in their own order. */
    fun <T> settle(items: List<T>, key: (T) -> K): List<T> {
        val settled = settledOrder(order, items, key)
        val known = order.toHashSet()
        order = order + settled.map(key).filterNot { it in known }
        return settled
    }
}

/** The rule behind [SettledOrder], as a function of the previous order's keys. */
internal fun <T, K> settledOrder(previous: List<K>, items: List<T>, key: (T) -> K): List<T> {
    if (previous.isEmpty()) return items
    val byKey = LinkedHashMap<K, T>(items.size)
    items.forEach { byKey.putIfAbsent(key(it), it) }
    val kept = previous.mapNotNull { byKey.remove(it) }
    return kept + byKey.values
}
