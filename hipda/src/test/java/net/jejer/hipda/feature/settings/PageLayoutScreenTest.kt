package net.jejer.hipda.feature.settings

import android.app.Application
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.dp
import net.jejer.hipda.data.settings.AppSettings
import net.jejer.hipda.data.settings.FakeSettingsRepository
import net.jejer.hipda.data.settings.ForumSwitchStyle
import net.jejer.hipda.data.settings.ScreenOrientationMode
import net.jejer.hipda.data.settings.ShellLayoutMode
import net.jejer.hipda.feature.common.SettingsGroup
import net.jejer.hipda.service.NotificationScheduler
import net.jejer.hipda.ui.designsystem.HiTheme
import net.jejer.hipda.ui.designsystem.glass.assertGlassSurfaceCountAtMost
import net.jejer.hipda.ui.shell.ShellHingeBoundsDp
import net.jejer.hipda.ui.shell.ShellPaneLayoutMode
import net.jejer.hipda.ui.shell.calculateShellPaneLayout
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class PageLayoutScreenTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun classifyAndRecommend_coverAllFormFactorsAndOrientedSnapshot() {
        val phone = DeviceWindowSnapshot(390f, 844f)
        val land = DeviceWindowSnapshot(844f, 390f)
        val fold = DeviceWindowSnapshot(744f, 820f)
        val tablet = DeviceWindowSnapshot(1120f, 760f)
        val hinge = DeviceWindowSnapshot(749f, 559f, ShellHingeBoundsDp(374f, 375f))

        assertEquals(DeviceFormFactor.PHONE_PORTRAIT, classifyDeviceFormFactor(phone))
        assertEquals(DeviceFormFactor.COMPACT_LANDSCAPE, classifyDeviceFormFactor(land))
        assertEquals(DeviceFormFactor.MEDIUM_FOLDABLE, classifyDeviceFormFactor(fold))
        assertEquals(DeviceFormFactor.WIDE_TABLET, classifyDeviceFormFactor(tablet))
        assertEquals(DeviceFormFactor.HINGE_FOLDED, classifyDeviceFormFactor(hinge))

        assertEquals(setOf(ShellLayoutMode.AUTO, ShellLayoutMode.SINGLE), recommendedLayoutModes(DeviceFormFactor.PHONE_PORTRAIT, 390f))
        assertEquals(setOf(ShellLayoutMode.AUTO, ShellLayoutMode.THREE_PANE), recommendedLayoutModes(DeviceFormFactor.COMPACT_LANDSCAPE, 844f))
        assertEquals(setOf(ShellLayoutMode.AUTO, ShellLayoutMode.SINGLE), recommendedLayoutModes(DeviceFormFactor.COMPACT_LANDSCAPE, 640f))
        assertEquals(setOf(ShellLayoutMode.AUTO), recommendedLayoutModes(DeviceFormFactor.HINGE_FOLDED, 749f))
        assertEquals(setOf(ShellLayoutMode.AUTO, ShellLayoutMode.THREE_PANE), recommendedLayoutModes(DeviceFormFactor.MEDIUM_FOLDABLE, 744f))
        assertEquals(setOf(ShellLayoutMode.AUTO, ShellLayoutMode.SIDEBAR_SINGLE), recommendedLayoutModes(DeviceFormFactor.MEDIUM_FOLDABLE, 640f))
        assertEquals(setOf(ShellLayoutMode.AUTO, ShellLayoutMode.THREE_PANE), recommendedLayoutModes(DeviceFormFactor.WIDE_TABLET, 1120f))

        val narrowThree = calculateShellPaneLayout(390f, 844f, layoutPreference = ShellLayoutMode.THREE_PANE)
        assertTrue(isLayoutFallback(ShellLayoutMode.THREE_PANE, narrowThree, hingePresent = false))
        assertFalse(isLayoutFallback(ShellLayoutMode.AUTO, narrowThree, hingePresent = false))

        val narrowSidebar = calculateShellPaneLayout(390f, 844f, layoutPreference = ShellLayoutMode.SIDEBAR_SINGLE)
        assertFalse(isLayoutFallback(ShellLayoutMode.SIDEBAR_SINGLE, narrowSidebar, hingePresent = false))

        val hingeLayout = calculateShellPaneLayout(749f, 559f, hinge.hingeBoundsDp, layoutPreference = ShellLayoutMode.SINGLE)
        assertTrue(isLayoutFallback(ShellLayoutMode.SINGLE, hingeLayout, hingePresent = true))
        assertEquals(ShellPaneLayoutMode.HingeTwoPane, hingeLayout.layoutMode)

        assertEquals(land, orientedSnapshotFor(phone, ScreenOrientationMode.LANDSCAPE))
        assertEquals(phone, orientedSnapshotFor(land, ScreenOrientationMode.PORTRAIT))
        assertEquals(hinge, orientedSnapshotFor(hinge, ScreenOrientationMode.LANDSCAPE))
    }

    @Test
    @Config(qualifiers = "w411dp-h891dp-xhdpi")
    fun pageLayoutScreen_directApplyRotatesPortraitPhoneForThreePaneAndRestoresOnAuto() {
        val repo = FakeSettingsRepository(AppSettings())
        val vm = SettingsViewModel(repo, NoOpNotificationScheduler(), NoOpCacheManager(), SettingsErrorLogStore { "" })
        compose.setContent {
            HiTheme {
                SettingsDetailPane(
                    group = SettingsGroup.PageLayout,
                    viewModel = vm,
                    onOpenSystemNotificationSettings = { true },
                    showBack = true,
                    onBack = {},
                    externalLinkOpener = { false },
                    blacklistContent = { _, _ -> },
                    contentPadding = PaddingValues(0.dp),
                )
            }
        }
        compose.waitForIdle()
        compose.assertGlassSurfaceCountAtMost(0)

        compose.onNodeWithText("当前形态与实时效果").assertIsDisplayed()
        compose.onNodeWithText("竖屏手机 / 窄窗口").assertIsDisplayed()

        // Selecting 侧栏单栏 applies immediately with a calm narrow-screen tip.
        compose.onNodeWithText("侧栏单栏").performScrollTo().performClick()
        compose.waitUntil(2_000) { repo.state.value.shellLayoutMode == ShellLayoutMode.SIDEBAR_SINGLE }
        assertEquals(ShellLayoutMode.SIDEBAR_SINGLE, repo.state.value.shellLayoutMode)
        compose.onNodeWithText("当前在窄屏下启用紧凑侧栏供直接体验", substring = true).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("仅单栏 / 铰链生效").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("当前布局已使用常驻左侧栏", substring = true).performScrollTo().assertIsDisplayed()

        // Selecting 三栏 on portrait phone switches orientation to LANDSCAPE so user experiences 3-pane immediately.
        compose.onNodeWithText("三栏").performScrollTo().performClick()
        compose.waitUntil(2_000) {
            repo.state.value.shellLayoutMode == ShellLayoutMode.THREE_PANE &&
                repo.state.value.screenOrientation == ScreenOrientationMode.LANDSCAPE
        }
        compose.onNodeWithText("已为你自动切换为横屏以直接体验三栏布局", substring = true).performScrollTo().assertIsDisplayed()

        // Returning to 自动适配 restores orientation to AUTO.
        compose.onNodeWithText("自动适配").performScrollTo().performClick()
        compose.waitUntil(2_000) {
            repo.state.value.shellLayoutMode == ShellLayoutMode.AUTO &&
                repo.state.value.screenOrientation == ScreenOrientationMode.AUTO
        }
    }

    @Test
    @Config(qualifiers = "w411dp-h891dp-xhdpi")
    fun pageLayoutScreen_forumSwitchCardsUpdateEffectivePillAndPersist() {
        val repo = FakeSettingsRepository(AppSettings(forumSwitchStyle = ForumSwitchStyle.SIDEBAR))
        val vm = SettingsViewModel(repo, NoOpNotificationScheduler(), NoOpCacheManager(), SettingsErrorLogStore { "" })
        compose.setContent {
            HiTheme {
                SettingsDetailPane(
                    group = SettingsGroup.PageLayout,
                    viewModel = vm,
                    onOpenSystemNotificationSettings = { true },
                    showBack = true,
                    onBack = {},
                    externalLinkOpener = { false },
                    blacklistContent = { _, _ -> },
                    contentPadding = PaddingValues(0.dp),
                )
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText("当前生效：单栏 · 侧边栏").assertIsDisplayed()
        compose.onNodeWithText("侧边栏").performScrollTo().assertIsSelected()
        compose.onNodeWithText("标签行").assertIsNotSelected().performClick()
        compose.waitUntil(2_000) { repo.state.value.forumSwitchStyle == ForumSwitchStyle.TABS }
        compose.onNodeWithText("标签行").assertIsSelected()
        compose.onNodeWithText("当前生效：单栏 · 标签行").performScrollTo().assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w411dp-h891dp-xhdpi")
    fun viewModel_remembersAutoOrientationRestoreAcrossReentryAndRespectsManualOverride() {
        val repo = FakeSettingsRepository(AppSettings(screenOrientation = ScreenOrientationMode.PORTRAIT))
        val vm = SettingsViewModel(repo, NoOpNotificationScheduler(), NoOpCacheManager(), SettingsErrorLogStore { "" })
        compose.setContent {
            HiTheme {
                SettingsDetailPane(
                    group = SettingsGroup.PageLayout,
                    viewModel = vm,
                    onOpenSystemNotificationSettings = { true },
                    showBack = true,
                    onBack = {},
                    externalLinkOpener = { false },
                    blacklistContent = { _, _ -> },
                    contentPadding = PaddingValues(0.dp),
                )
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText("当前屏幕方向已锁定为竖屏", substring = true).assertIsDisplayed()

        // Selecting THREE_PANE records PORTRAIT and switches to LANDSCAPE.
        vm.applyShellLayoutMode(ShellLayoutMode.THREE_PANE, canRotateToThreePane = true)
        compose.waitUntil(2_000) {
            repo.state.value.screenOrientation == ScreenOrientationMode.LANDSCAPE &&
                vm.uiState.value.autoSwitchedLandscapeForThreePane
        }
        // Switching back to AUTO restores the original PORTRAIT orientation.
        vm.applyShellLayoutMode(ShellLayoutMode.AUTO, canRotateToThreePane = true)
        compose.waitUntil(2_000) {
            repo.state.value.screenOrientation == ScreenOrientationMode.PORTRAIT &&
                !vm.uiState.value.autoSwitchedLandscapeForThreePane
        }

        // Manual orientation selection clears auto-restore tracking so switching layout won't overwrite it.
        vm.applyShellLayoutMode(ShellLayoutMode.THREE_PANE, canRotateToThreePane = true)
        compose.waitUntil(2_000) { vm.uiState.value.autoSwitchedLandscapeForThreePane }
        vm.setScreenOrientation(ScreenOrientationMode.LANDSCAPE)
        compose.waitUntil(2_000) { !vm.uiState.value.autoSwitchedLandscapeForThreePane }
        vm.applyShellLayoutMode(ShellLayoutMode.AUTO, canRotateToThreePane = true)
        compose.waitUntil(2_000) { repo.state.value.shellLayoutMode == ShellLayoutMode.AUTO }
        assertEquals(ScreenOrientationMode.LANDSCAPE, repo.state.value.screenOrientation)
    }

    @Test
    @Config(qualifiers = "w340dp-h800dp-xhdpi", fontScale = 1.3f)
    fun pageLayoutScreen_narrowLargeText_rendersWithoutClipping() {
        val repo = FakeSettingsRepository(AppSettings())
        val vm = SettingsViewModel(repo, NoOpNotificationScheduler(), NoOpCacheManager(), SettingsErrorLogStore { "" })
        compose.setContent {
            HiTheme {
                SettingsDetailPane(
                    group = SettingsGroup.PageLayout,
                    viewModel = vm,
                    onOpenSystemNotificationSettings = { true },
                    showBack = true,
                    onBack = {},
                    externalLinkOpener = { false },
                    blacklistContent = { _, _ -> },
                    contentPadding = PaddingValues(0.dp),
                )
            }
        }
        compose.waitForIdle()
        val rootBounds = compose.onRoot().fetchSemanticsNode().boundsInRoot
        listOf("当前形态与实时效果", "选择页面布局", "自动适配", "单栏", "侧栏单栏", "三栏", "版块切换", "侧边栏", "标签行").forEach { label ->
            val bounds = compose.onNodeWithText(label).performScrollTo().assertIsDisplayed().fetchSemanticsNode().boundsInRoot
            assertTrue("$label 不得越出 340dp 边界: $bounds vs $rootBounds", bounds.right <= rootBounds.right + 1f)
        }
        compose.onNodeWithText("侧栏单栏").performScrollTo().performClick()
        compose.waitUntil(2_000) { repo.state.value.shellLayoutMode == ShellLayoutMode.SIDEBAR_SINGLE }
        compose.onNodeWithText("窗口空间不足，当前使用单栏。").performScrollTo().assertIsDisplayed()
    }

    private class NoOpNotificationScheduler : NotificationScheduler {
        override fun syncSchedule(notificationsEnabled: Boolean) {}
        override suspend fun syncFromSettings() {}
        override fun schedule() {}
        override fun cancel() {}
    }

    private class NoOpCacheManager : SettingsCacheManager {
        override suspend fun getImageCacheSizeBytes(): Long = 0L
        override suspend fun clearImageCache(): Long = 0L
        override suspend fun clearWebCache(): Long = 0L
    }
}
