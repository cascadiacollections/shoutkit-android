package com.cascadiacollections.sir.core.persistence

import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

/** How far back a Top Tracks report looks — ShoutKit's `TopTracksTimeframe`. */
enum class TopTracksTimeframe {
    /** Past 7 days (168 hours) from the reference timestamp. */
    WEEK,

    /** Past calendar month from the reference timestamp. */
    MONTH,

    /** Complete retained history without a time lower bound. */
    ALL_TIME;

    /**
     * The earliest timestamp included, or null for no lower bound. A month is a calendar
     * month back from [nowMillis] in [timeZone], not a fixed 30 days.
     */
    fun sinceMillis(nowMillis: Long, timeZone: TimeZone = TimeZone.getDefault()): Long? = when (this) {
        WEEK -> nowMillis - 7L * 24 * 60 * 60 * 1000

        MONTH -> Calendar.getInstance(timeZone).apply {
            timeInMillis = nowMillis
            add(Calendar.MONTH, -1)
        }.timeInMillis

        ALL_TIME -> null
    }
}

/** One ranked row: a (title, artist) pair collapsed across every hearing of it. */
data class TopTrack(
    /** Display title taken from the most recent hearing of this track. */
    val title: String,
    /** Artist name taken from the most recent hearing of this track. */
    val artist: String,
    /** Total number of matching hearings within the selected timeframe. */
    val playCount: Int,
    /** Epoch timestamp in milliseconds of the most recent hearing. */
    val lastHeardMillis: Long,
    /** Cover art from the most recent hearing that had some. */
    val artworkUrl: String? = null
)

/**
 * Aggregates the Recently Heard history into a "most played" ranking — a port of
 * ShoutKit's `TopTracksAggregator`.
 */
object TopTracks {

    /** Maximum number of ranked tracks returned by default. */
    const val LIMIT: Int = 20

    /** As in ShoutKit, every counted track is ranked, including ones heard once. */
    const val MIN_PLAYS: Int = 1

    /**
     * Ranks [history] (any order) by play count, ties broken by most recently heard.
     *
     * Tracks match case-insensitively on title and artist. Both are required, as in
     * ShoutKit: one-sided ICY metadata can't be matched reliably across plays. The most
     * recent hearing supplies the displayed spelling. [nowMillis] is an injectable clock so
     * [timeframe] filtering is testable.
     */
    fun rank(
        history: List<HeardTrack>,
        timeframe: TopTracksTimeframe,
        nowMillis: Long,
        limit: Int = LIMIT,
        minPlays: Int = MIN_PLAYS,
        timeZone: TimeZone = TimeZone.getDefault()
    ): List<TopTrack> {
        if (limit <= 0) return emptyList()
        val since = timeframe.sinceMillis(nowMillis, timeZone)
        val buckets = LinkedHashMap<String, Bucket>()
        for (track in history) {
            val title = track.title.trim().takeIf { it.isNotEmpty() } ?: continue
            val artist = track.artist?.trim()?.takeIf { it.isNotEmpty() } ?: continue
            if (since != null && track.timestampMillis < since) continue
            val artworkUrl = track.artworkUrl?.trim()?.takeIf { it.isNotEmpty() }

            // A unit separator rather than a printable delimiter: titles and artists can
            // legitimately contain "|" or " - ", which would let distinct tracks collide.
            val key = title.lowercase(Locale.ROOT) + '\u001F' + artist.lowercase(Locale.ROOT)
            val existing = buckets[key]
            if (existing == null) {
                buckets[key] = Bucket(
                    title = title,
                    artist = artist,
                    playCount = 1,
                    lastHeardMillis = track.timestampMillis,
                    artworkUrl = artworkUrl,
                    artworkTimestampMillis = if (artworkUrl != null) track.timestampMillis else Long.MIN_VALUE
                )
            } else {
                existing.record(title, artist, track.timestampMillis, artworkUrl)
            }
        }
        return buckets.values
            .asSequence()
            .filter { it.playCount >= minPlays }
            .map(Bucket::toTopTrack)
            .sortedWith(
                compareByDescending<TopTrack> {
                    it.playCount
                }.thenByDescending { it.lastHeardMillis }
            )
            .take(limit)
            .toList()
    }

    private class Bucket(
        var title: String,
        var artist: String,
        var playCount: Int,
        var lastHeardMillis: Long,
        var artworkUrl: String?,
        var artworkTimestampMillis: Long
    ) {
        fun record(title: String, artist: String, timestampMillis: Long, artworkUrl: String?) {
            playCount++
            if (timestampMillis > lastHeardMillis) {
                this.title = title
                this.artist = artist
                lastHeardMillis = timestampMillis
            }
            if (artworkUrl != null &&
                (this.artworkUrl == null || timestampMillis > artworkTimestampMillis)
            ) {
                this.artworkUrl = artworkUrl
                artworkTimestampMillis = timestampMillis
            }
        }

        fun toTopTrack(): TopTrack = TopTrack(
            title = title,
            artist = artist,
            playCount = playCount,
            lastHeardMillis = lastHeardMillis,
            artworkUrl = artworkUrl
        )
    }
}
