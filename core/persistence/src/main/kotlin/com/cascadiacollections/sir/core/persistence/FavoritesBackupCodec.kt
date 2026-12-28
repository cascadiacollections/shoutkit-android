package com.cascadiacollections.sir.core.persistence

import com.cascadiacollections.sir.core.model.Station
import com.cascadiacollections.sir.core.playback.StationUrls
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

/**
 * The favourites backup document shared with ShoutKit (iOS), so a user can move their
 * saved stations between the two apps:
 *
 * ```
 * {"schemaVersion":1,"favorites":[{"id","name","streamURL","genre","artworkURL","sortIndex"}]}
 * ```
 *
 * Both apps key stations by radio-browser's `stationuuid`, so the mapping is direct:
 * `id`↔[Station.id], `streamURL`↔[Station.streamUrl] (written resolved, since ShoutKit
 * stores radio-browser's `url_resolved` and does not unwrap `.pls`/`.m3u` playlists;
 * read back into [Station.url]), `artworkURL`↔[Station.favicon] and
 * `genre`↔[Station.tags]. ShoutKit models a single genre, so an export writes the first
 * tag and an import stores the genre as the only tag.
 *
 * Properties are declared in sorted order and nulls are omitted, matching ShoutKit's
 * `JSONEncoder` (`.sortedKeys`, absent optionals), so the two apps' exports read alike.
 */
object FavoritesBackupCodec {

    /** Current JSON backup schema version produced and accepted by this codec. */
    const val SCHEMA_VERSION: Int = 1

    /** Default name for an exported backup — the same name ShoutKit suggests. */
    const val DEFAULT_FILE_NAME: String = "shoutkit-favorites.json"

    /** MIME type for exported JSON favorites backups. */
    const val MIME_TYPE: String = "application/json"

    /** Top-level JSON envelope mirroring ShoutKit's favorites backup schema. */
    @Serializable
    internal data class Document(val favorites: List<Favorite> = emptyList(), val schemaVersion: Int)

    /** Individual station entry inside [Document.favorites], matching ShoutKit's field names. */
    @Serializable
    internal data class Favorite(
        val artworkURL: String? = null,
        val genre: String = "",
        val id: String,
        val name: String = "",
        val sortIndex: Int = 0,
        val streamURL: String? = null
    )

    /** Why a document could not be imported. */
    class UnsupportedSchemaException(val schemaVersion: Int) :
        IllegalArgumentException("Unsupported favorites backup format version: $schemaVersion")

    private val LEADING_BOM_OR_WHITESPACE = charArrayOf('\uFEFF', ' ', '\t', '\r', '\n')

    private val json = Json {
        ignoreUnknownKeys = true
        // ShoutKit decodes `genre`, `sortIndex` and `schemaVersion` as required keys, so
        // defaults must be written; only absent optionals (null) are omitted.
        encodeDefaults = true
        explicitNulls = false
        prettyPrint = true
    }

    /** Renders [stations], in saved order, as a backup document. */
    fun encode(stations: List<Station>): String = json.encodeToString(
        Document(
            favorites = stations.mapIndexed { index, station ->
                Favorite(
                    artworkURL = station.favicon?.takeIf { it.isNotBlank() },
                    genre = station.tagList.firstOrNull().orEmpty(),
                    id = station.id,
                    name = station.name,
                    sortIndex = index,
                    streamURL = station.streamUrl.takeIf { it.isNotBlank() }
                )
            },
            schemaVersion = SCHEMA_VERSION
        )
    )

    /**
     * Parses a backup document into stations in the order they should be appended.
     *
     * As in ShoutKit's importer, entries are ordered by `sortIndex` (stable, so equal
     * indices keep file order), entries without an id are dropped, and only the first of
     * any duplicated id is kept. An entry whose stream URL is not http or https with a host
     * is dropped too, since it could not play; artwork that is not https is dropped and the
     * entry kept. Names are trimmed; a blank one falls back to the stream URL or the id,
     * which the importer replaces with the directory's name. Entries with no stream URL are kept with a blank
     * [Station.url], as ShoutKit keeps them: the importer re-resolves those by id from
     * the directory, and drops any it cannot.
     *
     * @throws UnsupportedSchemaException for a schema version this build doesn't know.
     * @throws kotlinx.serialization.SerializationException when [text] isn't a backup document.
     */
    fun decode(text: String): List<Station> {
        // looksLikeBackup skips leading BOMs and whitespace; the JSON parser rejects a BOM.
        val trimmed = text.trimStart(*LEADING_BOM_OR_WHITESPACE)
        val document = try {
            json.decodeFromString<Document>(trimmed)
        } catch (e: StringIndexOutOfBoundsException) {
            // kotlinx.serialization 1.13 reads past the end of text that stops inside a quoted
            // number (`"schemaVersion":"1`) instead of reporting it as malformed.
            throw SerializationException("Unexpected end of the favorites backup", e)
        }
        if (document.schemaVersion != SCHEMA_VERSION) {
            throw UnsupportedSchemaException(document.schemaVersion)
        }
        val seen = mutableSetOf<String>()
        return document.favorites
            .sortedBy { it.sortIndex }
            .mapNotNull { favorite ->
                val id = favorite.id.trim()
                if (id.isEmpty() || !favorite.hasUsableStream() || !seen.add(id)) return@mapNotNull null
                val stream = favorite.streamURL?.trim().orEmpty()
                Station(
                    id = id,
                    name = favorite.name.trim().ifBlank { stream.ifBlank { id } },
                    url = stream,
                    favicon = favorite.artworkURL?.trim()?.takeIf(StationUrls::isHttpsUrl),
                    tags = favorite.genre.trim()
                )
            }
    }

    /**
     * A backup is a file the user picked and may have come from anywhere, and what it adds
     * is saved with the app's data, so it gets the add-station field's rule (as ShoutKit's
     * importer does since #329 and #331): a stream URL is a station address ([StationUrls]).
     * A blank one means none, and the importer looks the station up by id instead. A login in
     * the URL is allowed, since a station added by URL may carry one and its own backup must
     * restore.
     */
    private fun Favorite.hasUsableStream(): Boolean =
        streamURL.isNullOrBlank() || StationUrls.isStationUrl(streamURL.trim())

    /**
     * Whether a picked file is a JSON backup rather than an M3U/PLS playlist. The content
     * decides when it can — pickers often report a generic name and MIME type — and the
     * extension is the fallback.
     */
    fun looksLikeBackup(text: String, fileName: String?): Boolean {
        val firstChar = text.trimStart(*LEADING_BOM_OR_WHITESPACE).firstOrNull()
        if (firstChar == '{') return true
        if (firstChar == '#' || firstChar == '[') return false
        return fileName?.endsWith(".json", ignoreCase = true) == true
    }
}
