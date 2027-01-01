package com.cascadiacollections.sir.core.artwork

import java.text.Normalizer
import java.util.Locale

/**
 * The generated placeholder shown when a station has no artwork, or its favicon fails to
 * load: the station's initials on a colour derived from its identity (as ShoutKit does).
 *
 * The colour is a pure function of the station, so a station keeps the same tile across
 * launches, lists and devices — which is what makes it recognisable.
 */
data class StationMonogram(
    /** One or two characters, uppercased where possible without expanding; never empty. */
    val initials: String,
    /** Hue in degrees, `[0, 360)`. Saturation and lightness are a theming decision for the UI. */
    val hue: Float
) {
    companion object {
        /** Shown when a name has no letters or digits at all. */
        const val FALLBACK_INITIAL = "#"

        /**
         * The monogram for a station. [id] is preferred for the colour because a name can be
         * edited; a station without one (the app's own stream, an imported entry) falls back
         * to its name.
         */
        fun of(id: String?, name: String?): StationMonogram {
            val key = id?.takeIf { it.isNotBlank() } ?: name.orEmpty()
            return StationMonogram(initials = initials(name.orEmpty()), hue = hue(key))
        }

        /**
         * The first letter or digit of each of the first two words. Punctuation is a word
         * boundary, so "Radio-Canada" and "radio canada" both give "RC".
         *
         * A combining mark is part of its word, not a boundary: a decomposed "e\u0301cole FM"
         * gives "ÉF" like the precomposed "école FM", and "हिंदी रेडियो" gives "हर". Splitting at
         * marks cut such words in two, so the second initial came from inside the first word.
         */
        fun initials(name: String): String {
            val words = name.split(WORD_BOUNDARY).mapNotNull(::initialOf)
            if (words.isEmpty()) return FALLBACK_INITIAL
            return words.take(2).joinToString(separator = "")
        }

        /**
         * The first letter or digit in [word], skipping any marks it starts with. Marks right
         * after it are composed into it when that gives one character that stays one when
         * uppercased (decomposed "e\u0301" becomes "É"); otherwise use the bare letter's
         * single-code-point uppercase mapping, which leaves it unchanged if none exists.
         */
        private fun initialOf(word: String): String? {
            var index = 0
            while (index < word.length && !Character.isLetterOrDigit(word.codePointAt(index))) {
                index += Character.charCount(word.codePointAt(index))
            }
            if (index >= word.length) return null
            val base = word.codePointAt(index)
            var end = index + Character.charCount(base)
            while (end < word.length && Character.getType(word[end]).toByte() in MARK_TYPES) end++
            val composed = Normalizer.normalize(word.substring(index, end), Normalizer.Form.NFC)
            val upper = composed.uppercase(Locale.ROOT)
            return if (composed.codePointCount(0, composed.length) == 1 && upper.codePointCount(0, upper.length) == 1) {
                upper
            } else {
                String(Character.toChars(Character.toUpperCase(base)))
            }
        }

        /**
         * A stable hue for [key]: FNV-1a over its UTF-8 bytes. Not `String.hashCode`, whose
         * value is a JVM detail — FNV is trivially reproducible on the iOS side too.
         */
        fun hue(key: String): Float {
            var hash = FNV_OFFSET_BASIS
            for (byte in key.toByteArray(Charsets.UTF_8)) {
                hash = hash xor (byte.toInt() and BYTE_MASK)
                hash *= FNV_PRIME
            }
            return (hash.toUInt() % HUE_DEGREES).toFloat()
        }

        private const val FNV_OFFSET_BASIS = -0x7ee3623b // 0x811C9DC5 as a signed Int
        private const val FNV_PRIME = 0x01000193
        private const val BYTE_MASK = 0xFF
        private const val HUE_DEGREES = 360u

        // Combining marks belong to the word they sit in; see [initials].
        private val WORD_BOUNDARY = Regex("""[^\p{L}\p{N}\p{M}]+""")
        private val MARK_TYPES = setOf(
            Character.NON_SPACING_MARK,
            Character.COMBINING_SPACING_MARK,
            Character.ENCLOSING_MARK
        )
    }
}
