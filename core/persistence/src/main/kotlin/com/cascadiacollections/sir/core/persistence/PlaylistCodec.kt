package com.cascadiacollections.sir.core.persistence

import com.cascadiacollections.sir.core.model.Station
import com.cascadiacollections.sir.core.playback.PlaylistParsers
import com.cascadiacollections.sir.core.playback.StationUrls

/**
 * Parses and renders M3U/PLS playlist text for importing and exporting saved stations.
 *
 * Neither format carries an identifier comparable to radio-browser's `stationuuid`, so
 * imported stations derive [Station.id] from the URL itself — the one field guaranteed
 * present and stable across re-imports of the same file.
 */
object PlaylistCodec {

    private const val IMPORTED_ID_PREFIX = "imported:"

    private const val WWW_PREFIX = "www."

    /** Windows tools often start a text file with a byte order mark; `trim()` keeps it. */
    private const val BOM = "\uFEFF"

    private val SCHEME_PREFIX = Regex("^[A-Za-z][A-Za-z0-9+.-]*://")

    private val LINE_BREAKS = Regex("[\\r\\n]+")

    /**
     * Parses M3U/M3U8 station lists. HLS manifests are not station lists: their media
     * segment and variant URLs are not imported. For ordinary lists, entries must be
     * station addresses the add-station field would take ([StationUrls]).
     */
    fun parseM3u(text: String): List<Station> {
        if (PlaylistParsers.isHls(text)) return emptyList()
        val stations = mutableListOf<Station>()
        var pendingName: String? = null
        text.removePrefix(BOM).lineSequence().forEach { rawLine ->
            val line = rawLine.trim()
            when {
                line.isEmpty() || line.equals("#EXTM3U", ignoreCase = true) -> Unit

                line.startsWith("#EXTINF:", ignoreCase = true) -> pendingName = extInfTitle(line)

                line.startsWith("#") -> Unit

                else -> {
                    if (StationUrls.isStationUrl(line)) {
                        stations += stationFor(url = line, name = pendingName)
                    }
                    // EXTINF belongs to the next entry, even if we skip it.
                    pendingName = null
                }
            }
        }
        return stations
    }

    /** The title starts at the first comma outside double-quoted EXTINF attributes. */
    private fun extInfTitle(line: String): String? {
        var inQuotes = false
        for ((index, char) in line.withIndex()) {
            when (char) {
                '"' -> inQuotes = !inQuotes
                ',' -> if (!inQuotes) return line.substring(index + 1).trim().ifBlank { null }
            }
        }
        return null
    }

    /** Parses PLS (`[playlist]` INI-style) text into stations; entries as [parseM3u] keeps them. */
    fun parsePls(text: String): List<Station> {
        val urlsByIndex = mutableMapOf<Int, String>()
        val titlesByIndex = mutableMapOf<Int, String>()
        val entry = Regex("""^(File|Title)(\d+)\s*=(.*)$""", RegexOption.IGNORE_CASE)

        plsEntryLines(text).forEach { line ->
            val match = entry.matchEntire(line) ?: return@forEach
            val (key, index, value) = match.destructured
            val i = index.toIntOrNull() ?: return@forEach
            if (key.equals("File", ignoreCase = true)) {
                urlsByIndex[i] = value.trim()
            } else {
                titlesByIndex[i] = value.trim()
            }
        }

        // A `FileN=` value is held to the add-station field's rule too: any text at all
        // (`file:///…`, `xn--a.example`) was saved as a station.
        return urlsByIndex.toSortedMap().mapNotNull { (index, url) ->
            if (StationUrls.isStationUrl(url)) stationFor(url = url, name = titlesByIndex[index]) else null
        }
    }

    private fun plsEntryLines(text: String): Sequence<String> {
        val lines = text.removePrefix(BOM).lineSequence().map(String::trim)
        // Keep supporting headerless files, but don't import keys from unrelated INI sections.
        if (lines.none(::isPlsSection)) return lines
        return lines.dropWhile { !isPlaylistSection(it) }
            .drop(1)
            .takeWhile { !isPlsSection(it) }
    }

    private fun isPlsSection(line: String): Boolean = line.startsWith('[') && line.endsWith(']')

    private fun isPlaylistSection(line: String): Boolean = line.equals("[playlist]", ignoreCase = true)

    /**
     * Renders [stations] as M3U text: one `#EXTINF` + URL pair per station. The format is
     * line-based, so a line break inside a name (a favourites backup can carry one) is
     * written as a space; left in, the rest of the name would read back as a line of its
     * own, and as an extra station when it looks like a URL.
     */
    fun toM3u(stations: List<Station>): String = buildString {
        appendLine("#EXTM3U")
        stations.forEach { station ->
            appendLine("#EXTINF:-1,${station.name.replace(LINE_BREAKS, " ")}")
            appendLine(station.url)
        }
    }

    /**
     * Reads what someone typed into the "add station" URL field: trimmed, an address with
     * no scheme taken as https (as a browser's address bar does), and null unless the result
     * is a station address ([StationUrls]), the rule Edit station, an imported file, a backup
     * and a playlist entry are held to as well.
     */
    fun normalizeStreamUrl(input: String): String? {
        val trimmed = input.trim()
        // Only a scheme at the start counts: `host/listen?u=https://x` has none.
        val candidate = if (SCHEME_PREFIX.containsMatchIn(trimmed)) trimmed else "https://$trimmed"
        return candidate.takeIf { trimmed.isNotEmpty() && StationUrls.isStationUrl(it) }
    }

    /**
     * A station added by its stream URL, or null when [input] isn't a usable URL (see
     * [normalizeStreamUrl]).
     *
     * It gets the same `imported:` id as a playlist entry with that URL, so it dedupes
     * against an import of the same stream and works in automation links unchanged.
     * A blank [name] falls back to the URL's host, without a leading `www.`. Playlist
     * URLs are kept as given; playback resolves them.
     */
    fun stationForUrl(input: String, name: String = ""): Station? {
        val url = normalizeStreamUrl(input) ?: return null
        val host = StationUrls.writtenHost(url).orEmpty()
        // Strip the prefix without changing the rest of the host or dropping a host that's just "www.".
        val fallbackName = if (host.length > WWW_PREFIX.length && host.startsWith(WWW_PREFIX, ignoreCase = true)) {
            host.drop(WWW_PREFIX.length)
        } else {
            host
        }
        return Station(id = IMPORTED_ID_PREFIX + url, name = name.trim().ifBlank { fallbackName }, url = url)
    }

    /**
     * Recognizes a PLS file without relying on its name. The first significant line must
     * be an INI section header, but other sections can precede `[playlist]`.
     */
    fun looksLikePls(text: String): Boolean {
        val lines = text.removePrefix(BOM).lineSequence().map(String::trim)
            .dropWhile { it.isEmpty() || it.startsWith(';') }.iterator()
        if (!lines.hasNext()) return false
        val first = lines.next()
        return isPlaylistSection(first) || (isPlsSection(first) && lines.asSequence().any(::isPlaylistSection))
    }

    private fun stationFor(url: String, name: String?): Station = Station(
        id = IMPORTED_ID_PREFIX + url,
        name = name.orEmpty().ifBlank {
            val withoutSuffix = url.substringBefore('?').substringBefore('#')
            val path = withoutSuffix.substringAfter("://").substringAfter('/', missingDelimiterValue = "")
            path.trimEnd('/').substringAfterLast('/').ifBlank {
                withoutSuffix.substringAfterLast('/').ifBlank { withoutSuffix }
            }
        },
        url = url
    )
}
