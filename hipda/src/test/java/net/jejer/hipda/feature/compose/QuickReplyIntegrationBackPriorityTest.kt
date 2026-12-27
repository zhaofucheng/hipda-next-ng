package net.jejer.hipda.feature.compose

import android.app.Application
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.onRoot
import androidx.lifecycle.HasDefaultViewModelProviderFactory
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import kotlinx.coroutines.flow.flowOf
import net.jejer.hipda.data.local.DraftKey
import net.jejer.hipda.feature.app.MultiPaneTestHarness
import net.jejer.hipda.feature.app.NextAppRoot
import net.jejer.hipda.feature.app.auditGlassModifiers
import net.jejer.hipda.feature.app.verticalHingeLayoutInfo
import net.jejer.hipda.feature.app.withWindowLayoutFlow
import net.jejer.hipda.feature.common.DetailChromeSpec
import net.jejer.hipda.feature.common.ImageViewerLaunchArgs
import net.jejer.hipda.feature.common.ImageViewerRenderer
import net.jejer.hipda.feature.common.LoginOverlayMode
import net.jejer.hipda.feature.common.LoginOverlayRenderer
import net.jejer.hipda.feature.common.ThreadNavArgs
import net.jejer.hipda.feature.threaddetail.ThreadDetailPane
import net.jejer.hipda.feature.threaddetail.ThreadDetailViewModel
import net.jejer.hipda.ui.designsystem.HiColorPresets
import net.jejer.hipda.ui.designsystem.HiTheme
import net.jejer.hipda.ui.designsystem.HiThemeMode
import net.jejer.hipda.ui.designsystem.glass.GlassEnvironmentState
import net.jejer.hipda.ui.designsystem.glass.HiGlassBlurActive
import net.jejer.hipda.ui.designsystem.glass.HiGlassMarker
import net.jejer.hipda.ui.designsystem.glass.HiGlassTokens
import net.jejer.hipda.ui.designsystem.glass.LocalHiGlassSuspended
import net.jejer.hipda.ui.designsystem.glass.ProvideGlassEnvironment
import net.jejer.hipda.ui.designsystem.glass.assertGlassSurfaceCountAtMost
import net.jejer.hipda.ui.shell.HiShellTestTags
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * E5 验收项 1 & 4（真实 `NextAppRoot` 全链路集成测试）：
 * 1. 返回依次关闭看图或登录浮层、侧栏抽屉、快速回复并保存草稿，回到正文后再按一次退出帖子。
 * 2. 验证物理铰链双栏（`isSeparating == true`）下面板与暗罩严格位于铰链右侧不越界且守住 `≤ 3 / ≤ 2 / ≤ 5` 玻璃预算；
 * 3. 验证上方看图暂停底层玻璃（`LocalHiGlassSuspended == true`）时 `QuickReplySheet` 同步停采样、归零 `HiGlassMarker` 与 `drawBackdrop`。
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class QuickReplyIntegrationBackPriorityTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    @Config(qualifiers = "w749dp-h559dp-xhdpi")
    fun realNextAppRoot_backClosesLoginThenDrawerThenQuickReply_thenExitsThread() {
        val harness = MultiPaneTestHarness()
        val postRepo = FakePostRepository()
        val owner = ownerWithQuickReply(harness, postRepo)
        var backDispatcher: OnBackPressedDispatcher? = null

        val fakeImageViewer = object : ImageViewerRenderer {
            @Composable
            override fun Overlay(args: ImageViewerLaunchArgs, onDismiss: () -> Unit) {
                BackHandler(enabled = true, onBack = onDismiss)
                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.scrim), Alignment.Center) {
                    Text("模拟全屏看图浮层")
                }
            }
        }

        val fakeLoginOverlay = object : LoginOverlayRenderer {
            @Composable
            override fun Content(mode: LoginOverlayMode, onDismiss: () -> Unit, onLoginSuccess: () -> Unit) {
                BackHandler(enabled = true, onBack = onDismiss)
                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface), Alignment.Center) {
                    Text("模拟登录浮层")
                }
            }
        }

        composeRule.setContent {
            backDispatcher = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
            ProvideGlassEnvironment(state = GlassEnvironmentState.RefractionAndBlur) {
                CompositionLocalProvider(LocalViewModelStoreOwner provides owner) {
                    NextAppRoot(
                        settingsFlow = harness.settingsRepo.settings,
                        currentAccountFlow = harness.authRepo.currentAccount,
                        smsUnreadCountFlow = harness.smsUnread,
                        notifyUnreadCountFlow = harness.notifyUnread,
                        loginOverlayRenderer = fakeLoginOverlay,
                        imageViewerRenderer = fakeImageViewer,
                        hostViewModel = harness.hostViewModel,
                        forumViewModel = harness.forumViewModel,
                    )
                }
            }
        }
        composeRule.waitForIdle()

        // 1. 打开帖子 1001，长按「下一页」跳至末页
        composeRule.onNodeWithText("测试帖子标题 1001").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithContentDescription("下一页").performSemanticsAction(SemanticsActions.OnLongClick)
        composeRule.waitForIdle()
        val detailVm = harness.createdDetailVms.single()
        assertEquals(3, detailVm.uiState.value.page)
        assertEquals("1001", harness.hostViewModel.state.value.selectedThread?.tid)

        // 2. 打开快速回复面板并输入草稿
        composeRule.onNodeWithContentDescription("回复主题").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithContentDescription("输入回复内容").performTextInput("待保存返回草稿")
        composeRule.waitForIdle()

        // 3. 在快速回复打开状态下展开 749dp 模态侧栏抽屉（ModalDrawer）并点击打开 LoginOverlay
        composeRule.onNodeWithTag(HiShellTestTags.SidebarToggleButton).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(HiShellTestTags.SidebarModalDrawer).assertIsDisplayed()

        composeRule.runOnIdle { harness.hostViewModel.openLoginOverlay(LoginOverlayMode.Login) }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("模拟登录浮层").assertIsDisplayed()

        // 第一次返回只关闭登录浮层。抽屉收起后才能检查底层快速回复的无障碍节点。
        composeRule.runOnIdle { requireNotNull(backDispatcher).onBackPressed() }
        composeRule.waitForIdle()
        assertEquals(0, composeRule.onAllNodesWithText("模拟登录浮层").fetchSemanticsNodes().size)
        assertNull(harness.hostViewModel.state.value.loginOverlayMode)
        composeRule.onNodeWithTag(HiShellTestTags.SidebarModalDrawer).assertIsDisplayed()

        // 第二次返回只关闭抽屉，快速回复仍保留输入内容
        composeRule.runOnIdle { requireNotNull(backDispatcher).onBackPressed() }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(HiShellTestTags.SidebarModalDrawer).assertDoesNotExist()
        composeRule.onNodeWithContentDescription("收起回复面板").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("输入回复内容").assertTextContains("待保存返回草稿")
        assertEquals(3, detailVm.uiState.value.page)
        assertEquals("1001", harness.hostViewModel.state.value.selectedThread?.tid)

        // 第三次返回收起快速回复并保存草稿，仍显示原帖第 3 页
        composeRule.runOnIdle { requireNotNull(backDispatcher).onBackPressed() }
        composeRule.waitForIdle()
        assertEquals(0, composeRule.onAllNodesWithContentDescription("收起回复面板").fetchSemanticsNodes().size)
        assertEquals("待保存返回草稿", postRepo.draftFor(DraftKey.reply("1001"))?.content)
        assertEquals(3, detailVm.uiState.value.page)
        assertEquals("1001", harness.hostViewModel.state.value.selectedThread?.tid)
        composeRule.onNodeWithContentDescription("第 3 / 3 页，点按展开跳页").assertIsDisplayed()

        // 第四次返回从末页直接退出帖子
        composeRule.runOnIdle { requireNotNull(backDispatcher).onBackPressed() }
        composeRule.waitForIdle()
        assertNull(harness.hostViewModel.state.value.selectedThread)
        composeRule.onNodeWithText("选一篇帖子开始阅读").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w749dp-h559dp-xhdpi")
    fun hingeTwoPane_quickReplyStaysStrictlyRightOfHinge_within3Markers_andDoesNotBlockLeftPane() {
        val hingeInfo = verticalHingeLayoutInfo(leftDp = 371f, rightDp = 378f, heightDp = 559f, density = 2f, isSeparating = true)
        withWindowLayoutFlow(flowOf(hingeInfo)) {
            val harness = MultiPaneTestHarness()
            val postRepo = FakePostRepository()
            val owner = ownerWithQuickReply(harness, postRepo)

            composeRule.setContent {
                ProvideGlassEnvironment(state = GlassEnvironmentState.RefractionAndBlur) {
                    CompositionLocalProvider(LocalViewModelStoreOwner provides owner) {
                        NextAppRoot(
                            settingsFlow = harness.settingsRepo.settings,
                            currentAccountFlow = harness.authRepo.currentAccount,
                            smsUnreadCountFlow = harness.smsUnread,
                            notifyUnreadCountFlow = harness.notifyUnread,
                            hostViewModel = harness.hostViewModel,
                            forumViewModel = harness.forumViewModel,
                        )
                    }
                }
            }
            composeRule.waitForIdle()

            composeRule.onNodeWithText("测试帖子标题 1001").performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithContentDescription("回复主题").performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithContentDescription("输入回复内容").performTextInput("铰链右栏草稿")
            composeRule.waitForIdle()

            // 1. 铰链双栏下快速回复面板严格位于铰链右侧（≥ 378dp）且不溢出右缘
            val handleBounds = composeRule.onNodeWithContentDescription("收起回复面板").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
            val leftDp = with(composeRule.density) { handleBounds.left.toDp().value }
            val rightDp = with(composeRule.density) { handleBounds.right.toDp().value }
            assertTrue("铰链双栏快速回复面板左缘 ${leftDp}dp 必须 ≥ 378dp（不跨铰链）", leftDp >= 377.5f)
            assertTrue("铰链双栏快速回复面板右缘 ${rightDp}dp 必须 ≤ 749dp", rightDp <= 749.5f)

            // 2. 玻璃预算守卫：左紧凑胶囊 (1) + 右顶栏 (1) + 右快速回复面板 (1) = 3 ≤ 3，2 LayerBackdrop，0 嵌套，drawBackdrop ≤ 5
            val markers = composeRule.onAllNodes(SemanticsMatcher.expectValue(HiGlassMarker, true), useUnmergedTree = true).fetchSemanticsNodes()
            assertEquals(3, markers.size)
            composeRule.assertGlassSurfaceCountAtMost(HiGlassTokens.MaxGlassSurfacesOnScreen)
            val audit = auditGlassModifiers(composeRule.onRoot().fetchSemanticsNode().layoutInfo)
            assertEquals(2, audit.layerBackdropCount)
            assertEquals(0, audit.nestedLayerBackdropCount)
            assertTrue("铰链双栏快速回复展开时 drawBackdrop 必须 ≤ 5，实际=${audit.drawBackdropCount}", audit.drawBackdropCount <= 5)

            // 3. 暗罩仅覆盖右栏，左栏可继续点选另一帖子且不遮挡左栏交互
            composeRule.onNodeWithText("测试帖子标题 1002").performClick()
            composeRule.waitForIdle()
            assertEquals("1002", harness.hostViewModel.state.value.selectedThread?.tid)
        }
    }

    /** 连续翻页后，返回依次关闭看图、快速回复、帖子，同时验证看图期间玻璃暂停与恢复。 */
    @Test
    @Config(qualifiers = "w411dp-h891dp-xhdpi")
    fun imageViewerOverlayAboveQuickReply_suspendsGlassAndWinsBackPriority() {
        val postRepo = FakePostRepository()
        val authRepo = FakeQuickReplyAuthRepository()
        val detailVm = ThreadDetailViewModel(FakeComposeThreadDetailRepository(totalPages = 3), createIdleComposeGateway(), authRepo)
        val qrVm = QuickReplyViewModel(postRepo, authRepo, clockMs = { 10_000L })
        var backDispatcher: OnBackPressedDispatcher? = null
        var showViewer by mutableStateOf(false)
        var threadOpen by mutableStateOf(true)
        val exitThread = { threadOpen = false }

        composeRule.setContent {
            if (!threadOpen) return@setContent
            backDispatcher = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
            BackHandler(onBack = exitThread)
            HiTheme(themeMode = HiThemeMode.LIGHT, seed = HiColorPresets.Brand.toSeed()) {
                ProvideGlassEnvironment(state = GlassEnvironmentState.RefractionAndBlur) {
                    Box(Modifier.fillMaxSize()) {
                        // 与 NextAppRoot 一致，看图期间暂停底层详情栏的玻璃效果
                        CompositionLocalProvider(LocalHiGlassSuspended provides showViewer) {
                            ThreadDetailPane(
                                args = ThreadNavArgs(tid = "2606099", title = "看图覆盖玻璃暂停测试", fid = 2, author = "linus_hi"),
                                chromeSpec = DetailChromeSpec(showBack = true),
                                onBack = exitThread,
                                onOpenLogin = {},
                                viewModel = detailVm,
                                quickReplyViewModel = qrVm,
                            )
                        }
                        if (showViewer) {
                            BackHandler(enabled = true) { showViewer = false }
                            Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.scrim), Alignment.Center) {
                                Text("全屏看图覆盖中")
                            }
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // 1. 先翻到第 2 页，再跳至第 3 页，展开快速回复并输入草稿
        composeRule.onNodeWithContentDescription("下一页").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithContentDescription("第 2 / 3 页，点按展开跳页").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("下一页").performSemanticsAction(SemanticsActions.OnLongClick)
        composeRule.waitForIdle()
        assertEquals(3, detailVm.uiState.value.page)
        composeRule.onNodeWithContentDescription("第 3 / 3 页，点按展开跳页").assertIsDisplayed()

        composeRule.onNodeWithContentDescription("回复主题").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithContentDescription("输入回复内容").performTextInput("看图下方草稿")
        composeRule.waitForIdle()
        assertEquals(2, composeRule.onAllNodes(SemanticsMatcher.expectValue(HiGlassMarker, true), useUnmergedTree = true).fetchSemanticsNodes().size)
        assertEquals(2, composeRule.onAllNodes(SemanticsMatcher.expectValue(HiGlassBlurActive, true), useUnmergedTree = true).fetchSemanticsNodes().size)

        // 2. 覆盖全屏看图（LocalHiGlassSuspended = true）：全部玻璃标记、模糊、LayerBackdrop 与 DrawBackdrop 归零
        showViewer = true
        composeRule.waitForIdle()
        composeRule.onNodeWithText("全屏看图覆盖中").assertIsDisplayed()
        assertEquals(0, composeRule.onAllNodes(SemanticsMatcher.expectValue(HiGlassMarker, true), useUnmergedTree = true).fetchSemanticsNodes().size)
        assertEquals(0, composeRule.onAllNodes(SemanticsMatcher.expectValue(HiGlassBlurActive, true), useUnmergedTree = true).fetchSemanticsNodes().size)
        val suspendedAudit = auditGlassModifiers(composeRule.onRoot().fetchSemanticsNode().layoutInfo)
        assertEquals(0, suspendedAudit.layerBackdropCount)
        assertEquals(0, suspendedAudit.drawBackdropCount)

        // 3. 按返回 1：仅关闭看图并自动恢复顶栏 + 快速回复面板 2 区域玻璃，输入内容保持完整
        composeRule.runOnIdle { requireNotNull(backDispatcher).onBackPressed() }
        composeRule.waitForIdle()
        assertFalse(showViewer)
        composeRule.onNodeWithContentDescription("收起回复面板").assertIsDisplayed()
        assertEquals(2, composeRule.onAllNodes(SemanticsMatcher.expectValue(HiGlassMarker, true), useUnmergedTree = true).fetchSemanticsNodes().size)
        assertEquals("看图下方草稿", qrVm.uiState.value.text)
        assertEquals(3, detailVm.uiState.value.page)

        // 4. 第二次返回收起快速回复并保存草稿，仍停在第 3 页
        composeRule.runOnIdle { requireNotNull(backDispatcher).onBackPressed() }
        composeRule.waitForIdle()
        assertEquals(0, composeRule.onAllNodesWithContentDescription("收起回复面板").fetchSemanticsNodes().size)
        assertEquals("看图下方草稿", postRepo.draftFor(DraftKey.reply("2606099"))?.content)
        assertEquals(3, detailVm.uiState.value.page)
        composeRule.onNodeWithContentDescription("第 3 / 3 页，点按展开跳页").assertIsDisplayed()

        // 5. 第三次返回直接退出帖子
        composeRule.runOnIdle { requireNotNull(backDispatcher).onBackPressed() }
        composeRule.waitForIdle()
        assertFalse("正文的一次返回应交给宿主退出帖子", threadOpen)
        composeRule.onNodeWithContentDescription("回复主题").assertDoesNotExist()
    }

    private fun ownerWithQuickReply(
        harness: MultiPaneTestHarness,
        postRepo: FakePostRepository,
    ): ViewModelStoreOwner {
        val factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T = when {
                modelClass.isAssignableFrom(QuickReplyViewModel::class.java) ->
                    QuickReplyViewModel(postRepo, harness.authRepo) as T
                else -> harness.vmFactory.create(modelClass)
            }
        }
        return object : ViewModelStoreOwner, HasDefaultViewModelProviderFactory {
            override val viewModelStore: ViewModelStore = harness.parentOwner.viewModelStore
            override val defaultViewModelProviderFactory: ViewModelProvider.Factory = factory
        }
    }
}
