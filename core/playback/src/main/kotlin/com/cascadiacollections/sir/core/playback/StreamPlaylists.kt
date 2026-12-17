package com.cascadiacollections.sir.core.playback

import java.util.Locale
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** The playlist formats a station URL can point at instead of a stream. */
enum class PlaylistFormat {
    /** `[playlist]` with `FileN=` keys (Shoutcast, Icecast, SomaFM). */
    PLS,

    /** A plain list of URLs, extended (`#EXTM3U`/`#EXTINF`) or not. Never HLS; see [PlaylistParsers.isHls]. */
    M3U,

    /** XML Shareable Playlist Format: each track's `<location>` (Icecast's `.xspf` mount listing). */
    XSPF,

    /** Windows Media metafile (`.asx`, `.wax`, `.wvx`): `<ref href>` and `<entryref href>`. */
    ASX
}

/** A playlist body reduced to what may be played. */
data class PlaylistEntries(
    /** The body is an HLS playlist: its URL is a stream for the HLS source, not a list. */
    val isHls: Boolean,
    /** Absolute http(s) URLs without credentials, in playlist order, deduplicated. */
    val urls: List<String>
)

/**
 * Decides what in a station playlist may be played. Ported from the browser extension's
 * `playlist.ts` (shoutkit-browser-extension#287) so both clients accept and refuse the same
 * entries; the body formats themselves are [PlaylistParsers].
 *
 * Every body is treated as hostile. The format is read from the body, not the name, because
 * servers mislabel playlists (a bare URL list at `listen.pls`). Every entry must be an http(s)
 * URL with a host and no credentials; relative entries resolve against the playlist's own
 * URL, but only when they look like a path.
 */
object StreamPlaylists {

    /** Largest playlist body read. Real ones are a few hundred bytes. */
    const val MAX_BYTES: Int = 64 * 1024

    /** Entries kept from one body; the rest are never looked at. */
    const val MAX_PARSED_ENTRIES: Int = 100

    /** Longest entry, before and after resolving, that is accepted. */
    const val MAX_ENTRY_LENGTH: Int = 2000

    private val extensions: Map<String, PlaylistFormat> = mapOf(
        "pls" to PlaylistFormat.PLS,
        "m3u" to PlaylistFormat.M3U,
        "xspf" to PlaylistFormat.XSPF,
        "asx" to PlaylistFormat.ASX,
        "wax" to PlaylistFormat.ASX,
        "wvx" to PlaylistFormat.ASX
    )

    private val contentTypes: Map<String, PlaylistFormat> = mapOf(
        "audio/x-scpls" to PlaylistFormat.PLS,
        "audio/scpls" to PlaylistFormat.PLS,
        "application/pls+xml" to PlaylistFormat.PLS,
        "audio/x-mpegurl" to PlaylistFormat.M3U,
        "audio/mpegurl" to PlaylistFormat.M3U,
        "application/x-mpegurl" to PlaylistFormat.M3U,
        "application/vnd.apple.mpegurl" to PlaylistFormat.M3U,
        "application/xspf+xml" to PlaylistFormat.XSPF,
        "video/x-ms-asf" to PlaylistFormat.ASX,
        "video/x-ms-asx" to PlaylistFormat.ASX,
        "audio/x-ms-asx" to PlaylistFormat.ASX,
        "audio/x-ms-wax" to PlaylistFormat.ASX,
        "video/x-ms-wvx" to PlaylistFormat.ASX
    )

    private val scheme = Regex("""^[a-z][a-z0-9+.-]*:""", RegexOption.IGNORE_CASE)

    // JavaScript's \s, which also covers Unicode spaces and the byte order mark; Java's is ASCII.
    private val unsafeEntryChar =
        Regex("""[\s\u0085\u00A0\u1680\u2000-\u200A\u2028\u2029\u202F\u205F\u3000\uFEFF<>"'`\\]""")
    private val pathStart = Regex("""^(?:/|\.{1,2}/|[A-Za-z0-9_~-])""")
    private val keyValue = Regex("""^[^/?#]*=""")

    /** The playlist format [url]'s file extension names, ignoring query, fragment and case. */
    fun formatFromUrl(url: String): PlaylistFormat? {
        val trimmed = url.trim()
        val path = trimmed.toHttpUrlOrNull()?.encodedPath ?: trimmed.substringBefore('#').substringBefore('?')
        return formatFromPath(path)
    }

    /** The playlist format the last segment of URL [path] names by its extension, if any. */
    fun formatFromPath(path: String): PlaylistFormat? {
        val name = path.substringAfterLast('/')
        val dot = name.lastIndexOf('.')
        return if (dot == -1) null else extensions[name.substring(dot + 1).lowercase(Locale.ROOT)]
    }

    /** The playlist format a Content-Type header names, ignoring parameters and case. */
    fun formatFromContentType(contentType: String?): PlaylistFormat? = contentTypes[mediaTypeOf(contentType)]

    /**
     * Audio or video that is not a playlist type: the server is sending the stream itself, so
     * there is nothing to read. `application/ogg` counts, as Icecast serves Ogg under it.
     */
    fun isMediaContentType(contentType: String?): Boolean {
        val type = mediaTypeOf(contentType) ?: return false
        val media = type.startsWith("audio/") || type.startsWith("video/") || type == "application/ogg"
        return media && type !in contentTypes
    }

    /** `text/html`: a login or error page where the playlist should have been. */
    fun isHtmlContentType(contentType: String?): Boolean = mediaTypeOf(contentType) == "text/html"

    /**
     * One entry as an absolute stream URL, or null. Relative entries resolve against [base],
     * the playlist's own URL after redirects, but only when they look like a path: an HTML
     * error page or a stray `key=value` line read as M3U would otherwise become a URL on the
     * playlist's host (`&xxe;`, `File1=http://…`, `Title=…`).
     *
     * The result must also parse again: OkHttp accepts some non-ASCII hosts whose punycode
     * form it then refuses (`bbc\uFFFDediaom_frouf` becomes `xn--bbciaom_frouf-kr66a`), so
     * without the second parse such an entry reached the player as a URL nothing can open.
     * An absolute entry is held to the station address rule as written too ([StationUrls]):
     * OkHttp reads `http:///stream` as the host `stream` and decodes `%41` in a host, and the
     * add-station field and a backup refuse both.
     */
    fun entryUrl(raw: String, base: String): String? {
        val value = raw.trim()
        val url = when {
            value.isEmpty() || value.length > MAX_ENTRY_LENGTH || unsafeEntryChar.containsMatchIn(value) -> null
            scheme.containsMatchIn(value) -> value.takeIf(StationUrls::isPlayableStreamUrl)?.toHttpUrlOrNull()
            looksLikePath(value) -> base.toHttpUrlOrNull()?.resolve(value)
            else -> null
        }
        return url?.toString()?.takeIf { it.length <= MAX_ENTRY_LENGTH && isPlayableStreamUrl(it) }
    }

    /**
     * Whether [url] may be handed to the player: an http(s) station address with no
     * credentials ([StationUrls.isPlayableStreamUrl]).
     */
    fun isPlayableStreamUrl(url: String): Boolean = StationUrls.isPlayableStreamUrl(url.trim())

    /** Parses [text] and keeps only entries that may be played, resolved against [base]. */
    fun entries(text: String, base: String): PlaylistEntries {
        val format = PlaylistParsers.sniffFormat(text)
        if (format == PlaylistFormat.M3U && PlaylistParsers.isHls(text)) {
            return PlaylistEntries(isHls = true, urls = emptyList())
        }
        val urls = LinkedHashSet<String>()
        for (raw in PlaylistParsers.parse(text, format)) {
            if (urls.size >= MAX_PARSED_ENTRIES) break
            entryUrl(raw, base)?.let(urls::add)
        }
        return PlaylistEntries(isHls = false, urls = urls.toList())
    }

    /** [url] without its fragment, so `list.pls` and `list.pls#again` are the same playlist. */
    internal fun keyOf(url: String): String =
        url.toHttpUrlOrNull()?.newBuilder()?.fragment(null)?.build()?.toString() ?: url

    private fun looksLikePath(value: String): Boolean =
        pathStart.containsMatchIn(value) && "://" !in value && !keyValue.containsMatchIn(value)

    private fun mediaTypeOf(contentType: String?): String? =
        contentType?.substringBefore(';')?.trim()?.lowercase(Locale.ROOT)?.ifEmpty { null }
}
