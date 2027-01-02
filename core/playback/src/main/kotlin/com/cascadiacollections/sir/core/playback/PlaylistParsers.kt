package com.cascadiacollections.sir.core.playback

import java.util.Locale

/**
 * The four playlist body formats, read with bounded, linear scans. Ported from the browser
 * extension's `playlist.ts` (shoutkit-browser-extension#287).
 *
 * XML is not handed to an XML parser: no DTD is processed, only the five predefined entities
 * and numeric references are decoded, and comments are skipped, so an XXE or billion-laughs
 * body is just text. Each parser returns raw entries; [StreamPlaylists.entries] decides which
 * of them may be played.
 */
object PlaylistParsers {

    private val hlsTag = Regex("""^[ \t]*#EXT-X-""", setOf(RegexOption.MULTILINE, RegexOption.IGNORE_CASE))
    private val plsEntry =
        Regex("""^\s*file(\d{1,9})\s*=(.*)$""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val lineBreak = Regex("\r\n|\r|\n")
    private val xmlReference = Regex("""&(#x[0-9a-f]{1,6}|#[0-9]{1,7}|[a-z]{2,4});""", RegexOption.IGNORE_CASE)
    private val cdata = Regex("""^<!\[CDATA\[([\s\S]*)]]>$""")
    private val trackListOpen = Regex("""<trackList(?:\s[^>]{0,200}|/)?>""", RegexOption.IGNORE_CASE)
    private val trackListClose = Regex("""</trackList\s*>""", RegexOption.IGNORE_CASE)
    private val locationOpen = Regex("""<location(?:\s[^>]{0,200})?>""", RegexOption.IGNORE_CASE)
    private val locationClose = Regex("""</location\s*>""", RegexOption.IGNORE_CASE)
    private val asxTagStart = Regex("""<(?:ref|entryref)\s""", RegexOption.IGNORE_CASE)
    private val hrefAttribute =
        Regex("""(?:^|\s)href\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s"'>]+))""", RegexOption.IGNORE_CASE)
    private val sniffExtM3u = Regex("""^#EXTM3U""", RegexOption.IGNORE_CASE)
    private val sniffAsx = Regex("""<asx[\s>]""", RegexOption.IGNORE_CASE)
    private val sniffXspf = Regex("""<playlist[\s>]""", RegexOption.IGNORE_CASE)
    private val sniffPlsKey =
        Regex("""^[ \t]*file\d{1,9}[ \t]*=""", setOf(RegexOption.MULTILINE, RegexOption.IGNORE_CASE))
    private val sniffAsxRef = Regex("""<(?:ref|entryref)\s""", RegexOption.IGNORE_CASE)
    private val sniffLocation = Regex("""<location[\s>]""", RegexOption.IGNORE_CASE)

    private val namedEntities = mapOf("amp" to "&", "lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'")

    /** Real HLS, master or media playlist: any line starting with an `#EXT-X-` tag. */
    fun isHls(text: String): Boolean = hlsTag.containsMatchIn(text.removePrefix(BOM))

    /** `FileN=` values from `[playlist]` (or a headerless file), ordered by N and then by line. */
    fun parsePls(text: String): List<String> = plsEntryLines(text).withIndex().mapNotNull { (line, raw) ->
        val match = plsEntry.matchEntire(raw) ?: return@mapNotNull null
        val url = match.groupValues[2].trim()
        if (url.isEmpty()) null else Triple(match.groupValues[1].toLong(), line, url)
    }.sortedWith(compareBy({ it.first }, { it.second })).map { it.third }.toList()

    private fun plsEntryLines(text: String): Sequence<String> {
        val lines = lines(text).asSequence()
        if (lines.none(::isPlsSection)) return lines
        return lines.dropWhile { !isPlsHeader(it) }
            .drop(1)
            .takeWhile { !isPlsSection(it) }
    }

    private fun isPlsHeader(line: String): Boolean = line.trim().equals("[playlist]", ignoreCase = true)

    private fun isPlsSection(raw: String): Boolean {
        val line = raw.trim()
        return line.startsWith('[') && line.endsWith(']')
    }

    /** Plain and extended M3U: every line that is not blank or a `#` comment. */
    fun parseM3u(text: String): List<String> = lines(text).map { it.trim() }.filter {
        it.isNotEmpty() && !it.startsWith("#")
    }

    /** Each track's `<location>`, not the playlist's own (which says where the list lives). */
    fun parseXspf(text: String): List<String> {
        val body = stripXmlComments(text)
        val tracks = extractTrackList(body) ?: return emptyList()
        val urls = mutableListOf<String>()
        var open = locationOpen.find(tracks)
        while (open != null) {
            if (open.value.endsWith("/>")) {
                open = locationOpen.find(tracks, open.range.last + 1)
            } else {
                // An unclosed <location> ends the list.
                val close = locationClose.find(tracks, open.range.last + 1) ?: break
                val url = unwrapCdata(tracks.substring(open.range.last + 1, close.range.first))
                if (url.isNotEmpty()) urls += url
                open = locationOpen.find(tracks, close.range.last + 1)
            }
        }
        return urls
    }

    private fun extractTrackList(body: String): String? {
        val open = trackListOpen.find(body)
        return when {
            open == null -> body

            open.value.endsWith("/>") -> null

            else -> {
                val contentStart = open.range.last + 1
                val close = trackListClose.find(body, contentStart)
                if (close != null) body.substring(contentStart, close.range.first) else body.substring(contentStart)
            }
        }
    }

    /**
     * `<ref href>` and `<entryref href>` in document order; ASX names are not case-sensitive.
     *
     * The extension's `<(?:ref|entryref)\s([^>]{0,2000})>` would rescan up to 2000 characters
     * from every `<ref ` in a body of nothing but `<ref ` (a second on a CI runner). Here each
     * tag start is found once and the next `>` is found once and reused, so the scan is linear,
     * with the same matches: a tag ends at the first `>`, at most 2000 characters on, and a tag
     * start inside a matched tag is skipped.
     */
    fun parseAsx(text: String): List<String> {
        val body = stripXmlComments(text)
        val urls = mutableListOf<String>()
        var nextClose = -1
        var consumed = 0
        for (start in asxTagStart.findAll(body)) {
            val attributes = start.range.last + 1
            if (nextClose < attributes) nextClose = body.indexOf('>', attributes).takeIf { it != -1 } ?: body.length
            val closed = nextClose < body.length && nextClose - attributes <= MAX_ASX_ATTRIBUTES
            if (closed && start.range.first >= consumed) {
                consumed = nextClose + 1
                hrefOf(body.substring(attributes, nextClose))?.let(urls::add)
            }
        }
        return urls
    }

    /**
     * XML's five predefined entities and numeric references. Anything else, including entities
     * a DOCTYPE declares, is left as text: nothing is ever loaded or expanded.
     */
    fun decodeXmlText(text: String): String = xmlReference.replace(text) { match ->
        val name = match.groupValues[1]
        val decoded = if (name.startsWith("#")) numericReference(name) else namedEntities[name.lowercase(Locale.ROOT)]
        decoded ?: match.value
    }

    /** The format [text] is written in, read from the body alone; M3U when nothing else fits. */
    fun sniffFormat(text: String): PlaylistFormat {
        // Unlike the extension, a BOM is dropped before the whole-body checks too, so a
        // `File1=` on the first line of a BOM-prefixed body still reads as PLS.
        val body = text.removePrefix(BOM)
        val head = body.take(SNIFF_CHARS).trimStart()
        val firstPlsLine = body.lineSequence().firstOrNull { it.isNotBlank() && !it.trimStart().startsWith(';') }
        return when {
            firstPlsLine != null && isPlsHeader(firstPlsLine) -> PlaylistFormat.PLS
            sniffExtM3u.containsMatchIn(head) -> PlaylistFormat.M3U
            sniffAsx.containsMatchIn(head) -> PlaylistFormat.ASX
            sniffXspf.containsMatchIn(head) -> PlaylistFormat.XSPF
            sniffPlsKey.containsMatchIn(body) -> PlaylistFormat.PLS
            sniffAsxRef.containsMatchIn(body) -> PlaylistFormat.ASX
            sniffLocation.containsMatchIn(body) -> PlaylistFormat.XSPF
            else -> PlaylistFormat.M3U
        }
    }

    /** The raw entries of [text] read as [format], before any URL rule is applied. */
    fun parse(text: String, format: PlaylistFormat): List<String> = when (format) {
        PlaylistFormat.PLS -> parsePls(text)
        PlaylistFormat.M3U -> parseM3u(text)
        PlaylistFormat.XSPF -> parseXspf(text)
        PlaylistFormat.ASX -> parseAsx(text)
    }

    private fun numericReference(name: String): String? {
        val hex = name.startsWith("#x", ignoreCase = true)
        val code = name.substring(if (hex) 2 else 1).toIntOrNull(if (hex) 16 else 10) ?: return null
        val valid = code in 1..Character.MAX_CODE_POINT && code !in SURROGATES
        return if (valid) String(Character.toChars(code)) else null
    }

    private fun hrefOf(attributes: String): String? {
        val href = hrefAttribute.find(attributes) ?: return null
        val raw = href.groups[1]?.value ?: href.groups[2]?.value ?: href.groups[3]?.value.orEmpty()
        return decodeXmlText(raw).trim().ifEmpty { null }
    }

    private fun lines(text: String): List<String> = text.removePrefix(BOM).split(lineBreak)

    /** Drops `<!-- … -->` so a commented-out entry is not played. Linear; an unclosed one ends the text. */
    private fun stripXmlComments(text: String): String {
        val input = text.removePrefix(BOM)
        val out = StringBuilder(input.length)
        var cursor = 0
        while (cursor < input.length) {
            val open = input.indexOf(COMMENT_OPEN, cursor).takeIf { it != -1 } ?: input.length
            out.append(input, cursor, open)
            val close = if (open == input.length) -1 else input.indexOf(COMMENT_CLOSE, open + COMMENT_OPEN.length)
            cursor = if (close == -1) input.length else close + COMMENT_CLOSE.length
        }
        return out.toString()
    }

    private fun unwrapCdata(text: String): String {
        val trimmed = text.trim()
        return cdata.matchEntire(trimmed)?.groupValues?.get(1)?.trim() ?: decodeXmlText(trimmed)
    }

    private const val BOM = "\uFEFF"
    private const val SNIFF_CHARS = 1024
    private const val MAX_ASX_ATTRIBUTES = 2000
    private const val COMMENT_OPEN = "<!--"
    private const val COMMENT_CLOSE = "-->"
    private val SURROGATES = 0xD800..0xDFFF
}
