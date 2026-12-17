package com.cascadiacollections.sir.core.playback

import java.util.Locale
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * The one rule for a station's stream address, wherever it comes from: the "Add station" and
 * "Edit station" fields, the custom stream setting, an imported M3U or PLS file, a favourites
 * backup, and a playlist entry ([StreamPlaylists.entryUrl]). Before this each of them had its
 * own check (`java.net.URI`, a `startsWith("http://")`, OkHttp's parse), and an address one
 * of them took another refused: the differential `StationUrlRulesFuzzTest` found a backup
 * keeping `http://%41.example/` that the add-station field refused, a PLS import keeping any
 * scheme at all, and a playlist entry `http:///stream` played as the host `stream`.
 *
 * The choices are ShoutKit iOS's (shoutkit#331) so the three clients agree; see DECISIONS.md:
 *
 * - http or https, with `//` and an authority written out (`http:ice.example` has none);
 * - no white space, control or invisible format character anywhere (U+FEFF, U+200B), and no
 *   backslash, which OkHttp and browsers read as `/` and other parsers do not;
 * - no percent escape in the host as written (`%41.example`, `İ%6B`): OkHttp and browsers
 *   decode one into another host. iOS keeps one in an IPv6 zone (`[fe80::1%25en0]`); OkHttp
 *   cannot connect to a zone at all, so here that is refused too;
 * - a host OkHttp reads, whose printed form it reads again as the same host
 *   (shoutkit-android#391), and every punycode label of which decodes to that same label
 *   (`xn--a.example` is refused; `xn--bcher-kva.example` is `bücher.example` and is kept).
 *
 * Credentials are allowed here: a station added by URL may carry a login, and its own backup
 * must restore it. A playlist entry may not carry one ([isPlayableStreamUrl]).
 */
object StationUrls {

    private val AUTHORITY_START = Regex("""^([A-Za-z][A-Za-z0-9+.-]*)://([^/?#]*)""")
    private val WEB_SCHEMES = setOf("http", "https")

    /** Whether [text], exactly as given (callers trim it), is a station stream address. */
    fun isStationUrl(text: String): Boolean = parse(text, WEB_SCHEMES) != null

    /** [isStationUrl], and with https only: artwork, which is never fetched in clear text. */
    fun isHttpsUrl(text: String): Boolean = parse(text, setOf("https")) != null

    /**
     * Whether [text] may be handed to the player from a playlist: a station address
     * ([isStationUrl]) with no credentials. They are read percent-encoded, as written: decoded,
     * a user or password that is not UTF-8 once decoded could read as something else
     * (shoutkit#331 found iOS reading `http://:%90:@i` as having none).
     */
    fun isPlayableStreamUrl(text: String): Boolean =
        parse(text, WEB_SCHEMES)?.let { it.encodedUsername.isEmpty() && it.encodedPassword.isEmpty() } == true

    /**
     * The host of station address [text] as it was written, for a name to fall back on, or
     * null when [text] is not one. An internationalized host stays readable (`bücher.example`,
     * where OkHttp would print `xn--bcher-kva.example`).
     */
    fun writtenHost(text: String): String? {
        if (!isStationUrl(text)) return null
        return AUTHORITY_START.find(text)?.groupValues?.get(2)?.let(::hostOf)
    }

    private fun parse(text: String, schemes: Set<String>): HttpUrl? {
        val (scheme, authority) = AUTHORITY_START.find(text)?.destructured ?: return null
        val host = hostOf(authority)
        // The labels as written are asked too: OkHttp turns `radio.xn--` into `radio.`.
        val labels = host.lowercase(Locale.ROOT).split('.')
        val usable = scheme.lowercase(Locale.ROOT) in schemes &&
            host.isNotEmpty() && '%' !in host &&
            text.none(::isUnsafe) && labels.all(::isDecodableLabel)
        val url = text.takeIf { usable }?.toHttpUrlOrNull()
        val readsBack = url != null && url.toString().toHttpUrlOrNull()?.host == url.host
        return url.takeIf { readsBack && url.host.isNotEmpty() && url.host.split('.').all(::isDecodableLabel) }
    }

    /** The host part of an authority as written: after the last `@`, without the port. */
    private fun hostOf(authority: String): String {
        val hostAndPort = authority.substringAfterLast('@')
        return if (hostAndPort.startsWith('[')) {
            hostAndPort.substringBefore(']') + if (']' in hostAndPort) "]" else ""
        } else {
            hostAndPort.substringBefore(':')
        }
    }

    private fun isUnsafe(char: Char): Boolean = char == '\\' ||
        char.isWhitespace() ||
        Character.isSpaceChar(char) ||
        char.isISOControl() ||
        Character.getType(char) == Character.FORMAT.toInt()

    /**
     * Whether a lower-case host label is plain ASCII, or punycode that decodes to
     * text OkHttp writes back as the same label. OkHttp takes a punycode label as written, so
     * `xn--a` (U+0080 once decoded) passed it, while iOS's `URLComponents` and browsers
     * refuse it.
     */
    private fun isDecodableLabel(label: String): Boolean {
        if (!label.startsWith(ACE_PREFIX)) return true
        val decoded = Punycode.decode(label.substring(ACE_PREFIX.length))
        val nonAscii = decoded != null && decoded.any { it.code >= ASCII_LIMIT }
        return nonAscii && "http://$decoded/".toHttpUrlOrNull()?.host == label
    }

    private const val ACE_PREFIX = "xn--"
    private const val ASCII_LIMIT = 0x80
}

/** RFC 3492 punycode decoding, for [StationUrls]; OkHttp's own decoder is internal. */
internal object Punycode {
    private const val BASE = 36
    private const val TMIN = 1
    private const val TMAX = 26
    private const val SKEW = 38
    private const val DAMP = 700
    private const val INITIAL_BIAS = 72
    private const val INITIAL_N = 0x80
    private const val MAX_CODE_POINT = 0x10FFFF
    private const val LETTER_DIGITS = 26

    /** The Unicode text [input] (a label without `xn--`) encodes, or null when it is not punycode. */
    @Suppress("ReturnCount", "CyclomaticComplexMethod", "CognitiveComplexMethod", "NestedBlockDepth")
    fun decode(input: String): String? {
        val delimiter = input.lastIndexOf('-')
        val output = mutableListOf<Int>()
        if (delimiter > 0) {
            for (char in input.substring(0, delimiter)) {
                if (char.code >= INITIAL_N) return null
                output += char.code
            }
        }
        var n = INITIAL_N
        var bias = INITIAL_BIAS
        var i = 0L
        var position = if (delimiter > 0) delimiter + 1 else 0
        while (position < input.length) {
            val oldI = i
            var w = 1L
            var k = BASE
            while (true) {
                if (position >= input.length) return null
                val digit = digitOf(input[position++]) ?: return null
                i += digit * w
                if (i > Int.MAX_VALUE) return null
                val t = (k - bias).coerceIn(TMIN, TMAX)
                if (digit < t) break
                w *= BASE - t
                if (w > Int.MAX_VALUE) return null
                k += BASE
            }
            val length = output.size + 1
            bias = adapt((i - oldI).toInt(), length, oldI == 0L)
            val next = n + i / length
            if (next > MAX_CODE_POINT) return null
            n = next.toInt()
            i %= length
            output.add(i.toInt(), n)
            i++
        }
        return buildString { output.forEach(::appendCodePoint) }
    }

    private fun digitOf(char: Char): Int? = when (char) {
        in 'a'..'z' -> char - 'a'
        in 'A'..'Z' -> char - 'A'
        in '0'..'9' -> char - '0' + LETTER_DIGITS
        else -> null
    }

    private fun adapt(delta: Int, length: Int, first: Boolean): Int {
        var d = if (first) delta / DAMP else delta / 2
        d += d / length
        var k = 0
        while (d > ((BASE - TMIN) * TMAX) / 2) {
            d /= BASE - TMIN
            k += BASE
        }
        return k + (BASE - TMIN + 1) * d / (d + SKEW)
    }
}
