package net.jejer.hipda.feature.threaddetail.chrome

import android.app.Application
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.lifecycle.HasDefaultViewModelProviderFactory
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import java.io.Closeable
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import org.robolectric.shadows.ShadowLooper
import net.jejer.hipda.data.local.ReadingFilterMode
import net.jejer.hipda.data.local.ReadingPositionEntity
import net.jejer.hipda.data.network.ChallengeDetector
import net.jejer.hipda.data.network.access.AccessPriority
import net.jejer.hipda.data.network.access.ChallengeSolver
import net.jejer.hipda.data.network.access.SiteAccessGateway
import net.jejer.hipda.data.network.access.SolveResult
import net.jejer.hipda.data.settings.ForumSwitchStyle
import net.jejer.hipda.data.settings.PaneSplit
import net.jejer.hipda.data.threaddetail.PollVoteResult
import net.jejer.hipda.data.threaddetail.ThreadDetailFilter
import net.jejer.hipda.data.threaddetail.ThreadDetailFloorItem
import net.jejer.hipda.data.threaddetail.ThreadDetailLoadResult
import net.jejer.hipda.data.threaddetail.ThreadDetailRepository
import net.jejer.hipda.feature.app.MultiPaneReadingContainer
import net.jejer.hipda.feature.app.MultiPaneTestHarness
import net.jejer.hipda.feature.app.NextAppHostViewModel
import net.jejer.hipda.feature.app.RecordingSettingsRepository
import net.jejer.hipda.feature.app.rememberMultiPaneSlotHolder
import net.jejer.hipda.feature.common.DetailChromeSpec
import net.jejer.hipda.feature.common.ThreadNavArgs
import net.jejer.hipda.feature.threaddetail.ThreadDetailFilterUi
import net.jejer.hipda.feature.threaddetail.ThreadDetailPane
import net.jejer.hipda.feature.threaddetail.ThreadDetailViewModel
import net.jejer.hipda.ui.shell.HiShellTestTags
import net.jejer.hipda.ui.shell.calculateShellPaneLayout
import net.jejer.hipda.parser.common.DiscuzPageMeta
import net.jejer.hipda.parser.common.DiscuzSessionInfo
import net.jejer.hipda.parser.common.PromptCounts
import net.jejer.hipda.parser.threaddetail.ContentBlock
import net.jejer.hipda.parser.threaddetail.InlineSpan
import net.jejer.hipda.parser.threaddetail.PostFloor
import net.jejer.hipda.parser.threaddetail.ThreadDetailPage
import net.jejer.hipda.ui.designsystem.HiColorPresets
import net.jejer.hipda.ui.designsystem.HiTheme
import net.jejer.hipda.ui.designsystem.HiThemeMode
import okhttp3.OkHttpClient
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
 * 帖子阅读进度与系统返回：
 * 1. `R-BATCH5 B4-E4 ①`：首轮恢复门闩在慢加载（`CompletableDeferred` 挂起 `loadPage(5)`）、推进虚拟时钟与中途退出期间，
 *    严格保证 `saveReadingPosition` 调用次数 `== 0`；恢复完成后滚动才触发去抖落盘；
 * 2. 打开帖子自动从 `D5.getReadingPosition(tid)` 恢复 `(page, pid, offsetPx, filterMode)` 并经单一滚动权威定位；
 * 3. 连续翻页、跳楼或查看新回复后，一次返回退出帖子，重新打开恢复最后阅读位置；
 * 4. `R-E2c S1-R2` 回归：上下预取在途时触发本页跳楼，必须同步取消在途作业并复位 `isPrepending`/`isAppending`，后续连续加载仍正常触发；
 * 5. 多栏下返回关闭右栏帖子，有模态抽屉时先关闭抽屉并保留阅读位置。
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34], qualifiers = "w411dp-h891dp-xhdpi")
class ReadingPositionAndBackTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun hydrationGate_slowLoadAndMidLoadExit_zeroSavesBeforeHydrated_thenDebouncesAfterRestore() {
        val page5Gate = CompletableDeferred<Unit>()
        val repo = PositionTestRepository(
            totalPages = 6,
            savedPositions = mutableMapOf(
                "8001" to ReadingPositionEntity(
                    tid = "8001",
                    page = 5,
                    pid = "p5_6",
                    offsetPx = 42,
                    filterMode = ReadingFilterMode.NONE,
                    updatedAt = 1000L,
                ),
            ),
        ).apply {
            pageDelayHook = { page -> if (page == 5) page5Gate.await() }
        }
        val vm1 = ThreadDetailViewModel(repo, createIdleGateway())
        val vm2 = ThreadDetailViewModel(repo, createIdleGateway())
        var activeSession by mutableIntStateOf(1)
        lateinit var listState2: LazyListState

        composeRule.setContent {
            HiTheme(themeMode = HiThemeMode.LIGHT, seed = HiColorPresets.Brand.toSeed()) {
                when (activeSession) {
                    1 -> ThreadDetailPane(
                        args = ThreadNavArgs(tid = "8001", title = "首轮恢复门闩测试"),
                        chromeSpec = DetailChromeSpec(showBack = true),
                        onBack = {},
                        onOpenLogin = {},
                        viewModel = vm1,
                    )
                    2 -> {
                        listState2 = rememberLazyListState()
                        ThreadDetailPane(
                            args = ThreadNavArgs(tid = "8001", title = "首轮恢复门闩测试"),
                            chromeSpec = DetailChromeSpec(showBack = true),
                            onBack = {},
                            onOpenLogin = {},
                            listState = listState2,
                            viewModel = vm2,
                        )
                    }
                    else -> Unit
                }
            }
        }
        composeRule.waitForIdle()

        // 1. 首次恢复第 5 页在途：推进虚拟时钟与主线程 Looper 并尝试触发观测回调、再模拟用户中途退出
        assertTrue("首轮恢复在途应保持 loading", vm1.uiState.value.isLoading)
        composeRule.mainClock.advanceTimeBy(2_000L)
        ShadowLooper.idleMainLooper(2_000L, TimeUnit.MILLISECONDS)
        composeRule.runOnIdle {
            vm1.onReadingPositionChanged(page = 1, postId = "p1_1", scrollOffsetPx = 0)
            vm1.flushReadingPosition()
        }
        activeSession = 0
        composeRule.waitForIdle()
        composeRule.mainClock.advanceTimeBy(1_000L)
        ShadowLooper.idleMainLooper(1_000L, TimeUnit.MILLISECONDS)

        assertEquals("B4-E4 ①：首轮恢复完成前严禁写回 Room（防止 (1,0) 冲写历史进度）", 0, repo.saveCalls.size)

        // 2. 重新进入会话并放行第 5 页加载：经 PrependAnchorController 恢复到 p5_6 offset=42，未滚动前仍不重复落盘；
        //    真正滚动后经去抖自动保存新进度
        activeSession = 2
        composeRule.waitForIdle()
        assertEquals("放行前仍必须为 0 次保存", 0, repo.saveCalls.size)

        page5Gate.complete(Unit)
        composeRule.waitForIdle()

        assertEquals(5, vm2.uiState.value.page)
        assertEquals("应经单一滚动权威恢复至 p5_6（索引 5）", 5, listState2.firstVisibleItemIndex)
        assertEquals("应恢复原始像素偏移 42", 42, listState2.firstVisibleItemScrollOffset)

        composeRule.mainClock.advanceTimeBy(1_000L)
        ShadowLooper.idleMainLooper(1_000L, TimeUnit.MILLISECONDS)
        composeRule.waitForIdle()
        assertEquals("刚恢复回原锚点未移动时不应冗余冲写", 0, repo.saveCalls.size)

        // 滚动至 p5_9 offset=28，推进时钟与主线程 Looper 越过 400ms 去抖窗口后落盘
        composeRule.runOnIdle { listState2.requestScrollToItem(index = 8, scrollOffset = 28) }
        composeRule.waitForIdle()
        composeRule.mainClock.advanceTimeBy(600L)
        ShadowLooper.idleMainLooper(600L, TimeUnit.MILLISECONDS)
        composeRule.waitForIdle()

        assertEquals("恢复后滚动超过去抖时间应自动保存 1 次", 1, repo.saveCalls.size)
        val saved = repo.saveCalls.single()
        assertEquals("8001", saved.tid)
        assertEquals(5, saved.page)
        assertEquals("p5_9", saved.pid)
        assertEquals(28, saved.offsetPx)
        assertEquals(ReadingFilterMode.NONE, saved.filterMode)
    }

    @Test
    fun explicitFirstFloor_ignoresHistoryAndActiveFilterOnlyForThisNavigation() {
        val repo = PositionTestRepository(4, mutableMapOf(
            "3482118" to ReadingPositionEntity(
                tid = "3482118", page = 3, pid = "p3_4", offsetPx = 30,
                filterMode = ReadingFilterMode.OP, filterUid = "1001", updatedAt = 2000L,
            ),
        ))
        val vm = ThreadDetailViewModel(repo, createIdleGateway())
        val args = ThreadNavArgs(tid = "3482118", navSeq = 1L, openFirstFloor = true)
        var target by androidx.compose.runtime.mutableStateOf(args)
        composeRule.setContent {
            HiTheme {
                ThreadDetailPane(
                    args = target, chromeSpec = DetailChromeSpec(showBack = true), onBack = {},
                    onOpenLogin = {}, listState = rememberLazyListState(), viewModel = vm,
                )
            }
        }
        composeRule.waitForIdle()
        assertEquals(1, vm.uiState.value.page)
        assertEquals(ThreadDetailFilterUi.All, vm.uiState.value.filter)
        composeRule.runOnIdle { vm.toggleAuthorOnly() }
        composeRule.waitForIdle()
        assertTrue(vm.uiState.value.filter is ThreadDetailFilterUi.AuthorOnly)
        composeRule.runOnIdle { target = args.copy(navSeq = 2L) }
        composeRule.waitForIdle()
        assertEquals(1, vm.uiState.value.page)
        assertEquals(ThreadDetailFilterUi.All, vm.uiState.value.filter)
    }

    @Test
    fun savedPosition_restoresFilterModePageAndOffsetViaSingleAuthority() {
        val repo = PositionTestRepository(
            totalPages = 4,
            savedPositions = mutableMapOf(
                "8002" to ReadingPositionEntity(
                    tid = "8002",
                    page = 2,
                    pid = "p2_4",
                    offsetPx = 30,
                    filterMode = ReadingFilterMode.OP,
                    filterUid = "1001",
                    updatedAt = 2000L,
                ),
            ),
        )
        val vm = ThreadDetailViewModel(repo, createIdleGateway())
        lateinit var listState: LazyListState

        composeRule.setContent {
            HiTheme(themeMode = HiThemeMode.LIGHT, seed = HiColorPresets.Brand.toSeed()) {
                listState = rememberLazyListState()
                ThreadDetailPane(
                    args = ThreadNavArgs(tid = "8002", title = "带只看楼主过滤恢复测试"),
                    chromeSpec = DetailChromeSpec(showBack = true),
                    onBack = {},
                    onOpenLogin = {},
                    listState = listState,
                    viewModel = vm,
                )
            }
        }
        composeRule.waitForIdle()

        assertEquals(2, vm.uiState.value.page)
        assertTrue(vm.uiState.value.filter is ThreadDetailFilterUi.AuthorOnly)
        assertEquals(3, listState.firstVisibleItemIndex)
        assertEquals(30, listState.firstVisibleItemScrollOffset)
        composeRule.onNodeWithText("只看楼主").assertIsDisplayed()
    }

    @Test
    fun pageJumpFloorJumpAndNewReply_firstBackGoesToHost() {
        val repo = PositionTestRepository(totalPages = 5)
        val vm = ThreadDetailViewModel(repo, createIdleGateway())
        var hostBackDispatcher: OnBackPressedDispatcher? = null
        var hostBackCount = 0
        lateinit var listState: LazyListState

        composeRule.setContent {
            hostBackDispatcher = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
            BackHandler { hostBackCount++ }
            HiTheme(themeMode = HiThemeMode.LIGHT, seed = HiColorPresets.Brand.toSeed()) {
                listState = rememberLazyListState()
                ThreadDetailPane(
                    args = ThreadNavArgs(tid = "8003", title = "跳页、跳楼与查看新回复"),
                    chromeSpec = DetailChromeSpec(showBack = true),
                    onBack = {},
                    onOpenLogin = {},
                    listState = listState,
                    viewModel = vm,
                )
            }
        }
        composeRule.waitForIdle()

        // 从非零偏移处跨页，再在同页内跳楼。
        composeRule.runOnIdle { listState.requestScrollToItem(index = 6, scrollOffset = 24) }
        composeRule.waitForIdle()
        assertEquals(24, listState.firstVisibleItemScrollOffset)
        assertEquals("floor:p1_6", listState.layoutInfo.visibleItemsInfo.first { it.offset + it.size > 0 }.key)

        composeRule.runOnIdle { vm.jumpToPage(3) }
        composeRule.waitForIdle()
        assertEquals(3, vm.uiState.value.page)
        composeRule.runOnIdle { listState.requestScrollToItem(index = 6, scrollOffset = 16) }
        composeRule.waitForIdle()
        assertEquals(6, listState.firstVisibleItemIndex)
        assertEquals(16, listState.firstVisibleItemScrollOffset)
        composeRule.runOnIdle { vm.jumpToFloor("p3_1") }
        composeRule.waitForIdle()
        assertEquals(0, listState.firstVisibleItemIndex)
        assertTrue(listState.layoutInfo.visibleItemsInfo.any { it.key == "floor:p3_1" })

        composeRule.runOnIdle { vm.jumpToNewReply() }
        composeRule.waitForIdle()
        assertEquals(5, vm.uiState.value.page)
        assertTrue(listState.layoutInfo.visibleItemsInfo.any { it.key == "floor:p5_20" })
        assertEquals(0, hostBackCount)

        composeRule.runOnIdle { requireNotNull(hostBackDispatcher).onBackPressed() }
        composeRule.waitForIdle()
        assertEquals("第一次系统返回应由宿主处理", 1, hostBackCount)
        assertEquals(5, vm.uiState.value.page)
        assertTrue("宿主处理返回时仍应停在新回复", listState.layoutInfo.visibleItemsInfo.any { it.key == "floor:p5_20" })
    }

    @Test
    fun singlePane_repeatedPageTurns_oneBackExitsAndReopenRestoresProgress() {
        val repo = PositionTestRepository(totalPages = 5)
        val hostVm = NextAppHostViewModel(RecordingSettingsRepository())
        val createdVms = mutableListOf<ThreadDetailViewModel>()
        val clearedVms = mutableListOf<ThreadDetailViewModel>()
        val owner = createDetailTestStoreOwner(hostVm, repo, createIdleGateway(), createdVms, clearedVms)
        val args = ThreadNavArgs(tid = "8005", title = "连续翻页与阅读进度")
        lateinit var listState: LazyListState
        hostVm.openThread(args)
        val dispatcher = showSinglePane(hostVm, owner) { listState = it }
        val vm = createdVms.single()

        // 连续追加相邻页，再翻回已加载的一页。
        for (page in 2..4) {
            composeRule.onNodeWithContentDescription("下一页").performClick()
            composeRule.waitForIdle()
            assertEquals(page, vm.uiState.value.page)
            composeRule.onNodeWithContentDescription("第 $page / 5 页，点按展开跳页").assertIsDisplayed()
        }
        composeRule.onNodeWithContentDescription("上一页").performClick()
        composeRule.waitForIdle()
        assertEquals(3, vm.uiState.value.page)
        val pageStart = listState.layoutInfo.visibleItemsInfo.first { it.offset + it.size > 0 }
        assertEquals("floor:p3_1", pageStart.key)
        composeRule.runOnIdle { listState.requestScrollToItem(pageStart.index + 6, scrollOffset = 32) }
        composeRule.waitForIdle()
        assertEquals("floor:p3_7", listState.layoutInfo.visibleItemsInfo.first { it.offset + it.size > 0 }.key)
        assertEquals(32, listState.firstVisibleItemScrollOffset)

        composeRule.runOnIdle { dispatcher.onBackPressed() }
        composeRule.waitForIdle()
        ShadowLooper.idleMainLooper()
        assertNull("连续翻页后按一次返回应关闭帖子", hostVm.state.value.selectedThread)
        assertTrue(clearedVms.contains(vm))
        val saved = repo.saveCalls.last()
        assertEquals(args.tid, saved.tid)
        assertEquals(3, saved.page)
        assertEquals("p3_7", saved.pid)
        assertEquals(32, saved.offsetPx)
        assertEquals(ReadingFilterMode.NONE, saved.filterMode)

        // 重新打开时列表从第 3 页开始，仍应定位到相同楼层和偏移。
        composeRule.runOnIdle { hostVm.openThread(args) }
        composeRule.waitForIdle()
        assertEquals(2, createdVms.size)
        assertEquals(3, createdVms.last().uiState.value.page)
        assertEquals("floor:p3_7", listState.layoutInfo.visibleItemsInfo.first { it.offset + it.size > 0 }.key)
        assertEquals(32, listState.firstVisibleItemScrollOffset)
    }

    /**
     * 负责人追加 #1（必修 `R-E2c S1-R2`）：上下预取均在途时触发本页跳楼，必须同步取消在途作业并复位
     * `isPrepending`/`isAppending`，后续上下连续加载仍可正常触发并合入（回退此修复本用例必红）。
     */
    @Test
    fun samePageJumpToFloor_duringInFlightPrependAndAppend_cancelsJobsAndAllowsSubsequentPaging() {
        val prependGate = CompletableDeferred<Unit>()
        val appendGate = CompletableDeferred<Unit>()
        var blockDirectional = true
        val repo = PositionTestRepository(totalPages = 3).apply {
            pageDelayHook = { page ->
                if (blockDirectional) {
                    if (page == 1) prependGate.await()
                    if (page == 3) appendGate.await()
                }
            }
        }
        val vm = ThreadDetailViewModel(repo, createIdleGateway())

        composeRule.setContent {
            HiTheme(themeMode = HiThemeMode.LIGHT, seed = HiColorPresets.Brand.toSeed()) {
                ThreadDetailPane(
                    args = ThreadNavArgs(tid = "8004", title = "R-E2c S1-R2 回归测试"),
                    chromeSpec = DetailChromeSpec(showBack = true),
                    onBack = {},
                    onOpenLogin = {},
                    viewModel = vm,
                )
            }
        }
        composeRule.waitForIdle()

        // 直接加载第 2 页作为起点，进页即会预读第 3 页，需提前挂起。
        composeRule.runOnIdle { vm.loadPage(2) }
        composeRule.waitForIdle()
        assertEquals(2, vm.uiState.value.firstLoadedPage)
        assertEquals(2, vm.uiState.value.lastLoadedPage)

        // 同时发起向上（第 1 页）和向下（第 3 页）预取并挂起在途
        composeRule.runOnIdle {
            vm.loadPreviousPage()
            vm.loadNextPage()
        }
        composeRule.waitForIdle()
        assertTrue("前提：向上预取应在途", vm.uiState.value.isPrepending)
        assertTrue("前提：向下预取应在途", vm.uiState.value.isAppending)

        // 在途期间触发本页跳楼（递增 sessionGeneration）
        composeRule.runOnIdle { vm.jumpToFloor("p2_2") }
        composeRule.waitForIdle()

        assertFalse("R-E2c S1-R2：本页跳楼必须复位 isPrepending", vm.uiState.value.isPrepending)
        assertFalse("R-E2c S1-R2：本页跳楼必须复位 isAppending", vm.uiState.value.isAppending)

        // 放行旧挂起门闩并解除新请求阻塞，再次触发向上与向下连续加载必须全部成功合入
        blockDirectional = false
        prependGate.complete(Unit)
        appendGate.complete(Unit)
        composeRule.waitForIdle()

        composeRule.runOnIdle {
            vm.loadPreviousPage()
            vm.loadNextPage()
        }
        composeRule.waitForIdle()

        assertEquals("本页跳楼后向上连续加载仍必须正常合入第 1 页", 1, vm.uiState.value.firstLoadedPage)
        assertEquals("本页跳楼后向下连续加载仍必须正常合入第 3 页", 3, vm.uiState.value.lastLoadedPage)
        assertEquals(60, vm.uiState.value.floors.size)
    }

    @Test
    @Config(qualifiers = "w933dp-h696dp-xhdpi")
    fun threePane_latestReply_oneBackClosesRightPane() {
        val harness = MultiPaneTestHarness()
        val dispatcher = openLatestReply(harness)

        composeRule.runOnIdle { dispatcher.onBackPressed() }
        composeRule.waitForIdle()
        assertNull("直达最新回复后一次返回应关闭右栏帖子", harness.hostViewModel.state.value.selectedThread)
        composeRule.onNodeWithText("选一篇帖子开始阅读").assertIsDisplayed()
        composeRule.onNodeWithText("测试帖子标题 1001").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w600dp-h800dp-xhdpi")
    fun modalDrawerOverlay_w600dp_backClosesDrawerThenExitsThread() {
        val harness = MultiPaneTestHarness()
        val dispatcher = openLatestReply(harness)

        composeRule.onNodeWithTag(HiShellTestTags.SidebarToggleButton).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(HiShellTestTags.SidebarModalDrawer).assertIsDisplayed()

        // 第一次返回只关闭抽屉，第二次返回退出帖子。
        composeRule.runOnIdle { dispatcher.onBackPressed() }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(HiShellTestTags.SidebarModalDrawer).assertDoesNotExist()
        assertEquals("关闭抽屉应保持当前页", 3, harness.createdDetailVms.single().uiState.value.page)
        assertEquals("1001", harness.hostViewModel.state.value.selectedThread?.tid)

        composeRule.runOnIdle { dispatcher.onBackPressed() }
        composeRule.waitForIdle()
        assertNull("抽屉关闭后再按一次返回应退出帖子", harness.hostViewModel.state.value.selectedThread)
        composeRule.onNodeWithContentDescription("第 3 / 3 页，点按展开跳页").assertDoesNotExist()
        composeRule.onNodeWithText("测试帖子标题 1002").assertIsDisplayed()
    }

    private fun openLatestReply(harness: MultiPaneTestHarness): OnBackPressedDispatcher {
        var dispatcher: OnBackPressedDispatcher? = null
        composeRule.setContent {
            dispatcher = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
            harness.RenderRoot()
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("测试帖子标题 1001").performClick()
        composeRule.waitForIdle()
        assertEquals("1001", harness.hostViewModel.state.value.selectedThread?.tid)

        composeRule.onNodeWithContentDescription("第 1 / 3 页，点按展开跳页").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("最新回复").performClick()
        composeRule.waitForIdle()
        assertEquals(3, harness.createdDetailVms.single().uiState.value.page)
        composeRule.onNodeWithContentDescription("第 3 / 3 页，点按展开跳页").assertIsDisplayed()
        return requireNotNull(dispatcher)
    }

    @Test
    fun flushAfterCancellation_waitsForPreviousWriteAndSavesLatestPositionOnce() = runTest {
        val lifecycle = Job(coroutineContext[Job])
        val firstWrite = CompletableDeferred<Unit>()
        val writes = mutableListOf<String>()
        val controller = ReadingPositionController(CoroutineScope(coroutineContext + lifecycle), { position ->
            if (position.postId == "early") firstWrite.await()
            writes += position.postId
        })
        controller.beginSession("8200")
        controller.markHydrated("8200")
        controller.onPositionObserved(ReadingPositionSnapshot("8200", 1, "early", 0))
        controller.flushIfHydrated()
        testScheduler.runCurrent()

        controller.onPositionObserved(ReadingPositionSnapshot("8200", 2, "latest", 32))
        lifecycle.cancel()
        controller.flushIfHydrated()
        controller.flushIfHydrated()
        testScheduler.runCurrent()
        assertTrue("前一次保存未完成时，新位置应等待写入", writes.isEmpty())

        firstWrite.complete(Unit)
        testScheduler.advanceUntilIdle()
        assertEquals(listOf("early", "latest"), writes)
    }

    /**
     * R-E4 B1 回归（路径 1：单栏滚动停手 < 400ms 立即系统返回）：
     * 模拟真实 Room `@Upsert` 跨线程挂起期间 `MultiPaneSlotHolder.onDispose` 同帧调用 `releaseThreadStore`
     * 清空 `ViewModelStore` 取消 `viewModelScope`，最新阅读位置仍必须完整落盘（回退 `NonCancellable` 必红）。
     */
    @Test
    @Config(qualifiers = "w411dp-h891dp-xhdpi")
    fun flushOnImmediateBack_under400ms_survivesViewModelStoreClearWithSuspendingRepo() {
        val saveStarted = CompletableDeferred<Unit>()
        val saveGate = CompletableDeferred<Unit>()
        val savedMap = mutableMapOf<String, ReadingPositionEntity>()
        val repo = PositionTestRepository(totalPages = 3, savedPositions = savedMap).apply {
            saveHook = { entity ->
                if (entity.tid == "8201") {
                    saveStarted.complete(Unit)
                    yield()
                    saveGate.await()
                }
            }
        }
        val hostVm = NextAppHostViewModel(RecordingSettingsRepository())
        val gateway = createIdleGateway()
        val createdVms = mutableListOf<ThreadDetailViewModel>()
        val clearedVms = mutableListOf<ThreadDetailViewModel>()
        val parentOwner = createDetailTestStoreOwner(hostVm, repo, gateway, createdVms, clearedVms)
        lateinit var detailListState: LazyListState

        hostVm.openThread(ThreadNavArgs(tid = "8201", title = "B1 立即返回测试"))
        val backDispatcher = showSinglePane(hostVm, parentOwner) { detailListState = it }
        assertEquals(1, createdVms.size)
        val threadVm = createdVms.single()

        // 滚到第 12 楼（含标题项 index=12，offset=64），停手 < 400ms 不等去抖立即按系统返回关闭帖子
        composeRule.runOnIdle { detailListState.requestScrollToItem(index = 12, scrollOffset = 64) }
        composeRule.waitForIdle()
        assertTrue("未满 400ms 去抖时不得提前落盘", repo.saveCalls.isEmpty())

        composeRule.runOnIdle { backDispatcher.onBackPressed() }
        composeRule.waitForIdle()
        ShadowLooper.idleMainLooper()

        assertTrue("onDispose 必须已触发挂起的 saveReadingPosition", saveStarted.isCompleted)
        assertTrue("同帧 MultiPaneSlotHolder 必须已清空 ViewModelStore", clearedVms.contains(threadVm))
        assertFalse("原 threadVm.viewModelScope 必须已被取消", threadVm.viewModelScope.isActive)

        // 放行模拟 Room IO 写盘门闩：即使 viewModelScope 已取消，最终阅读位置仍必须成功落盘
        saveGate.complete(Unit)
        composeRule.waitForIdle()
        ShadowLooper.idleMainLooper()

        val persisted = savedMap["8201"]
        assertTrue("停手 < 400ms 立即返回后，最新位置必须在 ViewModelStore.clear 后成功落盘", persisted != null)
        assertEquals("p1_12", persisted!!.pid)
        assertEquals(64, persisted.offsetPx)
        assertEquals(1, persisted.page)
    }

    private fun showSinglePane(
        hostVm: NextAppHostViewModel,
        parentOwner: ViewModelStoreOwner,
        onListState: (LazyListState) -> Unit,
    ): OnBackPressedDispatcher {
        var backDispatcher: OnBackPressedDispatcher? = null
        composeRule.setContent {
            backDispatcher = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
            HiTheme(themeMode = HiThemeMode.LIGHT, seed = HiColorPresets.Brand.toSeed()) {
                CompositionLocalProvider(LocalViewModelStoreOwner provides parentOwner) {
                    val appState by hostVm.state.collectAsState()
                    val slotHolder = rememberMultiPaneSlotHolder(hostVm)
                    val layout = calculateShellPaneLayout(411f, 891f, hasDetailContent = appState.hasDetailContent)
                    MultiPaneReadingContainer(
                        paneLayout = layout,
                        appState = appState,
                        hostViewModel = hostVm,
                        slotHolder = slotHolder,
                        contentPadding = PaddingValues(0.dp),
                        persistedPaneSplit = PaneSplit.DEFAULT,
                        persistedMiddleWidthDp = null,
                        onPaneSplitChange = {},
                        onMiddleWidthChange = {},
                        forumSwitchStyle = ForumSwitchStyle.TABS,
                        onOpenSidebarDrawer = null,
                        forumContent = { _, _, _ -> },
                        detailContent = { args, chromeSpec, padding, listState, onBack ->
                            onListState(listState)
                            ThreadDetailPane(
                                args = args,
                                chromeSpec = chromeSpec,
                                onBack = onBack,
                                onOpenLogin = {},
                                listState = listState,
                                contentPadding = padding,
                            )
                        },
                    )
                }
            }
        }
        composeRule.waitForIdle()
        return requireNotNull(backDispatcher)
    }

    /**
     * R-E4 B1 回归（路径 2：三栏滚动停手 < 400ms 切帖 + 路径 3：`onCleared` 兜底）：
     * 1. 三栏下读帖 8202 滚至第 10 楼后 < 400ms 切至 8203，旧帖退场并清空 `ViewModelStore` 时挂起的保存仍完成；
     * 2. 宿主直接调用 `ViewModelStore.clear()`（模拟 Activity 销毁先清 VM）时，`onCleared()` 兜底仍将最新位置落盘。
     */
    @Test
    @Config(qualifiers = "w933dp-h696dp-xhdpi")
    fun flushOnThreePaneThreadSwitch_under400ms_andOnClearedFallback_surviveCancellation() {
        val switchSaveStarted = CompletableDeferred<Unit>()
        val switchSaveGate = CompletableDeferred<Unit>()
        val onClearedSaveStarted = CompletableDeferred<Unit>()
        val onClearedSaveGate = CompletableDeferred<Unit>()
        val savedMap = mutableMapOf<String, ReadingPositionEntity>()
        val repo = PositionTestRepository(totalPages = 3, savedPositions = savedMap).apply {
            saveHook = { entity ->
                when (entity.tid) {
                    "8202" -> {
                        switchSaveStarted.complete(Unit)
                        yield()
                        switchSaveGate.await()
                    }
                    "8204" -> {
                        onClearedSaveStarted.complete(Unit)
                        yield()
                        onClearedSaveGate.await()
                    }
                }
            }
        }
        val hostVm = NextAppHostViewModel(RecordingSettingsRepository())
        val gateway = createIdleGateway()
        val createdVms = mutableListOf<ThreadDetailViewModel>()
        val clearedVms = mutableListOf<ThreadDetailViewModel>()
        val parentOwner = createDetailTestStoreOwner(hostVm, repo, gateway, createdVms, clearedVms)
        val listStatesByTid = mutableMapOf<String, LazyListState>()

        hostVm.openThread(ThreadNavArgs(tid = "8202", title = "三栏旧帖 8202"))
        composeRule.setContent {
            HiTheme(themeMode = HiThemeMode.LIGHT, seed = HiColorPresets.Brand.toSeed()) {
                CompositionLocalProvider(LocalViewModelStoreOwner provides parentOwner) {
                    val appState by hostVm.state.collectAsState()
                    val slotHolder = rememberMultiPaneSlotHolder(hostVm)
                    val layout = calculateShellPaneLayout(933f, 696f, hasDetailContent = appState.hasDetailContent)
                    MultiPaneReadingContainer(
                        paneLayout = layout,
                        appState = appState,
                        hostViewModel = hostVm,
                        slotHolder = slotHolder,
                        contentPadding = PaddingValues(0.dp),
                        persistedPaneSplit = PaneSplit.DEFAULT,
                        persistedMiddleWidthDp = null,
                        onPaneSplitChange = {},
                        onMiddleWidthChange = {},
                        forumSwitchStyle = ForumSwitchStyle.TABS,
                        onOpenSidebarDrawer = null,
                        forumContent = { _, _, _ -> },
                        detailContent = { args, chromeSpec, padding, listState, onBack ->
                            listStatesByTid[args.tid] = listState
                            ThreadDetailPane(
                                args = args,
                                chromeSpec = chromeSpec,
                                onBack = onBack,
                                onOpenLogin = {},
                                listState = listState,
                                contentPadding = padding,
                            )
                        },
                    )
                }
            }
        }
        composeRule.waitForIdle()
        val vm8202 = createdVms.single()

        // 1. 三栏旧帖 8202 滚到第 10 楼（含标题项 index=10，offset=48），停手 < 400ms 内在中栏切到新帖 8203
        composeRule.runOnIdle { requireNotNull(listStatesByTid["8202"]).requestScrollToItem(index = 10, scrollOffset = 48) }
        composeRule.waitForIdle()
        assertTrue(repo.saveCalls.isEmpty())

        composeRule.runOnIdle { hostVm.openThread(ThreadNavArgs(tid = "8203", title = "三栏新帖 8203")) }
        composeRule.mainClock.advanceTimeBy(220L)
        composeRule.waitForIdle()
        ShadowLooper.idleMainLooper(220L, TimeUnit.MILLISECONDS)

        assertTrue("三栏切帖卸载旧帖后必须触发 saveReadingPosition", switchSaveStarted.isCompleted)
        assertTrue("旧帖 8202 的 ViewModelStore 必须已释放", clearedVms.contains(vm8202))
        assertFalse("旧帖 8202 的 viewModelScope 必须已取消", vm8202.viewModelScope.isActive)

        switchSaveGate.complete(Unit)
        composeRule.waitForIdle()
        ShadowLooper.idleMainLooper()

        val persistedSwitch = savedMap["8202"]
        assertTrue("三栏切帖（<400ms）后旧帖最新阅读位置必须落盘", persistedSwitch != null)
        assertEquals("p1_10", persistedSwitch!!.pid)
        assertEquals(48, persistedSwitch.offsetPx)

        // 2. 直接清空 ViewModelStore 触发 onCleared() 兜底（模拟 Activity 销毁先取消 viewModelScope 再走 onCleared）
        val directStore = ViewModelStore()
        val directFactory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T = ThreadDetailViewModel(repo, gateway) as T
        }
        val directVm = ViewModelProvider(directStore, directFactory)[ThreadDetailViewModel::class.java]
        composeRule.runOnIdle { directVm.bindArgs(ThreadNavArgs(tid = "8204", title = "onCleared 兜底帖")) }
        composeRule.waitForIdle()
        ShadowLooper.idleMainLooper()

        composeRule.runOnIdle { directVm.onReadingPositionChanged(page = 1, postId = "p1_15", scrollOffsetPx = 72) }
        composeRule.waitForIdle()
        assertNull("未满去抖窗口前尚未落盘", savedMap["8204"])

        composeRule.runOnIdle { directStore.clear() }
        composeRule.waitForIdle()
        ShadowLooper.idleMainLooper()

        assertTrue("onCleared() 兜底必须触发 saveReadingPosition", onClearedSaveStarted.isCompleted)
        assertFalse(directVm.viewModelScope.isActive)

        onClearedSaveGate.complete(Unit)
        composeRule.waitForIdle()
        ShadowLooper.idleMainLooper()

        val persistedCleared = savedMap["8204"]
        assertTrue("onCleared() 兜底必须在 viewModelScope 已取消后仍将最新位置落盘", persistedCleared != null)
        assertEquals("p1_15", persistedCleared!!.pid)
        assertEquals(72, persistedCleared.offsetPx)
    }

    private fun createDetailTestStoreOwner(
        hostVm: NextAppHostViewModel,
        repo: ThreadDetailRepository,
        gateway: SiteAccessGateway,
        createdVms: MutableList<ThreadDetailViewModel>,
        clearedVms: MutableList<ThreadDetailViewModel>,
    ): ViewModelStoreOwner {
        val factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T = when {
                modelClass.isAssignableFrom(NextAppHostViewModel::class.java) -> hostVm as T
                modelClass.isAssignableFrom(ThreadDetailViewModel::class.java) ->
                    ThreadDetailViewModel(repo, gateway).also { vm ->
                        createdVms.add(vm)
                        vm.addCloseable(Closeable { clearedVms.add(vm) })
                    } as T
                else -> throw IllegalArgumentException("Unexpected ViewModel: $modelClass")
            }
        }
        return object : ViewModelStoreOwner, HasDefaultViewModelProviderFactory {
            override val viewModelStore: ViewModelStore = ViewModelStore()
            override val defaultViewModelProviderFactory: ViewModelProvider.Factory = factory
        }
    }

    private class PositionTestRepository(
        private val totalPages: Int,
        private val savedPositions: MutableMap<String, ReadingPositionEntity> = mutableMapOf(),
    ) : ThreadDetailRepository {
        val saveCalls = CopyOnWriteArrayList<ReadingPositionEntity>()
        var pageDelayHook: (suspend (Int) -> Unit)? = null
        var saveHook: (suspend (ReadingPositionEntity) -> Unit)? = null

        override suspend fun loadPage(
            tid: String,
            page: Int,
            filter: ThreadDetailFilter,
            recordHistory: Boolean,
            forumName: String?,
            priority: AccessPriority,
        ): ThreadDetailLoadResult {
            pageDelayHook?.invoke(page)
            val resolvedPage = page.coerceIn(1, totalPages)
            val floors = (1..20).map { idx ->
                val floorNum = (resolvedPage - 1) * 20 + idx
                PostFloor(
                    postId = "p${resolvedPage}_$idx",
                    floor = floorNum,
                    page = resolvedPage,
                    uid = if (idx == 1 || filter is ThreadDetailFilter.AuthorOnly) "1001" else "${1000 + idx}",
                    author = if (idx == 1) "楼主" else "坛友$idx",
                    avatarUrl = null,
                    timePost = "2026-11-26 10:${idx.toString().padStart(2, '0')}",
                    isWarned = false,
                    postStatus = null,
                    signature = null,
                    poll = null,
                    blocks = listOf(
                        ContentBlock.Text(
                            listOf(
                                InlineSpan.Plain(
                                    "第 $resolvedPage 页第 $idx 楼正文内容：用于确保整页高度足以自由滚动到任意中间楼层与精确像素偏移量，" +
                                        "验证首轮恢复门闩、阅读位置记忆与重新打开后的楼层定位。",
                                ),
                            ),
                        ),
                    ),
                )
            }
            return ThreadDetailLoadResult.Success(
                page = ThreadDetailPage(
                    tid = tid,
                    fid = 2,
                    title = "阅读位置测试帖",
                    page = resolvedPage,
                    lastPage = totalPages,
                    floors = floors,
                    postsPerPageEstimate = 20,
                    meta = DiscuzPageMeta(
                        session = DiscuzSessionInfo(true, "1001", "楼主"),
                        formhash = "fh123456",
                        errorMessage = null,
                        promptCounts = PromptCounts(),
                    ),
                    hasPostList = true,
                ),
                filter = filter,
                threadAuthorId = "1001",
            )
        }

        override suspend fun loadLastPage(tid: String, recordHistory: Boolean, forumName: String?, priority: AccessPriority) =
            loadPage(tid, totalPages, ThreadDetailFilter.All, recordHistory, forumName, priority)

        override suspend fun loadByPostId(pid: String, tid: String?, recordHistory: Boolean, forumName: String?, priority: AccessPriority): ThreadDetailLoadResult {
            val page = Regex("p(\\d+)_").find(pid)?.groupValues?.get(1)?.toIntOrNull() ?: 1
            val res = loadPage(tid ?: "8001", page, ThreadDetailFilter.All, recordHistory, forumName, priority)
            return if (res is ThreadDetailLoadResult.Success) res.copy(targetPostId = pid) else res
        }

        override suspend fun getReadingPosition(tid: String): ReadingPositionEntity? = savedPositions[tid]

        override suspend fun saveReadingPosition(
            tid: String,
            page: Int,
            pid: String,
            offsetPx: Int,
            filterMode: ReadingFilterMode,
            filterUid: String?,
            filterUserName: String?,
        ) {
            val entity = ReadingPositionEntity(tid, page, pid, offsetPx, filterMode, filterUid, filterUserName, System.currentTimeMillis())
            saveHook?.invoke(entity)
            savedPositions[tid] = entity
            saveCalls += entity
        }

        override fun observeFloors(floorsFlow: Flow<List<PostFloor>>): Flow<List<ThreadDetailFloorItem>> =
            floorsFlow.map { list -> list.map { ThreadDetailFloorItem(it, isAuthorBlocked = false) } }

        override fun observeVisibleFloors(floorsFlow: Flow<List<PostFloor>>): Flow<List<ThreadDetailFloorItem>> = observeFloors(floorsFlow)
        override fun mapFloorsWithBlacklist(floors: List<PostFloor>, blockedUsernames: Set<String>?): List<ThreadDetailFloorItem> =
            floors.map { ThreadDetailFloorItem(it, isAuthorBlocked = false) }
        override fun filterBlockedFloors(floors: List<PostFloor>, blockedUsernames: Set<String>?): List<PostFloor> = floors
        override suspend fun submitPollVote(fid: Int, tid: String, formhash: String, optionIds: List<String>, maxChoices: Int?, priority: AccessPriority): PollVoteResult =
            throw UnsupportedOperationException()
    }

    companion object {
        private fun createIdleGateway() = SiteAccessGateway(
            client = OkHttpClient(),
            detector = ChallengeDetector(),
            solver = ChallengeSolver { SolveResult.Cancelled },
        )
    }
}
