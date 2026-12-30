package net.jejer.hipda.feature.app

import android.app.Application
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import kotlinx.coroutines.flow.flowOf
import net.jejer.hipda.data.settings.AppSettings
import net.jejer.hipda.data.settings.ForumSwitchStyle
import net.jejer.hipda.feature.common.ForumListSource
import net.jejer.hipda.feature.common.LoginOverlayMode
import net.jejer.hipda.feature.common.ThreadNavArgs
import net.jejer.hipda.ui.shell.HiShellTestTags
import net.jejer.hipda.ui.shell.ShellDestination
import net.jejer.hipda.ui.shell.ShellPaneLayoutMode
import net.jejer.hipda.ui.shell.ShellSidebarEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * E3 验收项 2（全形态返回栈 5 级优先级）、验收项 3（R-E0 R2-S3 反例 B）与 R-E3 S2（真实 `OnBackPressedDispatcher` 优先级）。
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class MultiPaneBackStackTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun reselectHistory_returnsToCoveredListOnlyInSidebarSinglePane() {
        val vm = NextAppHostViewModel()
        vm.selectSidebarEntry(ShellSidebarEntry.History)
        vm.openThread(ThreadNavArgs("101", fid = 2))
        vm.selectSidebarEntry(ShellSidebarEntry.History, ShellPaneLayoutMode.CompactThreePane)
        assertEquals("101", vm.state.value.selectedThread?.tid)
        vm.selectSidebarEntry(ShellSidebarEntry.History, ShellPaneLayoutMode.SidebarSinglePane)
        assertNull(vm.state.value.selectedThread)
        assertEquals(ShellSidebarEntry.History, vm.state.value.selectedSidebarEntry)
    }

    @Test
    fun shortcuts_preserveForumAndThreadAcrossManageReorderAndUpdateFeedback() {
        val vm = NextAppHostViewModel()
        vm.syncDefaultForum(listOf(6, 2, 7))
        val root = ThreadNavArgs("11111", "彩色标题", titleColor = "#336699")
        vm.openThread(root)
        vm.openManageForums()
        vm.openManageForums()
        vm.syncDefaultForum(listOf(2, 6, 7))
        assertEquals(ForumListSource.Forum(6), vm.state.value.activeForumSource)
        assertEquals(listOf(DetailDrilldownEntry.ManageForums), vm.state.value.detailDrilldownStack)
        vm.handleBack(ShellPaneLayoutMode.SinglePane)
        assertEquals(root.titleColor, vm.state.value.visibleThread?.titleColor)
        val update = ThreadNavArgs("3482118", openFirstFloor = true)
        vm.openThreadInDetail(update)
        vm.openThreadInDetail(update)
        assertEquals(1, vm.state.value.detailDrilldownStack.size)
        assertTrue(vm.state.value.visibleThread!!.openFirstFloor)
        vm.handleBack(ShellPaneLayoutMode.SinglePane)
        assertEquals(root.tid, vm.state.value.visibleThread?.tid)
        vm.syncDefaultForum(listOf(7, 2))
        assertEquals(ForumListSource.Forum(7), vm.state.value.activeForumSource)
        vm.syncDefaultForum(emptyList())
        assertEquals(ForumListSource.Forum(NextAppState.DEFAULT_FORUM_FID), vm.state.value.activeForumSource)
    }

    @Test
    fun pureBackPriority_fiveForumsAndFiveThreads_firstBackClearsDetail_secondBackPassesToSystem() {
        val vm = NextAppHostViewModel()
        listOf(6, 7, 62, 12, 6).forEach { fid -> vm.selectSidebarEntry(ShellSidebarEntry.Forum(fid)) }
        listOf("6001", "6002", "6003", "6004", "6005").forEach { tid ->
            vm.openThread(ThreadNavArgs(tid, "标题 $tid", 6))
        }
        assertEquals("6005", vm.state.value.selectedThread?.tid)

        assertTrue(vm.handleBack(ShellPaneLayoutMode.CompactThreePane))
        assertNull(vm.state.value.selectedThread)
        assertEquals(ForumListSource.Forum(6), vm.state.value.activeForumSource)

        for (mode in ShellPaneLayoutMode.entries) {
            assertFalse(vm.handleBack(mode))
            assertEquals(ForumListSource.Forum(6), vm.state.value.activeForumSource)
            assertEquals(ShellSidebarEntry.Forum(6), vm.state.value.selectedSidebarEntry)
        }
    }

    @Test
    fun hotDay_isSeparateFromDiscoveryAndSurvivesReturningFromMessages() {
        val vm = NextAppHostViewModel()
        vm.syncDefaultForum(listOf(6))
        vm.selectSidebarEntry(ShellSidebarEntry.HotDay)
        assertEquals(ForumListSource.HotDay, vm.state.value.activeForumSource)
        assertEquals(2, vm.state.value.activeForumSource.fid)
        vm.openThread(ThreadNavArgs("101", fid = 2))
        assertTrue(vm.handleBack(ShellPaneLayoutMode.SinglePane))
        assertEquals(ShellSidebarEntry.HotDay, vm.state.value.selectedSidebarEntry)
        vm.selectDestination(ShellDestination.Messages)
        val saved = with(NextAppStateSaver) {
            androidx.compose.runtime.saveable.SaverScope { true }.save(vm.state.value)
        }
        val restored = requireNotNull(NextAppStateSaver.restore(requireNotNull(saved)))
        assertEquals(ForumListSource.HotDay, restored.activeForumSource)
        vm.selectDestination(ShellDestination.Forum)
        assertEquals(ShellSidebarEntry.HotDay, vm.state.value.selectedSidebarEntry)
        assertEquals(3, listOf(ForumListSource.HotDay, ForumListSource.TodayNew, ForumListSource.Forum(2)).map(::forumSaveableKey).distinct().size)
        assertTrue(vm.handleBack(ShellPaneLayoutMode.SinglePane))
        assertEquals(ShellSidebarEntry.Forum(6), vm.state.value.selectedSidebarEntry)
    }

    @Test
    fun hinge_settingsMenuStillShowsExternalProfile() {
        val state = NextAppState(
            selectedDestination = ShellDestination.Mine,
            selectedSidebarEntry = ShellSidebarEntry.Settings,
            hingeShowingMineMenu = true,
            detailDrilldownStack = listOf(DetailDrilldownEntry.UserProfile("123", "用户")),
        )
        assertEquals(HingeRightPaneRole.DetailDrilldown, resolveHingeTwoPaneRoles(state).right)
        val previous = applyMultiPaneBackAction(state, MultiPaneBackAction.PopDetailDrilldown)
        assertEquals(HingeRightPaneRole.EmptyPlaceholder, resolveHingeTwoPaneRoles(previous).right)
    }

    @Test
    fun forumRoot_backRespectsTabSelection_andTodayNewStillReturnsToDefault() {
        val vm = NextAppHostViewModel()
        vm.selectForumSource(ForumListSource.Forum(7))
        assertFalse(vm.handleBack(ShellPaneLayoutMode.SinglePane))
        assertEquals(ShellSidebarEntry.Forum(7), vm.state.value.selectedSidebarEntry)
        vm.selectForumSource(ForumListSource.TodayNew)
        assertTrue(vm.handleBack(ShellPaneLayoutMode.SinglePane))
        assertEquals(ShellSidebarEntry.Forum(2), vm.state.value.selectedSidebarEntry)
    }

    @Test
    fun pureBackPriority_allFiveLevels_executedInExactSpecOrder() {
        val vm = NextAppHostViewModel()
        vm.selectSidebarEntry(ShellSidebarEntry.Notify)
        vm.openThread(ThreadNavArgs("2001", "提醒主帖", 2))
        vm.pushUserProfile("88", "测试作者")
        vm.pushUserProfile("99", "二级用户")
        vm.toggleFullScreenReading()
        vm.openLoginOverlay(LoginOverlayMode.Login)

        // 优先级 1：关顶层浮层
        assertEquals(MultiPaneBackAction.CloseLoginOverlay, resolveMultiPaneBackAction(vm.state.value, ShellPaneLayoutMode.ExpandedThreePane))
        assertTrue(vm.handleBack(ShellPaneLayoutMode.ExpandedThreePane))
        assertNull(vm.state.value.loginOverlayMode)

        // 当前是全屏资料页，先退出全屏，保留资料页和底层帖子。
        assertTrue(vm.state.value.isFullScreenReading)
        assertNull(vm.state.value.visibleThread)
        val profiles = vm.state.value.detailDrilldownStack
        assertEquals(MultiPaneBackAction.ExitFullScreen, resolveMultiPaneBackAction(vm.state.value, ShellPaneLayoutMode.ExpandedThreePane))
        assertTrue(vm.handleBack(ShellPaneLayoutMode.ExpandedThreePane))
        assertFalse(vm.state.value.isFullScreenReading)
        assertEquals(profiles, vm.state.value.detailDrilldownStack)
        assertEquals("2001", vm.state.value.selectedThread?.tid)

        // 优先级 3：逐级弹右栏下钻栈
        assertTrue(vm.handleBack(ShellPaneLayoutMode.ExpandedThreePane))
        assertEquals(listOf(DetailDrilldownEntry.UserProfile("88", "测试作者")), vm.state.value.detailDrilldownStack)
        assertTrue(vm.handleBack(ShellPaneLayoutMode.ExpandedThreePane))
        assertTrue(vm.state.value.detailDrilldownStack.isEmpty())
        assertEquals("2001", vm.state.value.selectedThread?.tid)

        // 优先级 4：清空右栏根帖子回占位
        assertTrue(vm.handleBack(ShellPaneLayoutMode.ExpandedThreePane))
        assertNull(vm.state.value.selectedThread)
        assertEquals(ShellSidebarEntry.Notify, vm.state.value.selectedSidebarEntry)

        // 优先级 5：非默认入口回默认论坛，再按交还系统
        assertTrue(vm.handleBack(ShellPaneLayoutMode.ExpandedThreePane))
        assertEquals(ShellSidebarEntry.Forum(2), vm.state.value.selectedSidebarEntry)
        assertFalse(vm.handleBack(ShellPaneLayoutMode.ExpandedThreePane))
    }

    @Test
    @Config(qualifiers = "w933dp-h696dp-xhdpi")
    fun fullScreenRootThread_oneSystemBackClosesThreadAndRestoresList() {
        val harness = MultiPaneTestHarness()
        val vm = harness.hostViewModel
        var dispatcher: OnBackPressedDispatcher? = null
        composeRule.setContent {
            dispatcher = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
            harness.RenderRoot()
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("测试帖子标题 1001").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithContentDescription("全屏阅读").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithContentDescription("显示列表").assertIsDisplayed()
        assertTrue(vm.state.value.isFullScreenReading)
        assertEquals("1001", vm.state.value.visibleThread?.tid)
        assertEquals(MultiPaneBackAction.CloseDetailThread, resolveMultiPaneBackAction(vm.state.value, ShellPaneLayoutMode.ExpandedThreePane))

        composeRule.runOnIdle { requireNotNull(dispatcher).onBackPressed() }
        composeRule.waitForIdle()
        assertNull(vm.state.value.selectedThread)
        assertFalse(vm.state.value.isFullScreenReading)
        composeRule.onNodeWithText("测试帖子标题 1001").assertIsDisplayed()
        composeRule.onNodeWithText("选一篇帖子开始阅读").assertIsDisplayed()
    }

    @Test
    fun fullScreenThreadAToB_oneBackReturnsToThreadA() {
        val vm = NextAppHostViewModel()
        val mode = ShellPaneLayoutMode.ExpandedThreePane
        vm.openThread(ThreadNavArgs("1001", "来源帖", 2))
        vm.toggleFullScreenReading()
        val source = requireNotNull(vm.state.value.visibleThread)
        vm.openThreadInDetail(ThreadNavArgs("1002", "关联帖", 2))
        assertTrue(vm.state.value.isFullScreenReading)
        assertEquals("1002", vm.state.value.visibleThread?.tid)
        assertEquals(MultiPaneBackAction.PopDetailDrilldown, resolveMultiPaneBackAction(vm.state.value, mode))

        assertTrue(vm.handleBack(mode))
        assertEquals(source, vm.state.value.selectedThread)
        assertEquals(source, vm.state.value.visibleThread)
        assertTrue(vm.state.value.detailDrilldownStack.isEmpty())
    }

    @Test
    fun hingeTwoPane_settingsAndMineSubList_demoteCorrectlyOnBack() {
        val vm = NextAppHostViewModel()
        vm.selectSidebarEntry(ShellSidebarEntry.Settings)
        val settingsRoles = resolveHingeTwoPaneRoles(vm.state.value)
        assertEquals(HingeLeftPaneRole.SettingsGroups, settingsRoles.left)
        assertEquals(HingeRightPaneRole.SettingsDetail, settingsRoles.right)

        assertTrue(vm.handleBack(ShellPaneLayoutMode.HingeTwoPane))
        val afterSettingsBack = resolveHingeTwoPaneRoles(vm.state.value)
        assertEquals(HingeLeftPaneRole.MineMenu, afterSettingsBack.left)
        assertEquals(HingeRightPaneRole.EmptyPlaceholder, afterSettingsBack.right)

        vm.selectSidebarEntry(ShellSidebarEntry.History)
        vm.openThread(ThreadNavArgs("3001", "历史帖子", 2))
        val promoted = resolveHingeTwoPaneRoles(vm.state.value)
        assertEquals(HingeLeftPaneRole.PromotedMineSubList, promoted.left)
        assertEquals(HingeRightPaneRole.ThreadDetail, promoted.right)
        assertEquals(ShellSidebarEntry.History, promoted.mineSubEntry)

        assertTrue(vm.handleBack(ShellPaneLayoutMode.HingeTwoPane))
        val demoted = resolveHingeTwoPaneRoles(vm.state.value)
        assertEquals(HingeLeftPaneRole.MineMenu, demoted.left)
        assertEquals(HingeRightPaneRole.MineSubList, demoted.right)
        assertEquals(ShellSidebarEntry.History, demoted.mineSubEntry)
    }

    @Test
    @Config(qualifiers = "w640dp-h1024dp-xhdpi")
    fun sidebarSinglePane_640dp_clickingLeftEntryClearsDetailAndDrilldown() {
        val harness = MultiPaneTestHarness()
        composeRule.setContent { harness.RenderRoot() }
        composeRule.waitForIdle()

        composeRule.onNodeWithText("测试帖子标题 1001").performClick()
        composeRule.waitForIdle()
        composeRule.runOnIdle { harness.hostViewModel.pushUserProfile("1", "楼层作者1") }
        composeRule.waitForIdle()
        assertEquals(1, harness.hostViewModel.state.value.detailDrilldownStack.size)

        composeRule.onNodeWithTag(HiShellTestTags.sidebarEntry(ShellSidebarEntry.Forum(6))).performClick()
        composeRule.waitForIdle()

        assertNull("600–679dp 点左栏入口必须清空 selectedThread", harness.hostViewModel.state.value.selectedThread)
        assertTrue("600–679dp 点左栏入口必须清空下钻栈", harness.hostViewModel.state.value.detailDrilldownStack.isEmpty())
        assertEquals(ForumListSource.Forum(6), harness.hostViewModel.state.value.activeForumSource)
        composeRule.onNodeWithText("测试帖子标题 6001").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w749dp-h559dp-xhdpi")
    fun rE0S3_openThreadThenSwitchForumOrTodayNew_clearsRightPaneAndClearsOldViewModelStore() {
        val harness = MultiPaneTestHarness()
        composeRule.setContent { harness.RenderRoot() }
        composeRule.waitForIdle()

        composeRule.onNodeWithText("测试帖子标题 1001").performClick()
        composeRule.waitForIdle()
        assertEquals(1, harness.createdDetailVms.size)
        val firstVm = harness.createdDetailVms[0]
        assertTrue(harness.clearedDetailVms.isEmpty())

        composeRule.onNodeWithTag(HiShellTestTags.sidebarEntry(ShellSidebarEntry.Forum(6))).performClick()
        composeRule.waitForIdle()

        assertNull("切版块后右栏必须清空", harness.hostViewModel.state.value.selectedThread)
        composeRule.onNodeWithText("选一篇帖子开始阅读").assertIsDisplayed()
        assertTrue("旧帖 ThreadDetailViewModel 必须被 clear()", firstVm in harness.clearedDetailVms)

        composeRule.onNodeWithText("测试帖子标题 6001").performClick()
        composeRule.waitForIdle()
        assertEquals(2, harness.createdDetailVms.size)
        val secondVm = harness.createdDetailVms[1]

        composeRule.onNodeWithTag(HiShellTestTags.sidebarEntry(ShellSidebarEntry.TodayNew)).performClick()
        composeRule.waitForIdle()

        assertNull("切今日新帖后右栏必须清空", harness.hostViewModel.state.value.selectedThread)
        assertEquals(ForumListSource.TodayNew, harness.hostViewModel.state.value.activeForumSource)
        assertTrue("切今日新帖必须 clear() 旧帖 ViewModelStore", secondVm in harness.clearedDetailVms)
    }

    @Test
    @Config(qualifiers = "w749dp-h559dp-xhdpi")
    fun rE0S3_hingeTwoPane_openThreadThenSwitchTopForumTab_clearsRightPaneAndOldStore() {
        val hingeInfo = verticalHingeLayoutInfo(leftDp = 371f, rightDp = 378f, heightDp = 559f, density = 2f, isSeparating = true)
        withWindowLayoutFlow(flowOf(hingeInfo)) {
            val harness = MultiPaneTestHarness(initialSettings = AppSettings(forumSwitchStyle = ForumSwitchStyle.TABS))
            composeRule.setContent { harness.RenderRoot() }
            composeRule.waitForIdle()

            composeRule.onNodeWithText("测试帖子标题 1001").performClick()
            composeRule.waitForIdle()
            val openedVm = harness.createdDetailVms.single()
            assertNotNull(harness.hostViewModel.state.value.selectedThread)

            composeRule.onNodeWithText("新帖").performClick()
            composeRule.waitForIdle()

            assertEquals(ForumListSource.TodayNew, harness.hostViewModel.state.value.activeForumSource)
            assertNull("铰链顶栏切版块必须清空右栏", harness.hostViewModel.state.value.selectedThread)
            assertTrue("铰链顶栏切版块必须触发旧帖 ViewModelStore.clear()", openedVm in harness.clearedDetailVms)
        }
    }

    /** 闭合 R-E3 S2：通过真实宿主 `OnBackPressedDispatcher.onBackPressed()` 验证优先级 1（240dp 浮层侧栏）先于右栏帖子关闭。 */
    @Test
    @Config(qualifiers = "w749dp-h559dp-xhdpi")
    fun s2_modalDrawerOverlay_priority1_dismissesViaRealSystemBackBeforeDetailThread() {
        val harness = MultiPaneTestHarness()
        var hostBackDispatcher: OnBackPressedDispatcher? = null

        composeRule.setContent {
            hostBackDispatcher = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
            harness.RenderRoot()
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText("测试帖子标题 1001").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(HiShellTestTags.SidebarToggleButton).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(HiShellTestTags.SidebarModalDrawer).assertIsDisplayed()

        // 第 1 次真实系统返回：仅关闭 240dp 浮层，右栏帖子仍保持打开
        composeRule.runOnIdle { requireNotNull(hostBackDispatcher).onBackPressed() }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(HiShellTestTags.SidebarModalDrawer).assertDoesNotExist()
        assertEquals("第 1 次系统返回不得误关右栏帖子", "1001", harness.hostViewModel.state.value.selectedThread?.tid)

        // 第 2 次真实系统返回：关闭右栏帖子回到占位
        composeRule.runOnIdle { requireNotNull(hostBackDispatcher).onBackPressed() }
        composeRule.waitForIdle()
        assertNull("第 2 次系统返回应关闭右栏帖子", harness.hostViewModel.state.value.selectedThread)
        composeRule.onNodeWithText("选一篇帖子开始阅读").assertIsDisplayed()
    }

    @Test
    fun historyAndMineEntriesBack_sidebarDrawerModeReturnsToDefaultForum_whileBottomNavModeReturnsToMineMenu() {
        val entries = listOf(
            ShellSidebarEntry.History,
            ShellSidebarEntry.FavoritesAndAttention,
            ShellSidebarEntry.MyThreads,
            ShellSidebarEntry.MyReplies,
            ShellSidebarEntry.Settings,
        )
        for (entry in entries) {
            val vm = NextAppHostViewModel()
            vm.selectSidebarEntry(entry)

            // 手机侧边栏抽屉模式：全部 5 项均从侧栏直接进入，返回直接回默认论坛（绝不得退到 MineMenuScreen / 设置）
            assertEquals(
                "侧边栏抽屉模式下 $entry 返回应回默认论坛",
                MultiPaneBackAction.ReturnToDefaultForum,
                resolveMultiPaneBackAction(vm.state.value, ShellPaneLayoutMode.SinglePane, isSidebarNav = true),
            )
            assertTrue(vm.handleBack(ShellPaneLayoutMode.SinglePane, isSidebarNav = true))
            assertEquals(ShellSidebarEntry.Forum(2), vm.state.value.selectedSidebarEntry)
            assertFalse(vm.state.value.hingeShowingMineMenu)

            // 底部导航胶囊模式：全部 5 项从「我的」菜单进入，返回退回 MineMenuScreen
            vm.selectSidebarEntry(entry)
            assertEquals(
                "底部导航胶囊模式下 $entry 返回应退回 MineMenuScreen",
                MultiPaneBackAction.CloseMineSubPageToMenu,
                resolveMultiPaneBackAction(vm.state.value, ShellPaneLayoutMode.SinglePane, isSidebarNav = false),
            )
            assertTrue(vm.handleBack(ShellPaneLayoutMode.SinglePane, isSidebarNav = false))
            assertNull(vm.state.value.activeMineSubPage)
            assertTrue(vm.state.value.hingeShowingMineMenu)
        }
    }

    @Test
    @Config(qualifiers = "w411dp-h891dp-xhdpi")
    fun phoneSidebarDrawer_historyAndMineEntriesBack_noCrashAndReturnsToForum() {
        val harness = MultiPaneTestHarness(
            initialSettings = AppSettings(forumSwitchStyle = ForumSwitchStyle.SIDEBAR),
        )
        var hostBackDispatcher: OnBackPressedDispatcher? = null
        composeRule.setContent {
            hostBackDispatcher = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
            harness.RenderRoot()
        }
        composeRule.waitForIdle()

        val entries = listOf(
            ShellSidebarEntry.History,
            ShellSidebarEntry.FavoritesAndAttention,
            ShellSidebarEntry.MyThreads,
            ShellSidebarEntry.MyReplies,
            ShellSidebarEntry.Settings,
        )
        for (entry in entries) {
            composeRule.runOnIdle {
                harness.hostViewModel.selectSidebarEntry(entry)
            }
            composeRule.waitForIdle()
            assertEquals(entry, harness.hostViewModel.state.value.selectedSidebarEntry)
            assertFalse(
                "手机侧边栏抽屉模式下 $entry 应视为根页面",
                harness.hostViewModel.state.value.isSinglePaneSecondary(isSidebarNav = true),
            )

            // 触发真实系统返回：不得闪退，不得退回 MineMenuScreen，必须直接回默认论坛
            composeRule.runOnIdle {
                requireNotNull(hostBackDispatcher).onBackPressed()
            }
            composeRule.waitForIdle()
            val after = harness.hostViewModel.state.value
            assertEquals("$entry 返回后应回到论坛目的地", ShellDestination.Forum, after.selectedDestination)
            assertEquals("$entry 返回后应回到默认论坛", ShellSidebarEntry.Forum(2), after.selectedSidebarEntry)
            assertNull("$entry 返回后不应残留 activeMineSubPage", after.activeMineSubPage)
            assertFalse("$entry 返回后不应进入 hingeShowingMineMenu", after.hingeShowingMineMenu)
        }

        // 连续切换侧栏入口再切回并按返回，以及切 SIDEBAR <-> TABS，不得因 SaveableStateProvider 冲突闪退
        composeRule.runOnIdle {
            harness.hostViewModel.selectSidebarEntry(ShellSidebarEntry.History)
        }
        composeRule.waitForIdle()
        composeRule.runOnIdle {
            harness.hostViewModel.selectSidebarEntry(ShellSidebarEntry.MyThreads)
        }
        composeRule.waitForIdle()
        composeRule.runOnIdle {
            harness.hostViewModel.selectSidebarEntry(ShellSidebarEntry.Settings)
        }
        composeRule.waitForIdle()
        composeRule.runOnIdle {
            requireNotNull(hostBackDispatcher).onBackPressed()
        }
        composeRule.waitForIdle()
        assertEquals(ShellSidebarEntry.Forum(2), harness.hostViewModel.state.value.selectedSidebarEntry)

        composeRule.runOnIdle {
            harness.hostViewModel.selectSidebarEntry(ShellSidebarEntry.History)
        }
        composeRule.waitForIdle()
        composeRule.runOnIdle {
            harness.hostViewModel.persistForumSwitchStyle(ForumSwitchStyle.TABS)
        }
        composeRule.waitForIdle()
        composeRule.runOnIdle {
            harness.hostViewModel.persistForumSwitchStyle(ForumSwitchStyle.SIDEBAR)
        }
        composeRule.waitForIdle()
        composeRule.runOnIdle {
            requireNotNull(hostBackDispatcher).onBackPressed()
        }
        composeRule.waitForIdle()
        assertEquals(ShellSidebarEntry.Forum(2), harness.hostViewModel.state.value.selectedSidebarEntry)
    }

    @Test
    fun openThread_blankTidWithTargetPid_resolvesTidAndPreservesHighlightQuery() {
        val repo = OfflineThreadDetailRepository()
        val hostVm = NextAppHostViewModel(null, repo, null, null, 1)
        hostVm.openThread(
            ThreadNavArgs(
                tid = "",
                title = "264803一个悲伤的故事",
                targetPid = "75067271",
                forumName = "Discovery",
                highlightQuery = "iphone",
            ),
        )
        org.robolectric.shadows.ShadowLooper.runUiThreadTasksIncludingDelayedTasks()
        val selected = hostVm.state.value.selectedThread
        assertNotNull("纯 pid 导航应解析并打开目标帖子", selected)
        assertEquals("1001", selected!!.tid)
        assertEquals("75067271", selected.targetPid)
        assertEquals("iphone", selected.highlightQuery)
    }
}
