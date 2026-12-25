package com.cascadiacollections.sir.ui

import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import assertk.assertThat
import assertk.assertions.isEqualTo
import com.cascadiacollections.sir.ui.theme.SirTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The "Removed" snackbar behind "Hide from Recently Played" on the listen tab, and its Undo. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h762dp")
class OfferUndoTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val host = SnackbarHostState()
    private lateinit var scope: CoroutineScope
    private var undone = 0

    private fun setContent() {
        composeRule.setContent {
            SirTheme {
                scope = rememberCoroutineScope()
                SnackbarHost(host)
            }
        }
    }

    private fun offer(message: String = "Removed") {
        composeRule.runOnIdle {
            scope.launch { host.offerUndo(message = message, undoLabel = "Undo", onUndo = { undone++ }) }
        }
    }

    @Test
    fun `taking the undo calls back`() {
        setContent()
        offer()

        composeRule.onNodeWithText("Removed").assertIsDisplayed()
        composeRule.onNodeWithText("Undo").performClick()
        composeRule.waitForIdle()

        assertThat(undone).isEqualTo(1)
    }

    @Test
    fun `a second offer replaces the first, which is then not undone`() {
        setContent()
        offer("First")
        composeRule.onNodeWithText("First").assertIsDisplayed()

        offer("Second")
        composeRule.onNodeWithText("Second").assertIsDisplayed()
        composeRule.onNodeWithText("First").assertDoesNotExist()
        assertThat(undone).isEqualTo(0)

        composeRule.onNodeWithText("Undo").performClick()
        composeRule.waitForIdle()
        assertThat(undone).isEqualTo(1)
    }
}
