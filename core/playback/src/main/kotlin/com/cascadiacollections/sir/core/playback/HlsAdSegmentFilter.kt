package com.cascadiacollections.sir.core.playback

/**
 * Removes ad-marked media segments from HLS media playlists when content segments remain.
 *
 * Recognizes standard SSAI ad-boundary tags:
 * - `#EXT-X-CUE-OUT` / `#EXT-X-CUE-OUT-CONT` / `#EXT-X-CUE-IN` (with optional duration fallback)
 * - `#EXT-X-DATERANGE` with `SCTE35-OUT` / `SCTE35-IN`, Apple interstitial class, or `X-AD-` attributes
 * - `#EXT-OATCLS-SCTE35` cue headers accompanying ad breaks
 *
 * Safety invariant: master playlists and playlists where *every* segment is marked as an ad
 * (for example, a live edge currently inside a break) are returned untouched so the player never
 * receives an empty playlist.
 */
object HlsAdSegmentFilter {

    /**
     * Outcome of filtering a playlist.
     *
     * @property playlist Filtered playlist text, or the original input when nothing was removed.
     * @property skippedSegments Number of ad segments removed from [playlist].
     * @property allSegmentsAreAds True when every segment in a media playlist was marked as an ad
     *   and the playlist was therefore returned untouched to avoid stalling playback.
     */
    data class Result(val playlist: String, val skippedSegments: Int, val allSegmentsAreAds: Boolean)

    private data class Segment(
        val uri: String,
        val tags: List<String>,
        val isAd: Boolean,
        val hasDiscontinuity: Boolean,
        val activeKey: String?,
        val activeMap: String?,
        val discontinuitiesBefore: Int
    )

    private data class AdCursor(val inAdBreak: Boolean = false, val remainingSeconds: Double? = null) {
        fun afterSegment(durationSeconds: Double?): AdCursor {
            val hasDuration = durationSeconds != null && durationSeconds > 0.0
            if (!inAdBreak || remainingSeconds == null || !hasDuration) return this
            val remaining = remainingSeconds - durationSeconds
            return if (remaining <= DURATION_EPSILON_SECONDS) AdCursor() else copy(remainingSeconds = remaining)
        }
    }

    private data class ParsedPlaylist(
        val header: List<String>,
        val segments: List<Segment>,
        val footer: List<String>,
        val mediaSequence: Long,
        val hasMediaSequence: Boolean,
        val discontinuitySequence: Long,
        val hasDiscontinuitySequence: Boolean,
        val headerKey: String?,
        val headerMap: String?
    )

    private class ParserState {
        val header = ArrayList<String>()
        val segments = ArrayList<Segment>()
        val pendingTags = ArrayList<String>()
        var inSegments = false
        var mediaSequence = 0L
        var hasMediaSequence = false
        var discontinuitySequence = 0L
        var hasDiscontinuitySequence = false
        var headerKey: String? = null
        var headerMap: String? = null
        var activeKey: String? = null
        var activeMap: String? = null
        var discontinuityCount = 0
        var segmentHasDiscontinuity = false
        var segmentDuration: Double? = null
        var adCursor = AdCursor()
        var pendingEndList = false

        fun acceptLine(line: String) {
            val trimmed = line.trim()
            if (trimmed.isEmpty()) return
            when {
                trimmed == TAG_ENDLIST -> pendingEndList = true
                isHeaderOrSequenceTag(trimmed) -> acceptSequenceTag(line, trimmed)
                isAdMarkerTag(trimmed) -> acceptAdMarker(trimmed)
                trimmed.startsWith(TAG_KEY) -> acceptKey(line)
                trimmed.startsWith(TAG_MAP) -> acceptMap(line)
                trimmed == TAG_DISCONTINUITY -> acceptDiscontinuity()
                trimmed.startsWith('#') -> acceptOtherTag(line, trimmed)
                else -> commitSegment(line)
            }
        }

        private fun acceptSequenceTag(line: String, trimmed: String) {
            when {
                trimmed.startsWith(TAG_MEDIA_SEQ) -> {
                    mediaSequence = trimmed.removePrefix(TAG_MEDIA_SEQ).trim().toLongOrNull() ?: 0L
                    hasMediaSequence = true
                }

                trimmed.startsWith(TAG_DISC_SEQ) -> {
                    discontinuitySequence = trimmed.removePrefix(TAG_DISC_SEQ).trim().toLongOrNull() ?: 0L
                    hasDiscontinuitySequence = true
                }

                !inSegments -> header.add(line)

                else -> pendingTags.add(line)
            }
        }

        private fun acceptAdMarker(trimmed: String) {
            // A marker is not a segment: tags after one in the header still belong to the header.
            adCursor = updateAdCursor(adCursor, trimmed)
        }

        private fun acceptKey(line: String) {
            activeKey = line
            if (!inSegments) {
                headerKey = line
                header.add(line)
            } else {
                pendingTags.add(line)
            }
        }

        private fun acceptMap(line: String) {
            activeMap = line
            if (!inSegments) {
                headerMap = line
                header.add(line)
            } else {
                pendingTags.add(line)
            }
        }

        private fun acceptDiscontinuity() {
            inSegments = true
            discontinuityCount++
            segmentHasDiscontinuity = true
        }

        private fun acceptOtherTag(line: String, trimmed: String) {
            when {
                trimmed.startsWith(TAG_EXTINF) -> {
                    inSegments = true
                    segmentDuration = parseExtInfDuration(trimmed)
                    pendingTags.add(line)
                }

                isSegmentTag(trimmed) -> {
                    inSegments = true
                    pendingTags.add(line)
                }

                !inSegments -> header.add(line)

                else -> pendingTags.add(line)
            }
        }

        private fun commitSegment(uri: String) {
            inSegments = true
            segments.add(
                Segment(
                    uri = uri,
                    tags = ArrayList(pendingTags),
                    isAd = adCursor.inAdBreak,
                    hasDiscontinuity = segmentHasDiscontinuity,
                    activeKey = activeKey,
                    activeMap = activeMap,
                    discontinuitiesBefore = discontinuityCount
                )
            )
            adCursor = adCursor.afterSegment(segmentDuration)
            pendingTags.clear()
            segmentHasDiscontinuity = false
            segmentDuration = null
        }

        fun build(): ParsedPlaylist {
            val footer = buildList {
                addAll(pendingTags)
                if (pendingEndList) add(TAG_ENDLIST)
            }
            return ParsedPlaylist(
                header = header,
                segments = segments,
                footer = footer,
                mediaSequence = mediaSequence,
                hasMediaSequence = hasMediaSequence,
                discontinuitySequence = discontinuitySequence,
                hasDiscontinuitySequence = hasDiscontinuitySequence,
                headerKey = headerKey,
                headerMap = headerMap
            )
        }
    }

    private const val DURATION_EPSILON_SECONDS = 0.05
    private const val TAG_EXTINF = "#EXTINF:"
    private const val TAG_STREAM_INF = "#EXT-X-STREAM-INF"
    private const val TAG_MEDIA_SEQ = "#EXT-X-MEDIA-SEQUENCE:"
    private const val TAG_DISC_SEQ = "#EXT-X-DISCONTINUITY-SEQUENCE:"
    private const val TAG_DISCONTINUITY = "#EXT-X-DISCONTINUITY"
    private const val TAG_KEY = "#EXT-X-KEY:"
    private const val TAG_MAP = "#EXT-X-MAP:"
    private const val TAG_CUE_OUT = "#EXT-X-CUE-OUT"
    private const val TAG_CUE_OUT_CONT = "#EXT-X-CUE-OUT-CONT"
    private const val TAG_CUE_IN = "#EXT-X-CUE-IN"
    private const val TAG_DATERANGE = "#EXT-X-DATERANGE:"
    private const val TAG_OATCLS = "#EXT-OATCLS-SCTE35"
    private const val TAG_ASSET = "#EXT-X-ASSET"
    private const val TAG_ENDLIST = "#EXT-X-ENDLIST"
    private const val TAG_BYTERANGE = "#EXT-X-BYTERANGE:"
    private const val TAG_PDT = "#EXT-X-PROGRAM-DATE-TIME:"
    private const val TAG_GAP = "#EXT-X-GAP"
    private const val TAG_PART = "#EXT-X-PART:"
    private const val INTERSTITIAL_CLASS = "com.apple.hls.interstitial"

    private val cueOutDurationRegex = Regex("""DURATION\s*=\s*([0-9]+(?:\.[0-9]+)?)""", RegexOption.IGNORE_CASE)
    private val cueOutBareDurationRegex = Regex("""#EXT-X-CUE-OUT:\s*([0-9]+(?:\.[0-9]+)?)""")
    private val dateRangeDurationRegex =
        Regex("""(?:PLANNED-DURATION|DURATION)\s*=\s*([0-9]+(?:\.[0-9]+)?)""", RegexOption.IGNORE_CASE)

    /**
     * Filters ad-marked segments out of [rawPlaylist]. Non-media playlists and playlists without
     * usable non-ad segments are returned unchanged.
     */
    fun filter(rawPlaylist: String): Result {
        val lines = rawPlaylist.split('\n').map { it.trimEnd('\r') }
        val isMediaPlaylist = rawPlaylist.isNotBlank() &&
            lines.none { it.startsWith(TAG_STREAM_INF) } &&
            lines.any { it.startsWith(TAG_EXTINF) }
        if (!isMediaPlaylist) return Result(rawPlaylist, skippedSegments = 0, allSegmentsAreAds = false)

        val parsed = ParserState().apply { lines.forEach(::acceptLine) }.build()
        val adCount = parsed.segments.count(Segment::isAd)
        val keptCount = parsed.segments.size - adCount
        return when {
            adCount == 0 -> Result(rawPlaylist, skippedSegments = 0, allSegmentsAreAds = false)
            keptCount == 0 -> Result(rawPlaylist, skippedSegments = 0, allSegmentsAreAds = true)
            else -> Result(formatFiltered(rawPlaylist, parsed), skippedSegments = adCount, allSegmentsAreAds = false)
        }
    }

    private fun formatFiltered(rawPlaylist: String, parsed: ParsedPlaylist): String {
        val lineEnding = if (rawPlaylist.contains("\r\n")) "\r\n" else "\n"
        val trailingNewline = rawPlaylist.endsWith('\n')
        return rebuild(parsed).joinToString(lineEnding) + if (trailingNewline) lineEnding else ""
    }

    private fun rebuild(parsed: ParsedPlaylist): List<String> {
        val firstKeptIndex = parsed.segments.indexOfFirst { !it.isAd }
        val out = ArrayList<String>(parsed.header.size + parsed.segments.size * 2)
        appendHeader(out, parsed, firstKeptIndex, parsed.segments[firstKeptIndex])
        appendKeptSegments(out, parsed.segments)
        out.addAll(parsed.footer)
        return out
    }

    private fun appendHeader(
        out: MutableList<String>,
        parsed: ParsedPlaylist,
        firstKeptIndex: Int,
        firstKept: Segment
    ) {
        val leadingDiscontinuities = firstKept.discontinuitiesBefore
        out.addAll(parsed.header)
        if (parsed.hasMediaSequence || firstKeptIndex > 0) {
            out.add("$TAG_MEDIA_SEQ${parsed.mediaSequence + firstKeptIndex}")
        }
        if (parsed.hasDiscontinuitySequence || leadingDiscontinuities > 0) {
            out.add("$TAG_DISC_SEQ${parsed.discontinuitySequence + leadingDiscontinuities}")
        }
        firstKept.activeKey?.takeIf { it != parsed.headerKey }?.let(out::add)
        firstKept.activeMap?.takeIf { it != parsed.headerMap }?.let(out::add)
    }

    private fun appendKeptSegments(out: MutableList<String>, segments: List<Segment>) {
        var droppedSinceLastKept = 0
        var emittedFirst = false
        var lastKept: Segment? = null
        for (segment in segments) {
            if (segment.isAd) {
                if (emittedFirst) droppedSinceLastKept++
                continue
            }
            if (emittedFirst && (droppedSinceLastKept > 0 || segment.hasDiscontinuity)) {
                out.add(TAG_DISCONTINUITY)
            }
            // KEY and MAP carry forward, so one declared on a dropped segment must be restated.
            lastKept?.let { previous ->
                segment.activeKey?.takeIf { it != previous.activeKey && it !in segment.tags }?.let(out::add)
                segment.activeMap?.takeIf { it != previous.activeMap && it !in segment.tags }?.let(out::add)
            }
            out.addAll(segment.tags)
            out.add(segment.uri)
            lastKept = segment
            emittedFirst = true
            droppedSinceLastKept = 0
        }
    }

    private fun isHeaderOrSequenceTag(trimmed: String): Boolean =
        trimmed.startsWith(TAG_MEDIA_SEQ) || trimmed.startsWith(TAG_DISC_SEQ)

    private fun isSegmentTag(trimmed: String): Boolean = trimmed.startsWith(TAG_BYTERANGE) ||
        trimmed.startsWith(TAG_PDT) ||
        trimmed == TAG_GAP ||
        trimmed.startsWith(TAG_PART)

    private fun isAdMarkerTag(trimmed: String): Boolean = trimmed.startsWith(TAG_CUE_OUT) ||
        trimmed.startsWith(TAG_CUE_IN) ||
        trimmed.startsWith(TAG_OATCLS) ||
        trimmed.startsWith(TAG_ASSET) ||
        (trimmed.startsWith(TAG_DATERANGE) && isAdDateRange(trimmed))

    private fun isAdDateRange(trimmed: String): Boolean {
        val upper = trimmed.uppercase()
        return upper.contains("SCTE35-OUT=") ||
            upper.contains("SCTE35-IN=") ||
            upper.contains("X-AD-") ||
            trimmed.contains(INTERSTITIAL_CLASS, ignoreCase = true)
    }

    private fun updateAdCursor(current: AdCursor, tag: String): AdCursor = when {
        tag.startsWith(TAG_CUE_IN) -> AdCursor()

        tag.startsWith(TAG_CUE_OUT_CONT) -> continueAdBreak(current, tag)

        tag.startsWith(TAG_CUE_OUT) -> {
            val duration = cueOutDurationRegex.find(tag)?.groupValues?.get(1)?.toDoubleOrNull()
                ?: cueOutBareDurationRegex.find(tag)?.groupValues?.get(1)?.toDoubleOrNull()
            AdCursor(inAdBreak = true, remainingSeconds = duration)
        }

        tag.startsWith(TAG_DATERANGE) -> {
            val isEnd = tag.uppercase().contains("SCTE35-IN=")
            val duration = dateRangeDurationRegex.find(tag)?.groupValues?.get(1)?.toDoubleOrNull()
            if (isEnd) AdCursor() else AdCursor(inAdBreak = true, remainingSeconds = duration)
        }

        else -> current
    }

    private fun continueAdBreak(current: AdCursor, tag: String): AdCursor {
        if (current.remainingSeconds != null) return current

        // A sliding live playlist can start after the original CUE-OUT tag.
        val attributes = tag.substringAfter(':', "").split(',')
        fun seconds(name: String): Double? = attributes
            .firstOrNull { it.substringBefore('=').trim().equals(name, ignoreCase = true) }
            ?.substringAfter('=', "")?.trim()?.toDoubleOrNull()
            ?.takeIf { it.isFinite() && it >= 0.0 }

        val elapsed = seconds("ElapsedTime")
        val duration = seconds("Duration")
        return if (elapsed == null || duration == null || duration == 0.0) {
            AdCursor(inAdBreak = true)
        } else if (elapsed >= duration) {
            AdCursor()
        } else {
            AdCursor(inAdBreak = true, remainingSeconds = duration - elapsed)
        }
    }

    private fun parseExtInfDuration(line: String): Double? {
        val body = line.removePrefix(TAG_EXTINF)
        val comma = body.indexOf(',')
        val token = (if (comma >= 0) body.substring(0, comma) else body).trim()
        return token.toDoubleOrNull()
    }
}
