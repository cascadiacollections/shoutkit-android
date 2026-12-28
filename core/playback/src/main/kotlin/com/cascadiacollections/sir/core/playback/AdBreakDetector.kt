package com.cascadiacollections.sir.core.playback

/**
 * Classification of an ICY or broadcaster-HLS timed metadata block for ad-break handling.
 */
enum class AdBreakSignal {
    /** Metadata explicitly announces the start or ongoing presence of an ad break. */
    START,

    /** Metadata explicitly announces the end of an ad break. */
    END,

    /** Metadata carries no ad-break signal (a song title, station plug, or unrelated block). */
    NONE
}

/**
 * Detects explicit ad-break boundary signals in raw ICY / Triton Digital / AdsWizz / HLS timed
 * metadata without altering [IcyMetadataParser.parseTrack].
 *
 * Conservative by design: real `"Artist - Title"` pairs are never treated as ads unless a
 * structured ad flag (e.g. `adw_ad="true"`) or an explicit cue marker (e.g. `"Spot Block Start"`)
 * is present.
 */
object AdBreakDetector {

    private const val MAX_NESTING_DEPTH = 4
    private const val ARTIST_TITLE_SEPARATOR = " - "

    private val combinedKeys = listOf("streamtitle", "text", "title")

    private val explicitStartCues = setOf(
        "spot block start",
        "spot block",
        "ad break",
        "ad break start",
        "commercial break",
        "commercial break start"
    )

    private val explicitEndCues = setOf(
        "spot block end",
        "ad break end",
        "commercial break end"
    )

    private val adPlaceholderTitles = setOf(
        "advertisement",
        "commercial",
        "commercials",
        "sponsored",
        "ad",
        "ads",
        "publicidad",
        "anuncio",
        "werbung",
        "publicité",
        "pubblicità",
        "propaganda"
    )

    private val adPhrases = setOf(
        "commercial break",
        "ad break",
        "back after this",
        "back after these messages",
        "sponsored message"
    )

    private val truthyValues = setOf("true", "1", "yes")
    private val falsyValues = setOf("false", "0", "no")

    /** Classifies [rawTitle] and optional [rawArtist] into an [AdBreakSignal]. */
    fun classify(rawTitle: String?, rawArtist: String? = null): AdBreakSignal {
        // Keep rawTitle untrimmed for structured parsing: Media3's IcyInfo.title unwraps
        // StreamTitle=' - text="Spot Block Start"...' with the leading " - " intact.
        val raw = rawTitle?.takeUnless(String::isBlank) ?: return AdBreakSignal.NONE
        val artist = rawArtist?.trim()?.takeUnless(String::isEmpty)
        val structured = classifyStructured(raw, depth = 0)
        return when {
            structured != AdBreakSignal.NONE -> structured
            artist != null -> AdBreakSignal.NONE
            else -> classifyPlainText(raw.trim())
        }
    }

    private fun classifyStructured(raw: String, depth: Int): AdBreakSignal {
        if (depth >= MAX_NESTING_DEPTH) return AdBreakSignal.NONE
        val fields = IcyMetadataParser.fields(raw)
        return when {
            fields != null -> classifyFields(fields, depth)
            raw.contains(ARTIST_TITLE_SEPARATOR) -> classifySeparated(raw, depth)
            else -> classifyExplicitCue(raw)
        }
    }

    private fun classifyFields(fields: Map<String, String>, depth: Int): AdBreakSignal {
        val fromFlags = classifyFieldFlags(fields)
        if (fromFlags != AdBreakSignal.NONE) return fromFlags
        return combinedKeys.firstNotNullOfOrNull { key ->
            // Do not trim before recursing: a leading " - " identifies iHeart's nested cue block.
            val value = fields[key]?.takeUnless(String::isBlank) ?: return@firstNotNullOfOrNull null
            classifyStructured(value, depth + 1).takeIf { it != AdBreakSignal.NONE }
        } ?: AdBreakSignal.NONE
    }

    private fun classifySeparated(raw: String, depth: Int): AdBreakSignal {
        val sep = raw.indexOf(ARTIST_TITLE_SEPARATOR)
        val left = raw.substring(0, sep).trim()
        val right = raw.substring(sep + ARTIST_TITLE_SEPARATOR.length).trim()
        return when {
            left.isEmpty() && right.isNotEmpty() -> classifyStructured(right, depth + 1)

            right.isEmpty() && left.isNotEmpty() -> classifyStructured(left, depth + 1)

            else -> classifyExplicitCue(left).takeIf { it != AdBreakSignal.NONE }
                ?: classifyExplicitCue(right)
        }
    }

    private fun classifyFieldFlags(fields: Map<String, String>): AdBreakSignal {
        val booleanFlag = listOf("adw_ad", "isad").firstNotNullOfOrNull { key ->
            when (fields[key]?.trim()?.lowercase()) {
                in truthyValues -> AdBreakSignal.START
                in falsyValues -> AdBreakSignal.END
                else -> null
            }
        }
        val typeFlag = listOf("type", "eventtype", "class")
            .firstOrNull { key -> fields[key]?.trim()?.lowercase() == "ad" }
            ?.let { AdBreakSignal.START }
        val adId = fields["adid"]?.trim()
        val adIdFlag = AdBreakSignal.START.takeIf { !adId.isNullOrEmpty() && adId.lowercase() !in falsyValues }
        return booleanFlag ?: typeFlag ?: adIdFlag ?: AdBreakSignal.NONE
    }

    private fun classifyExplicitCue(text: String): AdBreakSignal = when (text.trim().lowercase()) {
        in explicitEndCues -> AdBreakSignal.END
        in explicitStartCues -> AdBreakSignal.START
        else -> AdBreakSignal.NONE
    }

    private fun classifyPlainText(text: String): AdBreakSignal {
        val cue = classifyExplicitCue(text)
        val lower = text.lowercase()
        return when {
            cue != AdBreakSignal.NONE -> cue
            text.contains(ARTIST_TITLE_SEPARATOR) -> AdBreakSignal.NONE
            lower in adPlaceholderTitles -> AdBreakSignal.START
            adPhrases.any { containsWords(lower, it) } -> AdBreakSignal.START
            else -> AdBreakSignal.NONE
        }
    }

    private fun containsWords(text: String, phrase: String): Boolean {
        var index = text.indexOf(phrase)
        while (index >= 0) {
            val end = index + phrase.length
            val startsWord = index == 0 || !Character.isLetterOrDigit(text.codePointBefore(index))
            val endsWord = end == text.length || !Character.isLetterOrDigit(text.codePointAt(end))
            if (startsWord && endsWord) return true
            index = text.indexOf(phrase, index + 1)
        }
        return false
    }
}
