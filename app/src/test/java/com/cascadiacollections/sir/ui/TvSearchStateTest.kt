package com.cascadiacollections.sir.ui

import androidx.compose.ui.test.junit4.v2.createComposeRule
import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.isEqualTo
import com.cascadiacollections.sir.core.model.Station
import java.io.IOException
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The TV home's search: what runs when Search is pressed, and what the row then shows. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TvSearchStateTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val station = Station(id = "kexp", name = "KEXP", url = "https://example.invalid/kexp")
    private val requests = mutableListOf<String>()
    private var online = false
    private lateinit var state: TvSearchState

    private fun setContent() {
        composeRule.setContent {
            state = rememberTvSearchState { query ->
                requests += query
                if (online) Result.success(listOf(station)) else Result.failure(IOException("offline"))
            }
        }
    }

    private fun submit(query: String) {
        composeRule.runOnIdle { state.submit(query) }
        composeRule.waitForIdle()
    }

    @Test
    fun `nothing is searched until a query is submitted`() {
        setContent()
        composeRule.waitForIdle()

        assertThat(requests).isEqualTo(emptyList<String>())
        assertThat(state.result).isEqualTo(TvSearch.Idle)
    }

    @Test
    fun `pressing Search again after a failure retries the same query`() {
        setContent()
        submit("kexp")
        assertThat(state.result).isEqualTo(TvSearch.Failed)

        online = true
        submit("kexp")

        assertThat(requests).containsExactly("kexp", "kexp")
        assertThat(state.result).isEqualTo(TvSearch.Loaded(listOf(station)))
    }

    @Test
    fun `coming back retries a failed search, and leaves a loaded one alone`() {
        setContent()
        submit("kexp")
        assertThat(state.result).isEqualTo(TvSearch.Failed)

        online = true
        composeRule.runOnIdle { state.retryFailed() }
        composeRule.waitForIdle()
        assertThat(state.result).isEqualTo(TvSearch.Loaded(listOf(station)))

        composeRule.runOnIdle { state.retryFailed() }
        composeRule.waitForIdle()
        assertThat(requests).containsExactly("kexp", "kexp")
    }
}
