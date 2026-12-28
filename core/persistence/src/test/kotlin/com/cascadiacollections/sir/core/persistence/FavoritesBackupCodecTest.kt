package com.cascadiacollections.sir.core.persistence

import assertk.assertFailure
import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.doesNotContain
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import assertk.assertions.isFalse
import assertk.assertions.isInstanceOf
import assertk.assertions.isNull
import assertk.assertions.isTrue
import assertk.assertions.prop
import com.cascadiacollections.sir.core.model.Station
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Test

class FavoritesBackupCodecTest {

    /** Verbatim shape of a ShoutKit export: `JSONEncoder` with prettyPrinted + sortedKeys. */
    private val shoutKitExport = """
        {
          "favorites" : [
            {
              "artworkURL" : "https://cdn.example/kexp.png",
              "genre" : "Indie",
              "id" : "9617a958-0601-11e8-ae97-52543be04c81",
              "name" : "KEXP 90.3",
              "sortIndex" : 0,
              "streamURL" : "https://kexp.streamguys1.com/kexp160.aac"
            },
            {
              "genre" : "",
              "id" : "no-stream",
              "name" : "Unresolved",
              "sortIndex" : 1
            },
            {
              "genre" : "Jazz",
              "id" : "961a2c6c-0601-11e8-ae97-52543be04c81",
              "name" : "KNKX",
              "sortIndex" : -1,
              "streamURL" : "https://live.wostreaming.net/direct/ppm-knkxfm-ibc1"
            }
          ],
          "schemaVersion" : 1
        }
    """.trimIndent()

    @Test
    fun `decodes a ShoutKit export in sortIndex order with the field mapping`() {
        val stations = FavoritesBackupCodec.decode(shoutKitExport)

        assertThat(stations.map { it.id }).containsExactly(
            "961a2c6c-0601-11e8-ae97-52543be04c81",
            "9617a958-0601-11e8-ae97-52543be04c81",
            "no-stream"
        )
        assertThat(stations[2].isPlayable, name = "kept for the importer to re-resolve").isFalse()
        val kexp = stations[1]
        assertThat(kexp.name).isEqualTo("KEXP 90.3")
        assertThat(kexp.url).isEqualTo("https://kexp.streamguys1.com/kexp160.aac")
        assertThat(kexp.favicon).isEqualTo("https://cdn.example/kexp.png")
        assertThat(kexp.tags).isEqualTo("Indie")
        assertThat(stations[0].favicon).isNull()
    }

    @Test
    fun `encode writes the ShoutKit schema with first tag as genre and sortIndex as position`() {
        val text = FavoritesBackupCodec.encode(
            listOf(
                Station(
                    id = "a",
                    name = "A",
                    url = "https://a/stream",
                    favicon = "https://a/icon.png",
                    tags = "rock, indie"
                ),
                Station(id = "b", name = "B", url = "https://b/stream")
            )
        )
        val root = Json.parseToJsonElement(text).jsonObject
        assertThat(root.getValue("schemaVersion").jsonPrimitive.int).isEqualTo(1)
        val favorites = root.getValue("favorites").jsonArray.map { it.jsonObject }
        assertThat(favorites[0].getValue("id").jsonPrimitive.content).isEqualTo("a")
        assertThat(favorites[0].getValue("streamURL").jsonPrimitive.content).isEqualTo("https://a/stream")
        assertThat(favorites[0].getValue("artworkURL").jsonPrimitive.content).isEqualTo("https://a/icon.png")
        assertThat(favorites[0].getValue("genre").jsonPrimitive.content).isEqualTo("rock")
        assertThat(favorites.map { it.getValue("sortIndex").jsonPrimitive.int })
            .containsExactly(0, 1)
        assertThat(favorites[1].keys, name = "absent artwork is omitted, as ShoutKit does").doesNotContain("artworkURL")
        assertThat(favorites[1].getValue("genre").jsonPrimitive.content).isEmpty()
    }

    @Test
    fun `encode writes the resolved stream so ShoutKit never receives a playlist url`() {
        val text = FavoritesBackupCodec.encode(
            listOf(Station(id = "a", name = "A", url = "https://a/listen.pls", urlResolved = "https://a/stream.mp3"))
        )
        val favorite = Json.parseToJsonElement(text).jsonObject.getValue("favorites").jsonArray[0].jsonObject
        assertThat(favorite.getValue("streamURL").jsonPrimitive.content).isEqualTo("https://a/stream.mp3")
    }

    @Test
    fun `entries without a stream url are kept for re-resolution`() {
        val text = """{"schemaVersion":1,"favorites":[
            {"id":"96062a7b-0601-11e8-ae97-52543be04c81","name":"Jazz","genre":"","sortIndex":0}]}"""
        val station = FavoritesBackupCodec.decode(text).single()
        assertThat(station.id).isEqualTo("96062a7b-0601-11e8-ae97-52543be04c81")
        assertThat(station.url).isEmpty()
        assertThat(station.isPlayable).isFalse()
    }

    @Test
    fun `a nameless entry with a blank stream url falls back to its id`() {
        val text = """{"schemaVersion":1,"favorites":[
            {"id":"abc","name":"","streamURL":"","genre":"","sortIndex":0}]}"""
        assertThat(FavoritesBackupCodec.decode(text).single().name).isEqualTo("abc")
    }

    @Test
    fun `round trip preserves order and mapped fields`() {
        val stations = listOf(
            Station(id = "x", name = "X", url = "https://x/s", favicon = "https://x/f", tags = "jazz"),
            Station(id = "y", name = "Y", url = "https://y/s")
        )
        assertThat(FavoritesBackupCodec.decode(FavoritesBackupCodec.encode(stations))).isEqualTo(stations)
    }

    @Test
    fun `round trip of a ShoutKit export is stable`() {
        val once = FavoritesBackupCodec.decode(shoutKitExport)
        assertThat(FavoritesBackupCodec.decode(FavoritesBackupCodec.encode(once))).isEqualTo(once)
    }

    @Test
    fun `duplicate and blank ids keep only the first valid entry`() {
        val text = """{"schemaVersion":1,"favorites":[
            {"id":"a","name":"first","streamURL":"https://a/1","genre":"","sortIndex":0},
            {"id":"a","name":"second","streamURL":"https://a/2","genre":"","sortIndex":1},
            {"id":"","name":"blank","streamURL":"https://b","genre":"","sortIndex":2}]}"""
        assertThat(FavoritesBackupCodec.decode(text).map { it.name }).containsExactly("first")
    }

    @Test
    fun `ids are trimmed before deduplicating and constructing stations`() {
        val text = """{"schemaVersion":1,"favorites":[
            {"id":" 9617a958-0601-11e8-ae97-52543be04c81 ","name":"KEXP","streamURL":"https://a/1","genre":"","sortIndex":0},
            {"id":"9617a958-0601-11e8-ae97-52543be04c81","name":"KEXP Dup","streamURL":"https://a/2","genre":"","sortIndex":1}]}"""

        val stations = FavoritesBackupCodec.decode(text)

        assertThat(stations.map { it.id }).containsExactly("9617a958-0601-11e8-ae97-52543be04c81")
        assertThat(stations.map { it.name }).containsExactly("KEXP")
    }

    @Test
    fun `entries whose stream is not an http or https url with a host are left out`() {
        // A backup can come from anywhere, and what it adds is saved and backed up with
        // the app's data, so it gets the rule of the add-station field (ShoutKit #329).
        val text = """{"schemaVersion":1,"favorites":[
            {"id":"file","name":"File","streamURL":"file:///sdcard/a.mp3","genre":"","sortIndex":0},
            {"id":"js","name":"Script","streamURL":"javascript:alert(1)","genre":"","sortIndex":1},
            {"id":"data","name":"Data","streamURL":"data:audio/mpeg;base64,AAAA","genre":"","sortIndex":2},
            {"id":"hostless","name":"Hostless","streamURL":"http:///stream","genre":"","sortIndex":3},
            {"id":"relative","name":"Relative","streamURL":"/stream.mp3","genre":"","sortIndex":4},
            {"id":"ftp","name":"FTP","streamURL":"ftp://host/stream","genre":"","sortIndex":5},
            {"id":"ok","name":"OK","streamURL":"HTTPS://Host.example/live","genre":"","sortIndex":6},
            {"id":"user","name":"With Login","streamURL":"http://u:p@host.example/live","genre":"","sortIndex":7}]}"""

        val stations = FavoritesBackupCodec.decode(text)

        // A station added by URL may carry a login, and its own backup must restore it.
        assertThat(stations.map { it.id }).containsExactly("ok", "user")
        assertThat(stations[0].url).isEqualTo("HTTPS://Host.example/live")
    }

    @Test
    fun `artwork that is not https is dropped and the favorite kept`() {
        val text = """{"schemaVersion":1,"favorites":[
            {"id":"a","name":"A","streamURL":"https://a/s","artworkURL":"javascript:alert(1)","genre":"","sortIndex":0},
            {"id":"b","name":"B","streamURL":"https://b/s","artworkURL":"http://b/logo.png","genre":"","sortIndex":1},
            {"id":"c","name":"C","streamURL":"https://c/s","artworkURL":"file:///etc/hosts","genre":"","sortIndex":2},
            {"id":"d","name":"D","streamURL":"https://d/s","artworkURL":"https:///logo.png","genre":"","sortIndex":3},
            {"id":"e","name":"E","streamURL":"https://e/s","artworkURL":"https://e/logo.png","genre":"","sortIndex":4}]}"""

        val stations = FavoritesBackupCodec.decode(text)

        assertThat(stations.map { it.id }).containsExactly("a", "b", "c", "d", "e")
        assertThat(stations.map { it.favicon }).containsExactly(null, null, null, null, "https://e/logo.png")
    }

    @Test
    fun `names are trimmed`() {
        val text = """{"schemaVersion":1,"favorites":[
            {"id":"a","name":"  KEXP \n","streamURL":"https://a/s","genre":"","sortIndex":0},
            {"id":"b","name":" \t ","streamURL":"","genre":"","sortIndex":1}]}"""

        assertThat(FavoritesBackupCodec.decode(text).map { it.name }).containsExactly("KEXP", "b")
    }

    @Test
    fun `an unknown schema version is rejected`() {
        assertFailure {
            FavoritesBackupCodec.decode("""{"schemaVersion":2,"favorites":[]}""")
        }.isInstanceOf<FavoritesBackupCodec.UnsupportedSchemaException>()
            .prop(FavoritesBackupCodec.UnsupportedSchemaException::schemaVersion)
            .isEqualTo(2)
    }

    @Test
    fun `non-backup text fails to decode`() {
        assertFailure {
            FavoritesBackupCodec.decode("#EXTM3U\nhttps://a")
        }.isInstanceOf<SerializationException>()
    }

    @Test
    fun `a backup cut off inside a quoted number fails to decode`() {
        // The importer only catches IllegalArgumentException; the JSON parser used to let a
        // StringIndexOutOfBoundsException out for these.
        for (text in listOf("""{"schemaVersion":"1""", """{"favorites":[{"id":"a","sortIndex":"2""")) {
            assertFailure { FavoritesBackupCodec.decode(text) }.isInstanceOf<SerializationException>()
        }
    }

    @Test
    fun `detects backups by content before extension`() {
        assertThat(
            FavoritesBackupCodec.looksLikeBackup("﻿  {\"schemaVersion\":1}", "favorites.txt")
        ).isTrue()
        assertThat(FavoritesBackupCodec.looksLikeBackup("#EXTM3U", "list.json")).isFalse()
        assertThat(FavoritesBackupCodec.looksLikeBackup("[playlist]\nFile1=x", null)).isFalse()
        assertThat(FavoritesBackupCodec.looksLikeBackup("", "shoutkit-favorites.json")).isTrue()
        assertThat(FavoritesBackupCodec.looksLikeBackup("https://a/stream", "list.m3u")).isFalse()
    }

    @Test
    fun `decodes a backup that starts with a byte order mark`() {
        val text = "\uFEFF{\"schemaVersion\":1,\"favorites\":[{\"id\":\"a\",\"streamURL\":\"https://example.com/a\"}]}"

        assertThat(FavoritesBackupCodec.looksLikeBackup(text, null)).isTrue()
        assertThat(FavoritesBackupCodec.decode(text).map { it.id }).containsExactly("a")
    }

    @Test
    fun `decodes backups with leading whitespace or repeated byte order marks`() {
        val cases = listOf(
            " \uFEFF{\"schemaVersion\":1,\"favorites\":[{\"id\":\"a\",\"streamURL\":\"https://example.com/a\"}]}",
            "\n\t\uFEFF{\"schemaVersion\":1,\"favorites\":[{\"id\":\"a\",\"streamURL\":\"https://example.com/a\"}]}",
            "\uFEFF\uFEFF{\"schemaVersion\":1,\"favorites\":[{\"id\":\"a\",\"streamURL\":\"https://example.com/a\"}]}"
        )

        for (text in cases) {
            assertThat(FavoritesBackupCodec.looksLikeBackup(text, null)).isTrue()
            assertThat(FavoritesBackupCodec.decode(text).map { it.id }).containsExactly("a")
        }
    }

    /** Found by StationUrlRulesFuzzTest: a backup kept these and the add-station field did not. */
    @Test
    fun `a backup keeps only addresses the add-station field takes`() {
        val streams = listOf(
            "http://%41.example/x",
            "http://\u0130%6B",
            "https://xn--a.example/live",
            "http://1.\uFEFF/live",
            "http://ice.example/a b",
            "http://ice.example\\x"
        )
        val favorites = streams.mapIndexed { i, url ->
            """{"id":"$i","name":"N","streamURL":${kotlinx.serialization.json.JsonPrimitive(url)},"sortIndex":$i}"""
        } + """{"id":"ok","name":"OK","streamURL":"https://b\u00FCcher.example/live","sortIndex":9}"""
        val text = """{"schemaVersion":1,"favorites":[${favorites.joinToString(",")}]}"""

        assertThat(FavoritesBackupCodec.decode(text).map { it.id }).containsExactly("ok")
    }
}
