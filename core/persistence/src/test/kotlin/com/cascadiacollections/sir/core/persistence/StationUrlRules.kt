package com.cascadiacollections.sir.core.persistence

import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isTrue
import com.cascadiacollections.sir.core.directory.RadioBrowserDirectory
import com.cascadiacollections.sir.core.directory.RotatingMirrorProvider
import com.cascadiacollections.sir.core.model.Station
import com.cascadiacollections.sir.core.playback.LogRedaction
import com.cascadiacollections.sir.core.playback.StationUrls
import com.cascadiacollections.sir.core.playback.StreamPlaylists
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody

/**
 * The differential check behind [StationUrlRulesFuzzTest] and [StationUrlRulesPropertyTest],
 * after ShoutKit iOS's `url-rules` fuzz target (shoutkit#331): one address through every way
 * one reaches the app, which must all agree.
 *
 * - a playlist entry ([StreamPlaylists.entryUrl]), what playback plays;
 * - the Add station field ([PlaylistCodec.normalizeStreamUrl]); Edit station and the custom
 *   stream setting use [StationUrls.isStationUrl] directly;
 * - an imported M3U or PLS file ([PlaylistCodec.parseM3u], [PlaylistCodec.parsePls]);
 * - a favourites backup ([FavoritesBackupCodec.decode]);
 * - a Radio-Browser record ([RadioBrowserDirectory]), which is dropped unless a favourite
 *   saved from it restores from its own backup;
 * - a log line ([LogRedaction]).
 */
internal object StationUrlRules {

    private const val BASE = "https://pl.example/dir/list.m3u"
    private val WEB_START = Regex("""^https?://""", RegexOption.IGNORE_CASE)
    private val AUTHORITY = Regex("""^[A-Za-z][A-Za-z0-9+.-]*://([^/?#]*)""")
    private val LABEL = Regex("""^https?://(\[[0-9a-f:.]+]|[^\s/?#@\[\]:]+):\d{1,5}$""")

    /** Checks one line of input; [text] is untrimmed. */
    fun check(text: String) {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return

        StreamPlaylists.entryUrl(trimmed, BASE)?.let(::checkEntry)
        if (WEB_START.containsMatchIn(trimmed)) checkTyped(trimmed)
        checkDirectory(trimmed)
        checkLogLine(trimmed)
    }

    /**
     * A Radio-Browser record with [text] as its address either survives decoding and passes
     * every other door, or is dropped: never a station that plays and saves, and whose
     * favourite then does not restore from its backup.
     */
    private fun checkDirectory(text: String) {
        // Text that is not UTF-8 (a lone surrogate) cannot be sent as it is.
        if (String(text.toByteArray(Charsets.UTF_8), Charsets.UTF_8) != text) return
        val kept = directoryKeeps(text)
        val what = text.quoted()
        assertThat(kept != null, "the directory keeps $what").isEqualTo(StationUrls.isStationUrl(text))
        val station = kept ?: return
        val stream = station.streamUrl
        assertThat(stream, "the directory's address for $what").isEqualTo(text)
        assertThat(backupKeeps(stream), "a backup of the directory's $what").isEqualTo(stream)
        assertThat(PlaylistCodec.normalizeStreamUrl(stream), "the add-station field on the directory's $what")
            .isEqualTo(stream)
        val restored = FavoritesBackupCodec.decode(FavoritesBackupCodec.encode(listOf(station))).singleOrNull()
        assertThat(restored?.streamUrl, "the directory's $what saved, backed up and restored").isEqualTo(stream)
    }

    /**
     * The station a page holding a record with [url] gives for it, or null when it is left out.
     * A well-formed record shares the page: one bad record must not cost the rest.
     */
    private fun directoryKeeps(url: String): Station? {
        directoryBody = listOf(
            """{"stationuuid":"$RECORD_ID","name":"A","url":${JsonPrimitive(url)}}""",
            """{"stationuuid":"$OTHER_ID","name":"B","url":"https://s.example/b"}"""
        ).joinToString(",", "[", "]")
        val stations = runBlocking { directory.topStations(DIRECTORY_LIMIT) }.getOrThrow()
        assertThat(stations.lastOrNull()?.id, "the rest of the page beside ${url.quoted()}").isEqualTo(OTHER_ID)
        return stations.firstOrNull { it.id == RECORD_ID }
    }

    private const val RECORD_ID = "96062a7b-0601-11e8-ae97-52543be04c81"
    private const val OTHER_ID = "11111111-2222-3333-4444-555555555555"
    private const val DIRECTORY_LIMIT = 10

    @Volatile
    private var directoryBody = "[]"

    private val directory = RadioBrowserDirectory(
        httpClient = OkHttpClient.Builder()
            .addInterceptor(
                Interceptor { chain ->
                    Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body(directoryBody.toResponseBody())
                        .build()
                }
            )
            .build(),
        mirrorProvider = RotatingMirrorProvider(listOf("https://mirror.example"), shuffle = { it }),
        ioDispatcher = Dispatchers.Unconfined
    )

    /** A stream a playlist hands the player can be saved, backed up and added by hand as it is. */
    private fun checkEntry(entry: String) {
        assertThat(StationUrls.isPlayableStreamUrl(entry), "entry ${entry.quoted()} is playable").isTrue()
        assertThat(backupKeeps(entry), "a backup of the entry ${entry.quoted()}").isEqualTo(entry)
        assertThat(PlaylistCodec.normalizeStreamUrl(entry), "the add-station field on ${entry.quoted()}")
            .isEqualTo(entry)
        assertThat(m3uKeeps(entry), "an M3U import of ${entry.quoted()}").isEqualTo(entry)
        assertThat(plsKeeps(entry), "a PLS import of ${entry.quoted()}").isEqualTo(entry)

        val url = entry.toHttpUrl()
        val host = if (':' in url.host) "[${url.host}]" else url.host
        assertThat(LogRedaction.url(entry), "log label of ${entry.quoted()}")
            .isEqualTo("${url.scheme}://$host:${url.port}")
    }

    /**
     * Text with an http(s) scheme: the field, a backup and a file import take the same, and a
     * playlist entry, which also refuses credentials and markup, takes no more than they do.
     */
    private fun checkTyped(text: String) {
        val field = PlaylistCodec.normalizeStreamUrl(text)
        val station = StationUrls.isStationUrl(text)
        val what = text.quoted()
        assertThat(field == text, "the add-station field takes $what").isEqualTo(station)
        assertThat(backupKeeps(text) == text, "a backup keeps $what").isEqualTo(station)
        assertThat(m3uKeeps(text) == text, "an M3U import keeps $what").isEqualTo(station)
        assertThat(plsKeeps(text) == text, "a PLS import keeps $what").isEqualTo(station)

        val entry = StreamPlaylists.entryUrl(text, BASE)
        if (entry != null) assertThat(station, "the field refuses the playlist entry $what").isTrue()

        if (StationUrls.isPlayableStreamUrl(text)) {
            // Credentials as written, however they are encoded, are not "none".
            val authority = AUTHORITY.find(text)?.groupValues?.get(1).orEmpty()
            val userinfo = authority.substringBeforeLast('@', missingDelimiterValue = "")
            assertThat(userinfo.replace(":", ""), "credentials in playable $what").isEqualTo("")
            assertThat(station, "playable $what is a station address").isTrue()
        }
    }

    /**
     * A log line keeps scheme, host and port only. OkHttp's logger writes a request line with
     * the URL as OkHttp prints it, and all of that URL is replaced: none of its path, query,
     * fragment or login is left over.
     */
    private fun checkLogLine(text: String) {
        val label = LogRedaction.url(text)
        assertThat(label == "<url>" || LABEL.matches(label), "log label ${label.quoted()} of ${text.quoted()}")
            .isTrue()

        // The fragment is dropped before the logger sees the request (LogRedaction.DropFragment).
        val url = text.toHttpUrlOrNull()?.newBuilder()?.fragment(null)?.build()?.toString() ?: return
        assertThat(LogRedaction.urlsIn("--> GET $url http/1.1"), "OkHttp's request line for ${text.quoted()}")
            .isEqualTo("--> GET ${LogRedaction.url(url)} http/1.1")
    }

    fun backupKeeps(url: String): String? {
        val document = """{"schemaVersion":1,"favorites":[{"id":"a","name":"A","streamURL":${JsonPrimitive(url)}}]}"""
        return FavoritesBackupCodec.decode(document).singleOrNull()?.url?.ifEmpty { null }
    }

    private fun m3uKeeps(url: String): String? = PlaylistCodec.parseM3u("#EXTM3U\n$url\n").singleOrNull()?.url

    private fun plsKeeps(url: String): String? =
        PlaylistCodec.parsePls("[playlist]\nFile1=$url\nNumberOfEntries=1\n").singleOrNull()?.url

    fun String.quoted(): String = buildString {
        append('"')
        for (char in this@quoted) {
            if (char.code in 0x20..0x7e) append(char) else append("\\u%04X".format(char.code))
        }
        append('"')
    }
}
