package com.cascadiacollections.sir.core.playback

import okhttp3.Interceptor
import okhttp3.Response

/**
 * The `icy-metaint` response header: how many audio bytes come between two ICY metadata
 * blocks. Media3 reads it with `Integer.parseInt`, which also takes `+16` and digits from
 * other scripts (`١٦`), so a malformed header would have the player cut "metadata" out of
 * the audio at the wrong places. The browser extension and iOS accept 1 to 15 plain ASCII
 * digits and nothing else (no sign, hex, exponent or decimal point); this is the same rule.
 */
object IcyMetaInt {

    /** The header's name, as Icecast and Shoutcast send it. */
    const val HEADER: String = "icy-metaint"

    private const val MAX_DIGITS = 15

    /** The interval [value] states, or null unless it is 1 to 15 ASCII digits naming a positive [Int]. */
    fun parse(value: String): Int? {
        if (value.length !in 1..MAX_DIGITS || !value.all { it in '0'..'9' }) return null
        return value.toLongOrNull()?.takeIf { it in 1L..Int.MAX_VALUE.toLong() }?.toInt()
    }

    /**
     * A network interceptor that drops an `icy-metaint` header [parse] refuses (or several that
     * disagree), so the player treats the stream as having no interleaved metadata rather than
     * misreading it.
     */
    object HeaderFilter : Interceptor {
        override fun intercept(chain: Interceptor.Chain): Response {
            val response = chain.proceed(chain.request())
            val values = response.headers(HEADER)
            if (values.isEmpty()) return response
            val intervals = values.map(::parse)
            val valid = intervals.all { it != null } && intervals.distinct().size == 1
            return if (valid) response else response.newBuilder().removeHeader(HEADER).build()
        }
    }
}
