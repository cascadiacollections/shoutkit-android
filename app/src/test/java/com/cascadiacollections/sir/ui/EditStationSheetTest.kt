package com.cascadiacollections.sir.ui

import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isNull
import com.cascadiacollections.sir.core.model.Station
import com.cascadiacollections.sir.ui.theme.SirTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class EditStationSheetTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val station = Station(
        id = "a",
        name = "Station A",
        url = "https://example.com/a",
        favicon = "https://example.com/a.png"
    )

    @Test
    fun `sheet is pre-filled with the station's current values`() {
        composeRule.setContent {
            SirTheme { EditStationSheet(station = station, onDismiss = {}, onSave = {}) }
        }

        composeRule.onNodeWithTag(EditStationSheetTestTags.NAME_FIELD).assertTextEquals("Name", "Station A")
        composeRule.onNodeWithTag(EditStationSheetTestTags.URL_FIELD)
            .assertTextEquals("Stream URL", "https://example.com/a")
        composeRule.onNodeWithTag(EditStationSheetTestTags.ARTWORK_FIELD)
            .assertTextEquals("Artwork URL (optional)", "https://example.com/a.png")
    }

    @Test
    fun `save is disabled once the name is cleared`() {
        composeRule.setContent {
            SirTheme { EditStationSheet(station = station, onDismiss = {}, onSave = {}) }
        }

        composeRule.onNodeWithTag(EditStationSheetTestTags.NAME_FIELD).performTextClearance()

        composeRule.onNodeWithTag(EditStationSheetTestTags.SAVE_BUTTON).assertIsNotEnabled()
    }

    @Test
    fun `save is disabled for a URL without a scheme`() {
        composeRule.setContent {
            SirTheme { EditStationSheet(station = station, onDismiss = {}, onSave = {}) }
        }

        composeRule.onNodeWithTag(EditStationSheetTestTags.URL_FIELD).performTextClearance()
        composeRule.onNodeWithTag(EditStationSheetTestTags.URL_FIELD).performTextInput("example.com/a")

        composeRule.onNodeWithTag(EditStationSheetTestTags.SAVE_BUTTON).assertIsNotEnabled()
    }

    @Test
    fun `saving reports the edited station, trimmed, with the same id`() {
        var saved: Station? = null
        composeRule.setContent {
            SirTheme {
                EditStationSheet(
                    station = station,
                    onDismiss = {},
                    onSave = { saved = it }
                )
            }
        }

        composeRule.onNodeWithTag(EditStationSheetTestTags.NAME_FIELD).performTextClearance()
        composeRule.onNodeWithTag(EditStationSheetTestTags.NAME_FIELD).performTextInput(" Renamed Station ")
        composeRule.onNodeWithTag(EditStationSheetTestTags.SAVE_BUTTON).performClick()

        assertThat(saved?.name).isEqualTo("Renamed Station")
        assertThat(saved?.id).isEqualTo(station.id)
    }

    @Test
    fun `clearing the artwork field saves a null favicon`() {
        var saved: Station? = null
        composeRule.setContent {
            SirTheme {
                EditStationSheet(
                    station = station,
                    onDismiss = {},
                    onSave = { saved = it }
                )
            }
        }

        composeRule.onNodeWithTag(EditStationSheetTestTags.ARTWORK_FIELD).performTextClearance()
        composeRule.onNodeWithTag(EditStationSheetTestTags.SAVE_BUTTON).performClick()

        assertThat(saved?.favicon).isNull()
    }

    /** The field took any text starting `http://`, and refused `HTTP://` (StationUrlRulesFuzzTest). */
    @Test
    fun `the URL field takes the addresses the add-station field takes`() {
        var saved: Station? = null
        composeRule.setContent {
            SirTheme { EditStationSheet(station = station, onDismiss = {}, onSave = { saved = it }) }
        }
        val field = composeRule.onNodeWithTag(EditStationSheetTestTags.URL_FIELD)

        field.performTextClearance()
        field.performTextInput("https://xn--a.example/live")
        composeRule.onNodeWithTag(EditStationSheetTestTags.SAVE_BUTTON).assertIsNotEnabled()

        field.performTextClearance()
        field.performTextInput("HTTP://ICE.example/live")
        composeRule.onNodeWithTag(EditStationSheetTestTags.SAVE_BUTTON).performClick()

        assertThat(saved?.url).isEqualTo("HTTP://ICE.example/live")
    }

    @Test
    fun `a saved URL the rule now refuses still lets the station be renamed`() {
        var saved: Station? = null
        val old = station.copy(url = "http://ice.example/a b")
        composeRule.setContent {
            SirTheme { EditStationSheet(station = old, onDismiss = {}, onSave = { saved = it }) }
        }

        composeRule.onNodeWithTag(EditStationSheetTestTags.NAME_FIELD).performTextInput("!")
        composeRule.onNodeWithTag(EditStationSheetTestTags.SAVE_BUTTON).performClick()

        assertThat(saved?.url).isEqualTo(old.url)
    }
}
