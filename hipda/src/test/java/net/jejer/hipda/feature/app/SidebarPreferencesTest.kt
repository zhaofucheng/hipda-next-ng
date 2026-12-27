package net.jejer.hipda.feature.app

import android.app.Application
import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.test.runTest
import net.jejer.hipda.data.settings.AppSettings
import net.jejer.hipda.data.settings.DarkBackground
import net.jejer.hipda.data.settings.FakeSettingsRepository
import net.jejer.hipda.data.settings.LightBackground
import net.jejer.hipda.data.settings.StartupSettingsSnapshotStore
import net.jejer.hipda.data.settings.ThemeMode
import net.jejer.hipda.data.settings.WarmSettingsRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34], qualifiers = "w1280dp-h900dp-xhdpi")
class SidebarPreferencesTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun quickToggles_restoreCollapsedStateAndWriteThroughHost() {
        val harness = MultiPaneTestHarness(AppSettings(sidebarQuickTogglesExpanded = false))
        composeRule.setContent { harness.RenderRoot() }
        composeRule.onNodeWithText("虚拟刷新").assertDoesNotExist()
        composeRule.onNodeWithText("快捷开关").performClick()
        composeRule.onNodeWithText("虚拟刷新").assertIsDisplayed()
        assertTrue(harness.settingsRepo.settingsFlow.value.sidebarQuickTogglesExpanded)
        composeRule.onNodeWithText("快捷开关").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("虚拟刷新").assertDoesNotExist()
        assertFalse(harness.settingsRepo.settingsFlow.value.sidebarQuickTogglesExpanded)
    }

    @Test
    fun quickToggles_warmWriteIsAvailableOnColdStart() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val warm = WarmSettingsRepository(FakeSettingsRepository(), StartupSettingsSnapshotStore(context), backgroundScope)
        warm.setSidebarQuickTogglesExpanded(false)
        assertFalse(warm.settings.value.sidebarQuickTogglesExpanded)
        assertFalse(StartupSettingsSnapshotStore(context).read().sidebarQuickTogglesExpanded)
        warm.setSidebarQuickTogglesExpanded(true)
        assertTrue(StartupSettingsSnapshotStore(context).read().sidebarQuickTogglesExpanded)
    }

    @Test
    fun palette_showsOnlyEffectiveBackgroundChoices_andKeepsBothPreferences() {
        val harness = MultiPaneTestHarness(AppSettings(themeMode = ThemeMode.LIGHT))
        composeRule.setContent { harness.RenderRoot() }
        composeRule.onNodeWithContentDescription("主题调色盘").performClick()
        listOf("NG 经典", "标准", "纯白", "暖纸", "淡绿").forEach {
            composeRule.onNodeWithContentDescription(it).assertIsDisplayed()
        }
        composeRule.onNodeWithContentDescription("纯黑").assertDoesNotExist()
        composeRule.onNodeWithContentDescription("暖纸").performClick()
        composeRule.onNodeWithContentDescription("暖纸").assertIsSelected()
        assertEquals(LightBackground.WARM_PAPER, harness.settingsRepo.settingsFlow.value.lightBackground)
        composeRule.onNodeWithText("深色").performClick()
        composeRule.onNodeWithContentDescription("暖纸").assertDoesNotExist()
        listOf("深灰", "暗黑", "纯黑").forEach { composeRule.onNodeWithContentDescription(it).assertIsDisplayed() }
        composeRule.onNodeWithContentDescription("深灰").performClick()
        composeRule.onNodeWithContentDescription("深灰").assertIsSelected()
        assertEquals(DarkBackground.GRAY, harness.settingsRepo.settingsFlow.value.darkBackground)
        composeRule.onNodeWithText("墨水屏模式").performClick()
        composeRule.onNodeWithContentDescription("纯黑").assertDoesNotExist()
        composeRule.onNodeWithContentDescription("暖纸").assertDoesNotExist()
        composeRule.onNodeWithText("墨水屏模式").performClick()
        composeRule.onNodeWithText("浅色").performClick()
        composeRule.onNodeWithContentDescription("暖纸").assertIsSelected()
    }
}
