package com.cascadiacollections.sir.core.playback

import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isNotEmpty
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Test

/**
 * Shared golden vectors (`metadata-golden-vectors.json`, mirrored from `radio-slate`'s
 * `crates/shoutkit-core/tests/fixtures/metadata-golden-vectors.json`) so desktop and Android
 * parse and filter broadcaster metadata identically.
 */
class MetadataGoldenVectorTest {

    private val golden: JsonObject = Json.parseToJsonElement(
        checkNotNull(javaClass.getResource("/metadata-golden-vectors.json")).readText()
    ).jsonObject

    @Test
    fun `every parseTrack golden vector matches`() {
        assertThat(golden.getValue("schemaVersion").jsonPrimitive.int).isEqualTo(1)
        val cases = golden.getValue("parseTrack").jsonArray.map { it.jsonObject }
        assertThat(cases).isNotEmpty()

        for (case in cases) {
            val name = case.getValue("name").jsonPrimitive.content
            val raw = case.getValue("raw").jsonPrimitive.content
            val expected = IcyTrack(
                title = case.optionalString("title"),
                artist = case.optionalString("artist")
            )
            assertThat(IcyMetadataParser.parseTrack(raw), name).isEqualTo(expected)
        }
    }

    @Test
    fun `every songTitleFilter golden vector matches`() {
        val cases = golden.getValue("songTitleFilter").jsonArray.map { it.jsonObject }
        assertThat(cases).isNotEmpty()

        for (case in cases) {
            val name = case.getValue("name").jsonPrimitive.content
            val track = IcyTrack(
                title = case.optionalString("title"),
                artist = case.optionalString("artist")
            )
            val station = case.getValue("station").jsonPrimitive.content
            val expected = case.getValue("expected").jsonPrimitive.boolean
            assertThat(SongTitleFilter.isLikelySongTitle(track, station), name).isEqualTo(expected)
        }
    }

    private fun JsonObject.optionalString(key: String): String? =
        getValue(key).takeUnless { it is JsonNull }?.jsonPrimitive?.content
}
