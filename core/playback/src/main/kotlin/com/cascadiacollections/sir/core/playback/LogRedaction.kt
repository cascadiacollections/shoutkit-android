package com.cascadiacollections.sir.core.playback

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.Response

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

    /**
     * Drops a request's fragment before anything after it (the debug HTTP logger) sees it.
     * [urlsIn] finds where a URL ends by white space, and OkHttp writes a fragment's spaces as
     * they are, so the rest of a fragment such as `#a b?token=SECRET` stayed in the line (found
     * by StationUrlRulesFuzzTest). A fragment is never sent to the server, so this changes
     * nothing on the wire.
     */
    object DropFragment : Interceptor {
        override fun intercept(chain: Interceptor.Chain): Response {
            val request = chain.request()
            if (request.url.fragment == null) return chain.proceed(request)
            return chain.proceed(request.newBuilder().url(request.url.newBuilder().fragment(null).build()).build())
        }
    }

    private const val UNPARSEABLE = "<url>"

    // Up to the next white space, which is how URLs end in OkHttp's log lines. Not at a quote
    // or angle bracket as well: OkHttp writes `'` into a path and `"` into a host unescaped, so
    // `http://ice.example/a'SECRET` left `'SECRET` in the line and `http://"x/SECRET` matched
    // nothing (found by StationUrlRulesFuzzTest). A token that runs on past the URL is reduced
    // whole, which only ever drops more. No `\b` before the scheme either: `_http://` matched
    // nothing.
    private val URL_PATTERN = Regex("""(?i)https?://\S+""")
}
