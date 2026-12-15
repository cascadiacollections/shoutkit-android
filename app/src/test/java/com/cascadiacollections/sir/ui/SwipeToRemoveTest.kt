package com.cascadiacollections.sir.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.unit.dp
import assertk.assertThat
import assertk.assertions.isEqualTo
import com.cascadiacollections.sir.ui.theme.SirTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SwipeToRemoveTest {

    @get:Rule
    val composeRule = createComposeRule()

    private var removed = 0

    private companion object {
        const val ROW = "row"
    }

    private fun setRow() {
        composeRule.setContent {
            SirTheme {
                SwipeToRemove(
                    enabled = true,
                    onRemove = { removed++ },
                    modifier = Modifier.fillMaxWidth().testTag(ROW)
                ) {
                    Text("Station A", Modifier.fillMaxWidth().height(56.dp))
                }
            }
        }
    }

    @Test
    fun `a row at rest draws no delete backdrop`() {
        setRow()

        composeRule.onNodeWithText("Station A").assertIsDisplayed()
        composeRule.onNodeWithTag(SWIPE_TO_REMOVE_BACKDROP_TAG).assertDoesNotExist()
    }

    @Test
    fun `the delete backdrop shows while the row is being swiped`() {
        setRow()

        composeRule.onNodeWithTag(ROW).performTouchInput {
            down(center)
            moveBy(Offset(width / 4f, 0f))
            moveBy(Offset(width / 8f, 0f))
        }

        composeRule.onNodeWithTag(SWIPE_TO_REMOVE_BACKDROP_TAG).assertExists()
        assertThat(removed).isEqualTo(0)
    }

    @Test
    fun `a swipe that is let go early settles back without a backdrop`() {
        setRow()

        composeRule.onNodeWithTag(ROW).performTouchInput {
            down(center)
            moveBy(Offset(width / 20f, 0f))
            up()
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag(SWIPE_TO_REMOVE_BACKDROP_TAG).assertDoesNotExist()
        assertThat(removed).isEqualTo(0)
    }

    @Test
    fun `a full swipe removes the row once`() {
        setRow()

        composeRule.onNodeWithTag(ROW).performTouchInput { swipeLeft() }
        composeRule.waitForIdle()

        assertThat(removed).isEqualTo(1)
    }
}
