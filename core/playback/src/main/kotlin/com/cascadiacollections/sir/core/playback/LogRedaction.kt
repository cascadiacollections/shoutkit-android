package com.cascadiacollections.sir.core.playback

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * Stream and playlist URLs as they may appear in a log line: scheme, host and port only.
 *
 * Station and playlist URLs can carry credentials in their path or query (`?token=`, a
 * listener id, a signed CDN path), and Logcat is readable by bug reports and by anything
 * that collects them. The browser extension and iOS log host and port alone; so does this.
 */
object LogRedaction {

    /** What a log line shows for [url]: `scheme://host:port`, or a placeholder when it isn't one. */
    fun url(url: String): String {
        val parsed = url.trim().toHttpUrlOrNull() ?: return UNPARSEABLE
        val host = if (':' in parsed.host) "[${parsed.host}]" else parsed.host
        return "${parsed.scheme}://$host:${parsed.port}"
    }

    /** [text] with every http(s) URL in it reduced as [url] does; for lines logged by a library. */
    fun urlsIn(text: String): String = URL_PATTERN.replace(text) { url(it.value) }

    private const val UNPARSEABLE = "<url>"

    // Up to the next whitespace, quote or angle bracket: how URLs end in OkHttp's log lines.
    private val URL_PATTERN = Regex("""(?i)\bhttps?://[^\s"'<>]+""")
}
