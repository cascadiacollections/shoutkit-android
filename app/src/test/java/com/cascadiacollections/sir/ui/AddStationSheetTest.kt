package com.cascadiacollections.sir.ui

import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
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
class AddStationSheetTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun show(onAdd: (Station) -> Unit = {}) {
        composeRule.setContent {
            SirTheme { AddStationSheet(onDismiss = {}, onAdd = onAdd) }
        }
    }

    @Test
    fun `add is disabled until a URL is entered`() {
        show()

        composeRule.onNodeWithTag(AddStationSheetTestTags.ADD_BUTTON).assertIsNotEnabled()
    }

    @Test
    fun `an unusable URL disables add and says why`() {
        show()

        composeRule.onNodeWithTag(AddStationSheetTestTags.URL_FIELD).performTextInput("ftp://radio.example.com/a")

        composeRule.onNodeWithTag(AddStationSheetTestTags.ADD_BUTTON).assertIsNotEnabled()
        composeRule.onNodeWithText("Enter an http:// or https:// address").assertExists()
    }

    @Test
    fun `adding reports a station for the URL, with the name given`() {
        var added: Station? = null
        show(onAdd = { added = it })

        composeRule.onNodeWithTag(AddStationSheetTestTags.URL_FIELD).performTextInput("somafm.com/groovesalad.pls")
        composeRule.onNodeWithTag(AddStationSheetTestTags.NAME_FIELD).performTextInput("Groove Salad")
        composeRule.onNodeWithTag(AddStationSheetTestTags.ADD_BUTTON).assertIsEnabled().performClick()

        assertThat(added?.url).isEqualTo("https://somafm.com/groovesalad.pls")
        assertThat(added?.id).isEqualTo("imported:https://somafm.com/groovesalad.pls")
        assertThat(added?.name).isEqualTo("Groove Salad")
    }

    @Test
    fun `cancel adds nothing`() {
        var added: Station? = null
        var dismissed = false
        composeRule.setContent {
            SirTheme { AddStationSheet(onDismiss = { dismissed = true }, onAdd = { added = it }) }
        }

        composeRule.onNodeWithTag(AddStationSheetTestTags.URL_FIELD).performTextInput("https://radio.example.com/live")
        composeRule.onNodeWithTag(AddStationSheetTestTags.CANCEL_BUTTON).performClick()

        assertThat(dismissed).isEqualTo(true)
        assertThat(added).isNull()
    }
}
