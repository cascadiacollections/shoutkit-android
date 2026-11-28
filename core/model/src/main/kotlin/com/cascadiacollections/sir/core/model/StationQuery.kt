package com.cascadiacollections.sir.core.model

/**
 * A normalized directory query.
 *
 * Kept in `:core:model` so the directory, UI and persistence layers agree on how a
 * user's raw text input maps onto a request without each re-implementing trimming
 * and limit clamping.
 */
data class StationQuery(val text: String, val limit: Int = DEFAULT_LIMIT) {
    /** Trimmed search text forwarded to the directory. */
    val normalizedText: String = text.trim()

    /** Whether [normalizedText] contains no non-whitespace characters. */
    val isBlank: Boolean get() = normalizedText.isEmpty()

    /** Requested [limit] clamped to the directory bounds `[1, MAX_LIMIT]`. */
    val effectiveLimit: Int = limit.coerceIn(1, MAX_LIMIT)

    companion object {
        /** Default maximum number of stations requested per query. */
        const val DEFAULT_LIMIT = 40

        /** Upper bound on stations requested in a single directory query. */
        const val MAX_LIMIT = 100
    }
}
