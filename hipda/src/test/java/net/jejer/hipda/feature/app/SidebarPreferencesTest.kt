package net.jejer.hipda.feature.app

import android.app.Application
import android.content.Context
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.test.runTest
import net.jejer.hipda.data.settings.AppSettings
import net.jejer.hipda.data.settings.DarkBackground
import net.jejer.hipda.data.settings.FakeSettingsRepository
import net.jejer.hipda.data.settings.LightBackground
import net.jejer.hipda.data.settings.StartupSettingsSnapshotStore
import net.jejer.hipda.data.settings.ThemeMode
import net.jejer.hipda.data.settings.WarmSettingsRepository
import net.jejer.hipda.ui.designsystem.HiColorPresets
import net.jejer.hipda.ui.shell.HiShellTestTags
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
        composeRule.onNodeWithText("悬浮刷新").assertDoesNotExist()
        composeRule.onNodeWithContentDescription("墨水屏模式").assertDoesNotExist()
        composeRule.onNodeWithText("快捷开关").performClick()
        composeRule.onNodeWithText("悬浮刷新").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("墨水屏模式").assertIsDisplayed()
        assertTrue(harness.settingsRepo.settingsFlow.value.sidebarQuickTogglesExpanded)
        composeRule.onNodeWithText("快捷开关").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("悬浮刷新").assertDoesNotExist()
        composeRule.onNodeWithContentDescription("墨水屏模式").assertDoesNotExist()
        assertFalse(harness.settingsRepo.settingsFlow.value.sidebarQuickTogglesExpanded)
    }

    @Test
    @Config(qualifiers = "w840dp-h600dp-xhdpi")
    fun quickToggles_minWidthSidebar_eInkSwitchFitsAndOnlyChangesEInk() {
        val initial = AppSettings(themeMode = ThemeMode.DARK, showAvatars = false)
        val harness = MultiPaneTestHarness(initial)
        composeRule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = 1.25f)) {
                harness.RenderRoot()
            }
        }
        composeRule.onNodeWithText("显示头像").assertDoesNotExist()
        val label = composeRule.onNodeWithText("墨水屏", useUnmergedTree = true).assertIsDisplayed().fetchSemanticsNode()
        val layouts = mutableListOf<TextLayoutResult>()
        label.config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
        assertFalse("176dp 侧栏放大字体后应完整显示墨水屏标签", layouts.single().isLineEllipsized(0))

        val toggle = composeRule.onNodeWithContentDescription("墨水屏模式")
        toggle.assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch)).assertIsOff().performClick()
        toggle.assertIsOn()
        composeRule.onNodeWithText("已开启墨水屏模式", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("墨水屏模式已开启").assertDoesNotExist()
        assertEquals(initial.copy(eInkModeEnabled = true), harness.settingsRepo.settingsFlow.value)

        toggle.performClick()
        toggle.assertIsOff()
        composeRule.onNodeWithText("已关闭墨水屏模式", substring = true).assertIsDisplayed()
        assertEquals(initial, harness.settingsRepo.settingsFlow.value)
    }

    @Test
    @Config(qualifiers = "w411dp-h891dp-xhdpi")
    fun quickToggles_modalDrawer_staysOpenAndTracksEInkPreference() {
        val initial = AppSettings(eInkModeEnabled = true, showAvatars = true)
        val harness = MultiPaneTestHarness(initial)
        composeRule.setContent { harness.RenderRoot() }
        composeRule.onNodeWithContentDescription("展开侧栏", substring = true).performClick()
        composeRule.onNodeWithText("显示头像").assertDoesNotExist()
        val toggle = composeRule.onNodeWithContentDescription("墨水屏模式")
        toggle.assertIsDisplayed().assertIsOn().performClick()
        composeRule.onNodeWithTag(HiShellTestTags.SidebarModalDrawer).assertIsDisplayed()
        toggle.assertIsOff()
        assertEquals(initial.copy(eInkModeEnabled = false), harness.settingsRepo.settingsFlow.value)

        composeRule.runOnIdle { harness.settingsRepo.updateSettings { it.copy(eInkModeEnabled = true) } }
        toggle.assertIsDisplayed().assertIsOn()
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
        composeRule.onNodeWithText("跟随壁纸").performClick()
        composeRule.onNodeWithText("跟随壁纸").assertIsSelected().performClick()
        composeRule.onNodeWithContentDescription(HiColorPresets.Brand.label).assertIsNotSelected()
        composeRule.onNodeWithContentDescription(HiColorPresets.Red.label).performClick()
        composeRule.onNodeWithContentDescription(HiColorPresets.Red.label).assertIsSelected()
        composeRule.onNodeWithText("跟随壁纸").assertIsNotSelected()
        composeRule.onNodeWithText("系统栏着色").performClick()
        composeRule.onNodeWithText("系统栏着色").assertIsOn()
        composeRule.onNodeWithText("墨水屏模式").performClick()
        composeRule.onNodeWithContentDescription("纯黑").assertDoesNotExist()
        composeRule.onNodeWithContentDescription("暖纸").assertDoesNotExist()
        composeRule.onNodeWithText("跟随系统").assertDoesNotExist()
        composeRule.onNodeWithText("跟随壁纸").assertDoesNotExist()
        composeRule.onNodeWithContentDescription(HiColorPresets.Red.label).assertDoesNotExist()
        composeRule.onNodeWithText("系统栏着色").assertDoesNotExist()
        composeRule.onNodeWithText("完成").assertIsDisplayed()
        composeRule.onNodeWithText("墨水屏模式").performClick()
        composeRule.onNodeWithText("深色").assertIsSelected()
        composeRule.onNodeWithContentDescription("深灰").assertIsSelected()
        composeRule.onNodeWithContentDescription(HiColorPresets.Red.label).assertIsSelected()
        composeRule.onNodeWithText("系统栏着色").assertIsOn()
        composeRule.onNodeWithText("浅色").performClick()
        composeRule.onNodeWithContentDescription("暖纸").assertIsSelected()
    }
}
