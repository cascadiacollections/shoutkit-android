package com.cascadiacollections.sir.core.playback

sealed interface IcyMetadata

enum class AdBreakCue : IcyMetadata { START, END }

/**
 * Track info parsed out of a stream's metadata. Both halves are independently optional:
 * a dialect may carry only a title, and a suppressed block carries neither.
 */
data class IcyTrack(val title: String? = null, val artist: String? = null) : IcyMetadata {
    companion object {
        /** Nothing usable in the block — the caller keeps whatever it already had. */
        val NONE = IcyTrack()
    }
}

/**
 * Parses ICY (SHOUTcast/Icecast) and broadcaster-HLS stream metadata into structured
 * track info.
 *
 * Media3 hands us the raw `StreamTitle` and nothing else: `IcyInfo.populateMediaMetadata`
 * sets `MediaMetadata.title` and never `artist`, so without this the notification's title
 * carries the whole `"Artist - Song"` string and the artist line is never populated at all.
 * Splitting it is deliberately our job — Media3 surfaces the wire value untouched.
 *
 * There is no single spec broadcasters agree on. In the wild:
 * - Classic ICY: `key='value';` pairs, canonically `StreamTitle='Artist - Song';StreamUrl='…';`,
 *   with artist and title bundled into one field.
 * - Comma-separated, double-quoted broadcaster HLS (Z100/iHeartRadio-style):
 *   `title="Boom Boom Pow",artist=Black Eyed Peas`, already split.
 * - Triton Digital cue metadata: comma- *or* space-separated `key="value"` pairs, where
 *   `text` bundles "Artist - Title" — or, between songs, an ad-break marker with no song
 *   in it at all.
 * - **Nested** dialects: iHeart wraps a whole cue block inside the classic ICY field, with
 *   a leading empty-artist separator: `StreamTitle=' - text="Spot Block End" amgTrackId="…"'`.
 *   So every extraction step re-checks its result for another layer of wire format.
 *
 * Rather than whitelisting each dialect's key set, [fields] detects wire format
 * *structurally* — any string that fully tokenizes into two or more `key=value` pairs — so
 * an unfamiliar broadcaster's field names don't leak onto the screen before we know what
 * they mean. Only title-bearing keys are ever surfaced; anything that still looks like
 * `key="value"` soup after unwrapping is suppressed rather than displayed.
 *
 * Ported from ShoutKit's `ICYMetadataParser`, which learned every one of these cases from
 * a live stream. Pure string logic, so it is covered by plain JVM tests.
 */
object IcyMetadataParser {

    /**
     * Keys recognized even as the *only* field in a block. A lone `StreamTitle='…';` is
     * common; a lone `TrackId=123` is not something worth guessing about, so it is absent.
     */
    private val recognizedSingleFieldKeys = setOf(
        "streamtitle",
        "streamurl",
        "title",
        "artist",
        "album",
        "text"
    )

    /** Keys whose value bundles "Artist - Title" together, in priority order. */
    private val combinedTitleKeys = listOf("streamtitle", "text")

    /**
     * Triton Digital ad-break cue markers delivered in the `text` field. They describe the
     * break, not what is playing, and reading one as a song title looks like a glitch.
     */
    private val adCueMarkers = mapOf(
        "spot block start" to AdBreakCue.START,
        "spot block end" to AdBreakCue.END
    )

    /** Observed dialects nest one level; the rest is a backstop against a pathological block. */
    private const val MAX_NESTING_DEPTH = 4

    private const val ARTIST_TITLE_SEPARATOR = " - "

    /**
     * Parses [rawMetadata] from an ICY or broadcaster-HLS stream into an [IcyTrack],
     * returning [IcyTrack.NONE] for ad cues or unparseable wire soup.
     */
    fun parseTrack(rawMetadata: String): IcyTrack =
        parseMetadata(rawMetadata) as? IcyTrack ?: IcyTrack.NONE

    /** Preserves explicit break boundaries while leaving unknown metadata as [IcyTrack.NONE]. */
    fun parseMetadata(rawMetadata: String): IcyMetadata = parse(rawMetadata, depth = 0)

    private fun parse(rawMetadata: String, depth: Int): IcyMetadata {
        if (depth >= MAX_NESTING_DEPTH) return IcyTrack.NONE

        val parsedFields = fields(rawMetadata)
        if (parsedFields != null) return parseFields(parsedFields, depth)

        return if (isBlankCombined(rawMetadata)) {
            IcyTrack.NONE
        } else {
            finalize(splitArtistTitle(rawMetadata), depth)
        }
    }

    private fun parseFields(fields: Map<String, String>, depth: Int): IcyMetadata {
        // A combined field's value may itself be another layer of wire format. Skip blank
        // or separator-only combined values so e.g. `text="" title="Song" artist="Artist"`
        // or `StreamTitle=' - ',title="Song"` falls through to the explicit split fields.
        val combined = combinedTitleKeys.firstNotNullOfOrNull { key ->
            fields[key]?.takeUnless(::isBlankCombined)
        }
        return when {
            combined != null -> parse(combined, depth + 1)

            fields.containsKey("title") || fields.containsKey("artist") -> {
                val title = fields["title"]?.trim()?.takeUnless(String::isEmpty)
                val artist = fields["artist"]?.trim()?.takeUnless(String::isEmpty)
                finalize(IcyTrack(title = title, artist = artist), depth)
            }

            else -> IcyTrack.NONE
        }
    }

    private fun finalize(info: IcyTrack, depth: Int): IcyMetadata {
        if (info == IcyTrack.NONE) return IcyTrack.NONE

        // A leading or trailing " - " (or an HLS title/artist field) can hide a nested block
        // from the outer tokenizer.
        val nested = info.title?.takeIf { fields(it) != null }
            ?: info.artist?.takeIf { fields(it) != null }
        val cue = if (info.artist == null || info.title == null) {
            (info.title ?: info.artist)?.lowercase()?.let(adCueMarkers::get)
        } else {
            null
        }
        return when {
            nested != null -> parse(nested, depth + 1)
            cue != null -> cue
            containsSoupMarker(info.title) || containsSoupMarker(info.artist) -> IcyTrack.NONE
            else -> info
        }
    }

    private fun isBlankCombined(text: String): Boolean {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return true
        return text.contains(ARTIST_TITLE_SEPARATOR) && allTokensAreHyphen(trimmed)
    }

    private fun allTokensAreHyphen(trimmed: String): Boolean {
        var cursor = 0
        val end = trimmed.length
        while (cursor < end) {
            while (cursor < end && trimmed[cursor].isWhitespace()) cursor++
            if (cursor >= end) break
            val start = cursor
            while (cursor < end && !trimmed[cursor].isWhitespace()) cursor++
            if (cursor - start != 1 || trimmed[start] != '-') return false
        }
        return true
    }

    /**
     * A bare `=` stays allowed — legitimate titles like "E=MC²" contain one — but a quote
     * after `=` (with optional whitespace) means we are looking at wire soup we failed to
     * decompose.
     */
    private fun containsSoupMarker(value: String?): Boolean {
        if (value == null) return false
        var eq = value.indexOf('=')
        var found = false
        while (eq >= 0 && !found) {
            var next = eq + 1
            while (next < value.length && value[next].isWhitespace()) next++
            found = next < value.length && (value[next] == '"' || value[next] == '\'')
            eq = value.indexOf('=', eq + 1)
        }
        return found
    }

    /**
     * Tokenizes a wire-format block into lowercased-key fields, or returns null when the
     * string doesn't fully decompose into `key=value` pairs — or decomposes into a single
     * pair whose key isn't independently recognizable, which keeps a legitimate title like
     * `E=MC² - Song` out of the tokenizer.
     *
     * No dialect defines escaping, so a quoted value ends at the first occurrence of its
     * quote character that is itself followed by another field boundary (see
     * [looksLikeFieldBoundary]). That tolerates apostrophes in titles like
     * `StreamTitle='Don't Stop';` without being fooled by them.
     */
    internal fun fields(rawMetadata: String): Map<String, String>? {
        val fields = LinkedHashMap<String, String>()
        var cursor = 0
        val end = rawMetadata.length

        while (true) {
            while (cursor < end && isSeparator(rawMetadata[cursor])) cursor++
            if (cursor >= end) break

            val equals = rawMetadata.indexOf('=', cursor)
            if (equals < 0) return null
            val key = rawMetadata.substring(cursor, equals).trim().lowercase()
            if (key.isEmpty() || !key.all(::isKeyCharacter)) return null

            val (value, nextCursor) = readFieldValue(rawMetadata, equals + 1)
            fields[key] = value
            cursor = nextCursor
        }

        if (fields.size < 2 && fields.keys.none(recognizedSingleFieldKeys::contains)) return null
        return fields
    }

    private fun readFieldValue(rawMetadata: String, afterEq: Int): Pair<String, Int> {
        val end = rawMetadata.length
        var trimmed = afterEq
        while (trimmed < end && rawMetadata[trimmed].isWhitespace()) trimmed++

        val quote = rawMetadata.getOrNull(trimmed)
        if (quote == '\'' || quote == '"') {
            val close = closingQuote(rawMetadata, from = trimmed + 1, quote = quote)
            if (close != null) {
                return rawMetadata.substring(trimmed + 1, close) to (close + 1)
            }
        }

        // An unquoted value (or a value whose leading quote has no matching closing
        // delimiter, e.g. `title='Round Midnight, artist=...`) keeps raw text from `afterEq`
        // so leading empty-artist separators (`StreamTitle= - Orphan`) survive intact, and
        // ends only at a `,`/`;` actually followed by another `key=` pair or end-of-block.
        val separator = unquotedSeparator(rawMetadata, afterEq)
        return if (separator != null) {
            rawMetadata.substring(afterEq, separator) to separator
        } else {
            rawMetadata.substring(afterEq) to end
        }
    }

    private fun unquotedSeparator(text: String, from: Int): Int? {
        val end = text.length
        var offset = from
        var result: Int? = null
        while (offset < end && result == null) {
            val sep = (offset until end).firstOrNull { text[it] == ';' || text[it] == ',' } ?: break
            val next = sep + 1
            if (looksLikeFieldBoundary(text, next)) {
                result = sep
            } else {
                offset = next
                while (offset < end && isSeparator(text[offset])) offset++
            }
        }
        return result
    }

    /**
     * The quote that actually closes a value: the earliest occurrence of [quote] followed
     * immediately by end-of-block or a field separator and then a genuine field boundary,
     * skipping any quote that is part of the value itself (e.g. `Don't Stop` or `Rock'n=Roll`).
     */
    private fun closingQuote(text: String, from: Int, quote: Char): Int? {
        val end = text.length
        var searchFrom = from
        var result: Int? = null
        while (searchFrom < end && result == null) {
            val index = text.indexOf(quote, searchFrom)
            if (index < 0) break
            val after = index + 1
            val separated = after == end || isSeparator(text[after])
            if (separated && looksLikeFieldBoundary(text, after)) {
                result = index
            } else {
                searchFrom = if (separated) skipSeparators(text, after) else after
            }
        }
        return result
    }

    private fun skipSeparators(text: String, from: Int): Int {
        var cursor = from
        while (cursor < text.length && isSeparator(text[cursor])) cursor++
        return cursor
    }

    /**
     * True when [index] is the end of the string, or is followed — after skipping any
     * separators and whitespace — by what looks like the start of the next `key=` pair.
     * Separators vary by dialect (`;`, `, `, or a bare space in Triton Digital's cue
     * metadata), so this checks structurally rather than for one fixed character.
     */
    private fun looksLikeFieldBoundary(text: String, index: Int): Boolean {
        val end = text.length
        var cursor = index
        while (cursor < end && isSeparator(text[cursor])) cursor++
        if (cursor == end) return true

        var keyEnd = cursor
        while (keyEnd < end && isKeyCharacter(text[keyEnd])) keyEnd++
        var eqPos = keyEnd
        while (eqPos < end && text[eqPos].isWhitespace()) eqPos++
        return keyEnd != cursor && eqPos < end && text[eqPos] == '='
    }

    private fun isSeparator(character: Char): Boolean = character == ';' || character == ',' || character.isWhitespace()

    private fun isKeyCharacter(character: Char): Boolean =
        character.isLetter() || character.isDigit() || character == '_'

    /**
     * The separator is searched in the raw string: trimming first would destroy a leading
     * separator in empty-artist titles like `" - Orphan Title"`, which is exactly the shape
     * that hides a nested cue block.
     */
    private fun splitArtistTitle(streamTitle: String): IcyTrack {
        val separator = streamTitle.indexOf(ARTIST_TITLE_SEPARATOR)
        if (separator < 0) {
            return IcyTrack(title = streamTitle.trim().takeUnless(String::isEmpty))
        }

        val artist = streamTitle.substring(0, separator).trim()
        val title = streamTitle.substring(separator + ARTIST_TITLE_SEPARATOR.length).trim()
        return IcyTrack(
            title = title.takeUnless(String::isEmpty),
            artist = artist.takeUnless(String::isEmpty)
        )
    }
}
