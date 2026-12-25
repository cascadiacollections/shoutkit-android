package com.cascadiacollections.sir.ui

import android.content.Context
import android.provider.Settings
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.cascadiacollections.sir.CastFeatureManager
import com.cascadiacollections.sir.CastModuleState
import com.cascadiacollections.sir.core.persistence.SettingsRepository
import com.cascadiacollections.sir.ui.theme.SirTheme
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Settings while Chromecast support downloads: the row says so, with a loader only if it can move. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SettingsCastDownloadRowTest {

    @get:Rule
    val composeRule = createComposeRule()

    // The equalizer's sliders are determinate; only the loading indicator is not.
    private val isLoader =
        SemanticsMatcher.expectValue(SemanticsProperties.ProgressBarRangeInfo, ProgressBarRangeInfo.Indeterminate)

    private fun setContent() {
        val castManager = mockk<CastFeatureManager>(relaxed = true) {
            every { moduleState } returns MutableStateFlow(CastModuleState.Installing(progress = 0.4f))
        }
        composeRule.setContent {
            SirTheme {
                SettingsContent(
                    settingsRepository = SettingsRepository(RuntimeEnvironment.getApplication()),
                    castFeatureManager = castManager
                )
            }
        }
        composeRule.waitForIdle()
    }

    @Test
    fun `the download row shows its progress and a loader`() {
        setContent()

        composeRule.onNode(hasText("Downloading Chromecast support… 40%", substring = true)).performScrollTo()
        composeRule.onAllNodes(isLoader).assertCountEquals(1)
    }

    @Test
    fun `the download row keeps its words and drops the loader when the system removes animations`() {
        val resolver = ApplicationProvider.getApplicationContext<Context>().contentResolver
        Settings.Global.putFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
        try {
            setContent()

            composeRule.onNode(hasText("Downloading Chromecast support… 40%", substring = true)).performScrollTo()
            composeRule.onAllNodes(isLoader).assertCountEquals(0)
        } finally {
            Settings.Global.putFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
        }
    }
}
