package net.jejer.hipda.feature.search

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.jejer.hipda.data.account.SavedAccount
import net.jejer.hipda.data.auth.AuthRepository
import net.jejer.hipda.data.auth.AuthRequiredReason
import net.jejer.hipda.data.auth.AuthState
import net.jejer.hipda.data.auth.LoginResult
import net.jejer.hipda.data.auth.SilentReloginResult
import net.jejer.hipda.data.network.ChallengeDetector
import net.jejer.hipda.data.network.access.AccessPriority
import net.jejer.hipda.data.network.access.ChallengeSolver
import net.jejer.hipda.data.network.access.SiteAccessGateway
import net.jejer.hipda.data.network.access.SolveResult
import net.jejer.hipda.data.search.*
import net.jejer.hipda.data.settings.*
import net.jejer.hipda.data.user.BlacklistRepository
import net.jejer.hipda.feature.common.LocalPaneSnackbarController
import net.jejer.hipda.feature.common.LocalResolvingSearchPostId
import net.jejer.hipda.feature.common.SingleHostPaneSnackbarController
import net.jejer.hipda.feature.common.ThreadNavArgs
import net.jejer.hipda.feature.mine.PagedTabState
import net.jejer.hipda.parser.common.DiscuzPageMeta
import net.jejer.hipda.parser.common.DiscuzSessionInfo
import net.jejer.hipda.parser.common.PromptCounts
import net.jejer.hipda.parser.search.SearchItem
import net.jejer.hipda.parser.search.SearchPage
import net.jejer.hipda.testing.withAnimatorDurationScale
import net.jejer.hipda.ui.designsystem.HiColorPresets
import net.jejer.hipda.ui.designsystem.HiTheme
import net.jejer.hipda.ui.designsystem.HiThemeMode
import net.jejer.hipda.ui.designsystem.feedback.HiSnackbarHost
import net.jejer.hipda.ui.designsystem.glass.assertGlassSurfaceCountAtMost
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** 搜索页核心交互自动化测试（验收 1：初始态无空态、最近搜索删除撤销、可打断筛选面板与减动效 0ms、0 结果区分筛选、站内链接识别与反例、分页）。 */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34], qualifiers = "w411dp-h891dp-xhdpi")
class SearchPaneTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun initialState_withEmptyHistory_hidesRecentHeadingAndNeverShowsEmptyState() {
        val harness = SearchTestHarness(initialHistory = emptyList())
        composeRule.setContent {
            SearchTestHost(harness.viewModel)
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText("关键词或帖子链接").assertIsDisplayed()
        composeRule.onNodeWithText("全部版块").assertIsDisplayed()
        composeRule.onNodeWithText("标题").assertIsDisplayed()
        composeRule.onNodeWithText("全文").assertIsDisplayed()
        composeRule.onNodeWithText("筛选").assertIsDisplayed()
        composeRule.onNodeWithText("最近搜索").assertDoesNotExist()
        composeRule.onNodeWithText("没有找到相关内容").assertDoesNotExist()
        composeRule.assertGlassSurfaceCountAtMost(0)
    }

    @Test
    fun recentHistory_deleteImmediatelyAndUndoRestoresOriginalPosition() {
        val harness = SearchTestHarness(initialHistory = listOf("折叠屏", "键盘", "咖啡"))
        composeRule.setContent {
            SearchTestHost(harness.viewModel)
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText("最近搜索").assertIsDisplayed()
        composeRule.onNodeWithText("键盘").assertIsDisplayed()

        // 点击第二条（“键盘”）右侧 × 删除按钮
        composeRule.onAllNodesWithContentDescription("删除")[1].performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithText("键盘").assertDoesNotExist()
        assertEquals(listOf("折叠屏", "咖啡"), harness.historyFlow.value)
        composeRule.onNodeWithText("已删除").assertIsDisplayed()
        composeRule.onNodeWithText("撤销").assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithText("键盘").assertIsDisplayed()
        assertEquals(listOf("折叠屏", "键盘", "咖啡"), harness.historyFlow.value)
    }

    @Test
    fun recentHistory_consecutiveDeletes_undoRestoresOnlyLatestAndInvalidatesPrevious() {
        val harness = SearchTestHarness(initialHistory = listOf("折叠屏", "键盘", "咖啡"))
        val emittedTokens = mutableListOf<SearchHistoryUndoToken>()
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined)
        val collectJob = scope.launch {
            harness.viewModel.snackbarEvents.collect {
                if (it is SearchSnackbarEvent.HistoryDeleted) emittedTokens += it.token
            }
        }
        try {
            composeRule.setContent { SearchTestHost(harness.viewModel) }
            composeRule.waitForIdle()

            // 连续快速删除 "折叠屏" 与 "键盘"（上一条 Snackbar 立即替换失效）
            composeRule.onAllNodesWithContentDescription("删除")[0].performClick()
            composeRule.waitForIdle()
            composeRule.onAllNodesWithContentDescription("删除")[0].performClick()
            composeRule.waitForIdle()

            assertEquals(2, emittedTokens.size)
            assertEquals(listOf("咖啡"), harness.historyFlow.value)

            // 前一次删除令牌已确认，调用 undoDeleteHistory 无效
            harness.viewModel.undoDeleteHistory(emittedTokens[0].id)
            composeRule.waitForIdle()
            assertEquals(listOf("咖啡"), harness.historyFlow.value)

            // 点当前 Snackbar "撤销" 只恢复最新的 "键盘" 并回到 "咖啡" 之前
            composeRule.onNodeWithText("撤销").assertIsDisplayed().performClick()
            composeRule.waitForIdle()

            assertEquals(listOf("键盘", "咖啡"), harness.historyFlow.value)
            composeRule.onNodeWithText("键盘").assertIsDisplayed()
            composeRule.onNodeWithText("折叠屏").assertDoesNotExist()
        } finally {
            collectJob.cancel()
        }
    }

    @Test
    fun rE10R2S1_recentHistory_researchPromotesOldQuery_deleteAndUndoRestoresAtFirstPosition() {
        val harness = SearchTestHarness(initialHistory = listOf("苹果", "香蕉", "咖啡"))
        composeRule.setContent { SearchTestHost(harness.viewModel) }
        composeRule.waitForIdle()

        // 1. 初始 ["苹果", "香蕉", "咖啡"] 已建立秩表 {苹果:0, 香蕉:1, 咖啡:2}（先删再撤确保建秩且令牌已消费清空）
        composeRule.onAllNodesWithContentDescription("删除")[1].performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("撤销").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        assertEquals(listOf("苹果", "香蕉", "咖啡"), harness.historyFlow.value)

        // 2. 重搜旧词 "咖啡" 使其提升至首位 ["咖啡", "苹果", "香蕉"]，清空输入回到最近搜索列表
        composeRule.onNodeWithText("咖啡").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        composeRule.runOnIdle { harness.viewModel.clearQuery() }
        composeRule.waitForIdle()
        assertEquals(listOf("咖啡", "苹果", "香蕉"), harness.historyFlow.value)

        // 3. 无活跃令牌下删除首位 "咖啡" 后立即点「撤销」-> 必须恢复回第 1 位而非按旧秩错落末尾
        composeRule.onAllNodesWithContentDescription("删除")[0].performClick()
        composeRule.waitForIdle()
        assertEquals(listOf("苹果", "香蕉"), harness.historyFlow.value)

        composeRule.onNodeWithText("撤销").assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        assertEquals(listOf("咖啡", "苹果", "香蕉"), harness.historyFlow.value)
        val pCoffee = composeRule.onNodeWithText("咖啡").fetchSemanticsNode().positionInRoot
        val pApple = composeRule.onNodeWithText("苹果").fetchSemanticsNode().positionInRoot
        val pBanana = composeRule.onNodeWithText("香蕉").fetchSemanticsNode().positionInRoot
        val coffeeBeforeApple = pCoffee.y < pApple.y || (pCoffee.y == pApple.y && pCoffee.x < pApple.x)
        val appleBeforeBanana = pApple.y < pBanana.y || (pApple.y == pBanana.y && pApple.x < pBanana.x)
        assertTrue("重搜提升后的“咖啡”撤销后必须回到第 1 位（coffee=$pCoffee, apple=$pApple, banana=$pBanana）", coffeeBeforeApple && appleBeforeBanana)
    }

    @Test
    fun rM6PolishS1_unmountingSearchPaneWhileUndoInFlight_expiresTokenAndRebuildsRanks() {
        val harness = SearchTestHarness(initialHistory = listOf("苹果", "香蕉", "咖啡"))
        val emittedTokens = mutableListOf<SearchHistoryUndoToken>()
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined)
        val collectJob = scope.launch {
            harness.viewModel.snackbarEvents.collect {
                if (it is SearchSnackbarEvent.HistoryDeleted) emittedTokens += it.token
            }
        }
        var showSearchPane by mutableStateOf(true)
        try {
            composeRule.setContent {
                if (showSearchPane) SearchTestHost(harness.viewModel)
            }
            composeRule.waitForIdle()

            // 删除 "苹果" 后 10 秒撤销条在途（不推进超时）立即切离页面
            composeRule.onAllNodesWithContentDescription("删除")[0].performClick()
            composeRule.waitForIdle()
            assertEquals(1, emittedTokens.size)
            assertEquals(listOf("香蕉", "咖啡"), harness.historyFlow.value)
            composeRule.onNodeWithText("已删除").assertIsDisplayed()

            showSearchPane = false
            composeRule.waitForIdle()

            // 切离取消 LaunchedEffect 后 try/finally 必须已过期旧令牌，旧令牌无法再撤回
            harness.viewModel.undoDeleteHistory(emittedTokens[0].id)
            composeRule.waitForIdle()
            assertEquals("切离页面后旧撤销令牌必须失效，绝不得恢复“苹果”", listOf("香蕉", "咖啡"), harness.historyFlow.value)

            // 回到搜索页并重搜旧词 "咖啡" 升至首位 -> 因活跃令牌已归 false，秩表应重建为 {咖啡:0, 香蕉:1}
            showSearchPane = true
            composeRule.waitForIdle()
            composeRule.onNodeWithText("咖啡").assertIsDisplayed().performClick()
            composeRule.waitForIdle()
            composeRule.runOnIdle { harness.viewModel.clearQuery() }
            composeRule.waitForIdle()
            assertEquals(listOf("咖啡", "香蕉"), harness.historyFlow.value)

            // 删除首位 "咖啡" 后点撤销 -> 必须恢复回第 1 位而非按过期旧秩落回末尾
            composeRule.onAllNodesWithContentDescription("删除")[0].performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithText("撤销").assertIsDisplayed().performClick()
            composeRule.waitForIdle()

            assertEquals(listOf("咖啡", "香蕉"), harness.historyFlow.value)
            val pCoffee = composeRule.onNodeWithText("咖啡").fetchSemanticsNode().positionInRoot
            val pBanana = composeRule.onNodeWithText("香蕉").fetchSemanticsNode().positionInRoot
            assertTrue("重排后撤销首位“咖啡”必须回到第 1 位（coffee=$pCoffee, banana=$pBanana）", pCoffee.y < pBanana.y || (pCoffee.y == pBanana.y && pCoffee.x < pBanana.x))
        } finally {
            collectJob.cancel()
        }
    }

    @Test
    fun rM6PolishS1_refreshErrorPreemptingUndo_invalidatesTokenAndAllowsRankRebuild() {
        val harness = SearchTestHarness(initialHistory = listOf("苹果", "香蕉", "咖啡"))
        harness.nextSearchResult = SearchResult.Success(
            page = 1,
            fullText = false,
            searchPage = SearchPage(
                searchId = "sid-s1",
                maxPage = 1,
                items = listOf(SearchItem("901", null, "初始结果", null, "alice", "1", null, "刚刚", "Discovery")),
                meta = emptyMeta(),
            ),
        )
        val emittedTokens = mutableListOf<SearchHistoryUndoToken>()
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined)
        val uiCollectJob = scope.launch { harness.viewModel.uiState.collect {} }
        val eventCollectJob = scope.launch {
            harness.viewModel.snackbarEvents.collect {
                if (it is SearchSnackbarEvent.HistoryDeleted) emittedTokens += it.token
            }
        }
        try {
            // 1. 先提交一次带结果搜索，再删除 "香蕉"（不挂载 SearchPane，隔离验证 ViewModel RefreshError 路径的 undoManager.invalidate()）
            harness.viewModel.submitHistoryQuery("苹果")
            org.robolectric.shadows.ShadowLooper.runUiThreadTasksIncludingDelayedTasks()
            harness.viewModel.deleteHistory("香蕉")
            org.robolectric.shadows.ShadowLooper.runUiThreadTasksIncludingDelayedTasks()
            assertEquals(1, emittedTokens.size)
            assertEquals(listOf("苹果", "咖啡"), harness.historyFlow.value)

            // 2. 刷新报错触发 RefreshError 顶替撤销条 -> 必须同步 invalidate() 活跃令牌
            harness.nextSearchResult = SearchError.NetworkError("offline")
            harness.viewModel.refresh()
            org.robolectric.shadows.ShadowLooper.runUiThreadTasksIncludingDelayedTasks()

            // 旧令牌必须立即失效
            harness.viewModel.undoDeleteHistory(emittedTokens[0].id)
            org.robolectric.shadows.ShadowLooper.runUiThreadTasksIncludingDelayedTasks()
            assertEquals("刷新报错顶替后旧令牌必须失效", listOf("苹果", "咖啡"), harness.historyFlow.value)

            // 3. 随后重搜 "咖啡" 升至首位，再删再撤 -> 秩表已重建，必须恢复到第 1 位
            harness.nextSearchResult = SearchResult.Success(1, false, SearchPage("sid-2", 1, emptyList(), emptyMeta()))
            harness.viewModel.submitHistoryQuery("咖啡")
            org.robolectric.shadows.ShadowLooper.runUiThreadTasksIncludingDelayedTasks()
            assertEquals(listOf("咖啡", "苹果"), harness.historyFlow.value)

            harness.viewModel.deleteHistory("咖啡")
            org.robolectric.shadows.ShadowLooper.runUiThreadTasksIncludingDelayedTasks()
            assertEquals(2, emittedTokens.size)
            harness.viewModel.undoDeleteHistory(emittedTokens[1].id)
            org.robolectric.shadows.ShadowLooper.runUiThreadTasksIncludingDelayedTasks()

            assertEquals("RefreshError invalidate 后重排撤销首位必须回到第 1 位", listOf("咖啡", "苹果"), harness.historyFlow.value)
        } finally {
            eventCollectJob.cancel()
            uiCollectJob.cancel()
        }
    }

    @Test
    fun filterPanel_expandAndCollapse_isInterruptibleMidAnimation() {
        val harness = SearchTestHarness(initialHistory = listOf("折叠屏"))
        composeRule.setContent {
            SearchTestHost(harness.viewModel)
        }
        composeRule.waitForIdle()

        // 关闭自动时钟，展开筛选面板并在半途打断收起，验证下方列表锚点位置连续无跳变
        composeRule.mainClock.autoAdvance = false
        val yBefore = composeRule.onNodeWithText("最近搜索").fetchSemanticsNode().positionInRoot.y
        composeRule.onNodeWithText("全部版块").performClick()
        val ys = mutableListOf(yBefore)
        repeat(4) {
            composeRule.mainClock.advanceTimeByFrame()
            ys += composeRule.onNodeWithText("最近搜索").fetchSemanticsNode().positionInRoot.y
        }
        assertTrue("展开中途列表应向下让位，实测：$ys", ys.last() > yBefore + 1f)

        // 中途打断：再次点击“全部版块”立即反向收起
        composeRule.onAllNodesWithText("全部版块")[0].performClick()
        repeat(20) {
            composeRule.mainClock.advanceTimeByFrame()
            ys += composeRule.onNodeWithText("最近搜索").fetchSemanticsNode().positionInRoot.y
        }
        composeRule.mainClock.autoAdvance = true
        composeRule.waitForIdle()

        val maxSingleFrameJumpPx = ys.zipWithNext { a, b -> kotlin.math.abs(b - a) }.maxOrNull() ?: 0f
        val maxAllowedPx = with(composeRule.density) { 48.dp.toPx() }
        assertTrue("打断展开/收起时相邻帧位移应连续，实测 maxJump=$maxSingleFrameJumpPx px", maxSingleFrameJumpPx <= maxAllowedPx)
        composeRule.onNodeWithText("Discovery").assertDoesNotExist()
    }

    @Test
    fun filterPanel_underReducedMotion_settlesWithinSingleFrame() = withAnimatorDurationScale(0f) {
        val harness = SearchTestHarness(initialHistory = listOf("折叠屏"))
        setContent { SearchTestHost(harness.viewModel) }
        waitForIdle()

        mainClock.autoAdvance = false
        val yInitial = onNodeWithText("最近搜索").fetchSemanticsNode().positionInRoot.y
        onNodeWithText("全部版块").performClick()
        mainClock.advanceTimeByFrame() // 触发重组与 0ms 过渡启动
        mainClock.advanceTimeByFrame() // 0ms 过渡立即到位，零中间帧
        onNodeWithText("Discovery").assertIsDisplayed()
        val yExpanded = onNodeWithText("最近搜索").fetchSemanticsNode().positionInRoot.y
        assertTrue("展开后列表应让位", yExpanded > yInitial + 1f)
        mainClock.advanceTimeByFrame()
        assertEquals("减动效下应无残留中间帧", yExpanded, onNodeWithText("最近搜索").fetchSemanticsNode().positionInRoot.y, 0.5f)

        onAllNodesWithText("全部版块")[0].performClick()
        mainClock.advanceTimeByFrame()
        mainClock.advanceTimeByFrame()
        onNodeWithText("Discovery").assertDoesNotExist()
        assertEquals("减动效收起应立即复位", yInitial, onNodeWithText("最近搜索").fetchSemanticsNode().positionInRoot.y, 0.5f)
        mainClock.autoAdvance = true
    }

    @Test
    fun zeroResults_distinguishesWithAndWithoutActiveFilters() {
        val harness = SearchTestHarness(initialHistory = emptyList())
        harness.nextSearchResult = SearchResult.Success(
            page = 1,
            fullText = false,
            searchPage = SearchPage("sid-0", 1, emptyList(), emptyMeta()),
        )
        composeRule.setContent { SearchTestHost(harness.viewModel) }
        composeRule.waitForIdle()

        // 1. 标题模式 0 条结果：显示“没有找到相关内容” + 一键“改搜全文”
        composeRule.onNodeWithText("关键词或帖子链接").performTextInput("不存在的关键词")
        composeRule.onNodeWithText("不存在的关键词").performImeAction()
        composeRule.waitForIdle()

        composeRule.onNodeWithText("没有找到相关内容").assertIsDisplayed()
        composeRule.onNodeWithText("改搜全文").assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        // 切到全文模式后若仍 0 条且无筛选，不显示“清除筛选”
        assertEquals(true, harness.lastFullText)
        composeRule.onNodeWithText("没有找到相关内容").assertIsDisplayed()
        composeRule.onNodeWithText("清除筛选").assertDoesNotExist()

        // 2. 开启版块筛选（Discovery）后仍 0 条：显示“没有找到相关内容” + “清除筛选”
        composeRule.onNodeWithText("全部版块").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Discovery").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithText("没有找到相关内容").assertIsDisplayed()
        composeRule.onNodeWithText("清除筛选").assertIsDisplayed()

        // 3. 点击“清除筛选”后重新搜索并展示恢复结果
        harness.nextSearchResult = SearchResult.Success(
            page = 1,
            fullText = false,
            searchPage = SearchPage(
                searchId = "sid-1",
                maxPage = 1,
                items = listOf(SearchItem("3001", null, "恢复后的搜索结果", null, "alice", "1", null, "刚刚", "Discovery")),
                meta = emptyMeta(),
            ),
        )
        composeRule.onNodeWithText("清除筛选").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithText("恢复后的搜索结果").assertIsDisplayed()
        assertEquals(null, harness.lastForumId)
        assertEquals(true, harness.lastFullText)
    }

    @Test
    fun linkDetection_routesValidHttpLinksAndBlocksDangerousSchemesInUi() {
        val harness = SearchTestHarness(initialHistory = emptyList())
        val openedThreads = mutableListOf<ThreadNavArgs>()
        val openedForums = mutableListOf<Int>()
        val openedUsers = mutableListOf<Pair<String, String>>()

        composeRule.setContent {
            SearchTestHost(
                viewModel = harness.viewModel,
                onOpenThread = openedThreads::add,
                onOpenForum = openedForums::add,
                onOpenUserProfile = { uid, name -> openedUsers += uid to name },
            )
        }
        composeRule.waitForIdle()

        val inputNode = composeRule.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.EditableText))

        // 合法站内帖子链接
        inputNode.performTextReplacement("https://www.4d4y.com/forum/viewthread.php?tid=3478055")
        composeRule.waitForIdle()
        composeRule.onNodeWithText("直达帖子 #3478055").assertIsDisplayed().performClick()
        assertEquals(listOf(ThreadNavArgs(tid = "3478055")), openedThreads)

        // 合法站内版块链接
        inputNode.performTextReplacement("http://www.hi-pda.com/forum/forumdisplay.php?fid=2")
        composeRule.waitForIdle()
        composeRule.onNodeWithText("直达版块 #2").assertIsDisplayed().performClick()
        assertEquals(listOf(2), openedForums)

        // 合法站内用户链接
        inputNode.performTextReplacement("https://www.4d4y.com/forum/space.php?uid=10000")
        composeRule.waitForIdle()
        composeRule.onNodeWithText("查看用户主页 #10000").assertIsDisplayed().performClick()
        assertEquals(listOf("10000" to ""), openedUsers)

        // 危险 scheme（含携带 4d4y.com 路径载荷）、大小写/控制字符变体与站外同路径域名一律不显示“打开这个链接”
        val dangerousInputs = listOf(
            "javascript:alert(1)",
            "javascript://www.4d4y.com/forum/viewthread.php?tid=3478055",
            "JAVASCRIPT://www.4d4y.com/forum/viewthread.php?tid=3478055",
            "intent://scan/#Intent;scheme=zxing;end",
            "intent://www.4d4y.com/forum/viewthread.php?tid=3478055#Intent;scheme=https;end",
            "file:///etc/hosts",
            "file://www.4d4y.com/forum/viewthread.php?tid=3478055",
            "content://media/external/images/media/1",
            "content://www.4d4y.com/forum/viewthread.php?tid=3478055",
            "data:text/html,<script>alert(1)</script>",
            "data:text/html,https://www.4d4y.com/forum/viewthread.php?tid=3478055",
            "mailto:qa@example.com",
            "mailto:qa@4d4y.com?subject=https://www.4d4y.com/forum/viewthread.php?tid=3478055",
            " https://www.4d4y.com/forum/viewthread.php?tid=3478055",
            "\thttps://www.4d4y.com/forum/viewthread.php?tid=3478055",
            "https://www.4d4y.com/forum/viewthread.php?tid=3478055\n",
            "https://www.4d4y.com/forum/viewthread.php?tid=3478055\u0000",
            "https://evil.com/forum/viewthread.php?tid=3478055",
        )
        for (bad in dangerousInputs) {
            inputNode.performTextReplacement(bad)
            composeRule.waitForIdle()
            composeRule.onNodeWithText("直达帖子", substring = true).assertDoesNotExist()
            composeRule.onNodeWithText("直达版块", substring = true).assertDoesNotExist()
            composeRule.onNodeWithText("查看用户主页", substring = true).assertDoesNotExist()
            composeRule.onNodeWithText("直达指定楼层", substring = true).assertDoesNotExist()
        }
        assertEquals(1, openedThreads.size)
        assertEquals(1, openedForums.size)
        assertEquals(1, openedUsers.size)
    }

    @Test
    fun searchResults_autoLoadsShortFirstPageAndOpensThreadWithTargetPid() {
        val harness = SearchTestHarness(initialHistory = emptyList())
        harness.pagedResults[1] = SearchResult.Success(
            page = 1,
            fullText = true,
            searchPage = SearchPage(
                searchId = "sid-page",
                maxPage = 2,
                items = listOf(SearchItem("5001", "88001", "第一页匹配主题", "匹配正文片段", "alice", "1", null, "10分钟前", "Geek Talks")),
                meta = emptyMeta(),
            ),
        )
        harness.pagedResults[2] = SearchResult.Success(
            page = 2,
            fullText = true,
            searchPage = SearchPage(
                searchId = "sid-page",
                maxPage = 2,
                items = listOf(SearchItem("5002", "88002", "第二页匹配主题", "第二页片段", "bob", "2", null, "1小时前", "Discovery")),
                meta = emptyMeta(),
            ),
        )
        val opened = mutableListOf<ThreadNavArgs>()
        composeRule.setContent { SearchTestHost(harness.viewModel, onOpenThread = opened::add) }
        composeRule.waitForIdle()

        val inputNode = composeRule.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.EditableText))
        inputNode.performTextInput("折叠屏")
        inputNode.performImeAction()
        composeRule.waitForIdle()

        composeRule.onNodeWithText("第一页匹配主题").assertIsDisplayed()
        composeRule.onNodeWithText("加载更多").assertDoesNotExist()
        composeRule.onNodeWithText("没有更多了").assertIsDisplayed()
        composeRule.onNodeWithText("第二页匹配主题").assertIsDisplayed().performClick()
        assertEquals("sid-page", harness.lastSearchId)
        assertEquals(listOf(ThreadNavArgs("5002", "第二页匹配主题", 0, "Discovery", "bob", "88002", highlightQuery = "折叠屏")), opened)
    }

    @Test
    fun searchResults_stalledDuplicateNextPage_pausesShortListAutoLoadAndResumesOnLoadMoreButton() {
        val harness = SearchTestHarness(initialHistory = emptyList())
        val firstItem = SearchItem("5001", "88001", "第一页匹配主题", "匹配正文片段", "alice", "1", null, "10分钟前", "Geek Talks")
        harness.pagedResults[1] = SearchResult.Success(1, true, SearchPage("sid-stall", 5, listOf(firstItem), emptyMeta()))
        // 第 2 页返回全量重复项（无新条目但服务端仍声明 maxPage=5），短列表续载必须暂停，不得继续狂拉第 3/4/5 页
        harness.pagedResults[2] = SearchResult.Success(2, true, SearchPage("sid-stall", 5, listOf(firstItem), emptyMeta()))
        harness.pagedResults[3] = SearchResult.Success(
            3,
            true,
            SearchPage("sid-stall", 3, listOf(SearchItem("5003", "88003", "第三页新匹配主题", "新内容", "carol", "3", null, "昨天", "Discovery")), emptyMeta()),
        )
        composeRule.setContent { SearchTestHost(harness.viewModel) }
        composeRule.waitForIdle()

        val inputNode = composeRule.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.EditableText))
        inputNode.performTextInput("折叠屏")
        inputNode.performImeAction()
        composeRule.waitForIdle()

        assertEquals("无增量续载后必须立刻停在第 2 页，不得自动连拉第 3 页", listOf(1, 2), harness.requestedPages)
        assertTrue(harness.viewModel.uiState.value.results.autoLoadMorePaused)
        composeRule.onNodeWithText("加载更多").assertIsDisplayed().assertHeightIsAtLeast(48.dp).performClick()
        composeRule.waitForIdle()

        assertEquals(listOf(1, 2, 3), harness.requestedPages)
        composeRule.onNodeWithText("第三页新匹配主题").assertIsDisplayed()
        composeRule.onNodeWithText("没有更多了").assertIsDisplayed()
        composeRule.onNodeWithText("加载更多").assertDoesNotExist()
    }

    @Test
    fun clearingAuthorWithEmptyQuery_resetsSubmittedStateToInitial() {
        val harness = SearchTestHarness(initialHistory = listOf("折叠屏"))
        composeRule.setContent { SearchTestHost(harness.viewModel) }
        composeRule.waitForIdle()

        composeRule.onNodeWithText("筛选").performClick()
        val author = composeRule.onNode(hasSetTextAction() and hasContentDescription("作者"))
        author.performTextInput("linus_cn")
        val submit = composeRule.onNodeWithContentDescription("搜索")
        val minTouchPx = with(composeRule.density) { 48.dp.toPx() } - 0.5f
        assertTrue(author.fetchSemanticsNode().touchBoundsInRoot.height >= minTouchPx)
        assertTrue(submit.fetchSemanticsNode().touchBoundsInRoot.height >= minTouchPx)
        assertTrue(submit.fetchSemanticsNode().touchBoundsInRoot.width >= minTouchPx)
        submit.performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("没有找到相关内容").assertIsDisplayed()

        composeRule.onNodeWithText("筛选 · 1").performClick()
        composeRule.onNodeWithContentDescription("清除").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("没有找到相关内容").assertDoesNotExist()
        composeRule.onNodeWithText("最近搜索").assertIsDisplayed()
    }

    /** #3 & #4：搜索结果项单击 openLastPage=false、长按 openLastPage=true；点顶栏非输入框空白区滚回顶部。 */
    @Test
    fun searchResults_longPressOpensLastPage_andTapTopBarBlankAreaScrollsToTop() {
        val harness = SearchTestHarness(initialHistory = emptyList())
        val items = (1..25).map { idx ->
            SearchItem("${6000 + idx}", "${90000 + idx}", "搜索长按与滚顶帖 $idx", "摘要 $idx", "alice", "1", null, "刚刚", "Discovery")
        }
        harness.nextSearchResult = SearchResult.Success(1, true, SearchPage("sid-long", 1, items, emptyMeta()))
        val opened = mutableListOf<ThreadNavArgs>()
        var listState: androidx.compose.foundation.lazy.LazyListState? = null

        composeRule.setContent {
            val state = androidx.compose.foundation.lazy.rememberLazyListState()
            listState = state
            SearchTestHost(harness.viewModel, onOpenThread = opened::add, listState = state)
        }
        composeRule.waitForIdle()

        val inputNode = composeRule.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.EditableText))
        inputNode.performTextInput("滚顶")
        inputNode.performImeAction()
        composeRule.waitForIdle()

        // 单击 vs 长按
        val firstRow = composeRule.onNodeWithText("搜索长按与滚顶帖 1").assertIsDisplayed()
        firstRow.performClick()
        assertEquals(false, opened.last().openLastPage)
        assertEquals("6001", opened.last().tid)

        firstRow.performTouchInput { longClick() }
        composeRule.waitForIdle()
        assertEquals(true, opened.last().openLastPage)
        assertEquals("6001", opened.last().tid)

        // 先滚至第 14 条，点筛选胶囊「全部版块」不得触发滚顶
        val lazyState = requireNotNull(listState)
        composeRule.runOnIdle { lazyState.requestScrollToItem(14, 20) }
        composeRule.waitForIdle()
        assertTrue(lazyState.firstVisibleItemIndex >= 14)

        composeRule.onNodeWithText("全部版块").performClick()
        composeRule.waitForIdle()
        assertTrue("点击筛选胶囊不得误触发滚顶", lazyState.firstVisibleItemIndex >= 14)
        // 收起筛选面板
        composeRule.onAllNodesWithText("全部版块")[0].performClick()
        composeRule.waitForIdle()

        // 点击顶栏筛选行中间空白区域（全部版块与筛选芯片之间，非输入框/非芯片）滚回顶部 (0, 0)
        val filterChipBounds = composeRule.onNodeWithText("筛选").fetchSemanticsNode().boundsInRoot
        composeRule.onRoot().performTouchInput {
            click(androidx.compose.ui.geometry.Offset((filterChipBounds.left - 16f).coerceAtLeast(1f), filterChipBounds.center.y))
        }
        composeRule.waitForIdle()
        assertEquals("点搜索顶栏非输入框空白区应滚回首项", 0, lazyState.firstVisibleItemIndex)
        assertEquals(0, lazyState.firstVisibleItemScrollOffset)
    }

    @Test
    fun fullTextResults_loadingDisablesOnlyTheResolvingRowAndClearsAfterCompletion() {
        val first = SearchItem(
            tid = null, pid = "21", title = "第一项", snippet = null, author = null,
            authorUid = null, avatarUrl = null, time = null, forumName = null,
        )
        val state = SearchUiState(
            query = "结果", fullText = true, hasSubmitted = true,
            results = PagedTabState(
                items = listOf(
                    first,
                    first.copy(pid = "22", title = "第二项"),
                    first.copy(tid = "103", pid = null, title = "普通主题"),
                    first.copy(pid = null, title = "无效结果"),
                ),
                page = 1, hasLoadedOnce = true,
            ),
        )
        var pending by mutableStateOf<String?>(null)
        val opened = mutableListOf<ThreadNavArgs>()
        composeRule.setContent {
            HiTheme(themeMode = HiThemeMode.LIGHT, seed = HiColorPresets.Brand.toSeed()) {
                CompositionLocalProvider(LocalResolvingSearchPostId provides pending) {
                    SearchScreenContent(uiState = state, onOpenThread = {
                        opened += it
                        pending = it.targetPid
                    })
                }
            }
        }
        composeRule.onNodeWithText("无效结果").assertIsNotEnabled()
        composeRule.onNodeWithText("普通主题").assertIsEnabled().performClick()
        assertEquals("103", opened.single().tid)
        composeRule.onNodeWithText("第一项").performClick()
        composeRule.onNodeWithText("正在加载…").assertIsDisplayed()
        composeRule.onNodeWithText("第一项").assertIsNotEnabled()
        composeRule.onNodeWithText("普通主题").assertIsEnabled()
        composeRule.onNodeWithText("第二项").assertIsEnabled().performClick()
        composeRule.onNodeWithText("第一项").assertIsEnabled()
        composeRule.onNodeWithText("第二项").assertIsNotEnabled()
        composeRule.runOnIdle { pending = null }
        composeRule.onNodeWithText("正在加载…").assertDoesNotExist()
        composeRule.onNodeWithText("第二项").assertIsEnabled()
    }

    @Test
    fun fullTextMode_hidesUnsupportedFiltersShowsSummaryAndOpensThreadWithBlankTidAndHighlight() {
        val harness = SearchTestHarness(initialHistory = emptyList())
        harness.nextSearchResult = SearchResult.Success(
            page = 1,
            fullText = true,
            searchPage = SearchPage(
                searchId = null,
                maxPage = 20,
                items = listOf(
                    SearchItem(
                        tid = null,
                        pid = "75067271",
                        title = "264803一个悲伤的故事",
                        snippet = "「引用」满电恢复到 372，iPhone 3gs ~",
                        author = "多舊魚",
                        authorUid = "715673",
                        avatarUrl = null,
                        time = "2026-12-26 08:04",
                        forumName = "Discovery",
                        fid = 2,
                        replyCount = 217,
                        viewCount = 13026,
                    ),
                ),
                meta = emptyMeta(),
                totalCount = 15991,
                isTruncatedTo1000 = true,
            ),
        )
        val opened = mutableListOf<ThreadNavArgs>()
        composeRule.setContent {
            SearchTestHost(harness.viewModel, onOpenThread = opened::add)
        }
        composeRule.waitForIdle()

        // 切到全文模式后，筛选卡片内不得显示服务端忽略的「排序」和「仅看精华」
        composeRule.onNodeWithText("全文").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("筛选").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("时间").assertIsDisplayed()
        composeRule.onNodeWithText("排序").assertDoesNotExist()
        composeRule.onNodeWithText("仅看精华").assertDoesNotExist()
        composeRule.onNodeWithText("筛选").performClick()
        composeRule.waitForIdle()

        val inputNode = composeRule.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.EditableText))
        inputNode.performTextInput("iphone")
        inputNode.performImeAction()
        composeRule.waitForIdle()

        composeRule.onNodeWithText("找到 15,991 条相关发言 · 仅展示前 1,000 条").assertIsDisplayed()
        composeRule.onNodeWithText("264803一个悲伤的故事").performClick()
        assertEquals(1, opened.size)
        assertEquals("", opened[0].tid)
        assertEquals("75067271", opened[0].targetPid)
        assertEquals("iphone", opened[0].highlightQuery)
    }

    @androidx.compose.runtime.Composable
    private fun SearchTestHost(
        viewModel: SearchViewModel,
        onOpenThread: (ThreadNavArgs) -> Unit = {},
        onOpenForum: (Int) -> Unit = {},
        onOpenUserProfile: (String, String) -> Unit = { _, _ -> },
        listState: androidx.compose.foundation.lazy.LazyListState = androidx.compose.foundation.lazy.rememberLazyListState(),
    ) {
        val snackbarHostState = remember { SnackbarHostState() }
        val controller = remember(snackbarHostState) { SingleHostPaneSnackbarController(snackbarHostState) }
        HiTheme(themeMode = HiThemeMode.LIGHT, seed = HiColorPresets.Brand.toSeed()) {
            CompositionLocalProvider(LocalPaneSnackbarController provides controller) {
                Box(Modifier.fillMaxSize()) {
                    SearchPane(
                        viewModel = viewModel,
                        showBack = false,
                        onBack = null,
                        onOpenThread = onOpenThread,
                        onOpenForum = onOpenForum,
                        onOpenUserProfile = onOpenUserProfile,
                        onOpenLogin = {},
                        listState = listState,
                        searchFocusRequestToken = 0L,
                        onConsumeSearchFocusRequest = { false },
                    )
                    HiSnackbarHost(hostState = snackbarHostState, bottomClearance = 16.dp)
                }
            }
        }
    }

    @Test
    fun paginationWithoutSearchIdKeepsSubmittedQueryAndAuthorWhileEditing() {
        val harness = SearchTestHarness(emptyList())
        val vm = harness.viewModel
        val item = SearchItem("8", null, "旧词", null, "作者", "2", null, null, null)
        harness.nextSearchResult = SearchResult.Success(1, false, SearchPage(null, 2, listOf(item), emptyMeta()))
        composeRule.runOnIdle {
            vm.onQueryChange("旧词")
            vm.onAuthorChange("作者")
            vm.submitSearch()
        }
        composeRule.runOnIdle {
            vm.onQueryChange("新词")
            vm.onAuthorChange("另一人")
            vm.loadMore()
        }
        composeRule.runOnIdle {
            assertEquals(listOf(1, 2), harness.requestedPages)
            assertEquals("旧词" to "作者", harness.lastSearchTerms)
            vm.submitSearch()
        }
        composeRule.runOnIdle {
            assertEquals(listOf(1, 2, 1), harness.requestedPages)
            assertEquals("新词" to "另一人", harness.lastSearchTerms)
        }
    }

    @Test
    fun retryAndRefreshKeepLastSubmittedTermsWithAnEditedInput() {
        val harness = SearchTestHarness(emptyList())
        val vm = harness.viewModel
        harness.nextSearchResult = SearchError.NetworkError("offline")
        composeRule.runOnIdle {
            vm.onQueryChange("屏幕")
            vm.onAuthorChange("作者甲")
            vm.submitSearch()
        }
        composeRule.runOnIdle {
            vm.onQueryChange("屏幕草稿")
            vm.onAuthorChange("作者乙")
            vm.retry()
        }
        composeRule.runOnIdle {
            assertEquals("屏幕" to "作者甲", harness.lastSearchTerms)
            vm.refresh()
        }
        composeRule.runOnIdle {
            assertEquals(listOf(1, 1, 1), harness.requestedPages)
            assertEquals("屏幕" to "作者甲", harness.lastSearchTerms)
        }
    }

    @Test
    fun switchingAccountsOrSigningOut_clearsInputResultsAndIgnoresLatePages() {
        val harness = SearchTestHarness(emptyList())
        val vm = harness.viewModel
        val items = (1..24).map { SearchItem("$it", null, "旧帖子 $it", null, "甲", "1", null, null, null) }
        harness.nextSearchResult = SearchResult.Success(1, false, SearchPage("123", 2, items, emptyMeta()))
        composeRule.setContent { SearchTestHost(vm) }
        composeRule.runOnIdle {
            vm.onQueryChange("旧词")
            vm.onAuthorChange("甲")
            vm.submitSearch()
        }
        val gate = CompletableDeferred<Unit>()
        composeRule.runOnIdle {
            assertEquals("123", vm.uiState.value.searchId)
            harness.gate = gate
            vm.loadMore()
        }
        composeRule.runOnIdle {
            assertTrue(vm.uiState.value.results.isLoadingMore)
            harness.currentAccount.value = harness.account.copy(uid = "84")
        }
        composeRule.runOnIdle {
            gate.complete(Unit)
            vm.loadMore()
        }
        composeRule.runOnIdle {
            val state = vm.uiState.value
            assertTrue(!state.hasSubmitted && state.results.items.isEmpty())
            assertTrue(state.query.isEmpty() && state.author.isEmpty())
            assertTrue(state.searchId == null && state.submittedQuery == null && state.totalCount == null)
            assertEquals(listOf(1, 2), harness.requestedPages)
            vm.onQueryChange("账号二")
            harness.currentAccount.value = null
        }
        composeRule.runOnIdle {
            assertTrue(vm.uiState.value.query.isEmpty())
            assertEquals(2L, vm.uiState.value.sessionGeneration)
        }
    }

    @Test
    fun sameAccountLoginRecovery_retriesSubmittedQuery() {
        val harness = SearchTestHarness(emptyList())
        val vm = harness.viewModel
        harness.nextSearchResult = SearchError.AuthRequired(AuthRequiredReason.NOT_LOGGED_IN)
        composeRule.setContent { SearchTestHost(vm) }
        composeRule.runOnIdle { harness.authState.value = AuthState.Reauthenticating(harness.account) }
        composeRule.runOnIdle {
            vm.onQueryChange("续登")
            vm.submitSearch()
        }
        composeRule.runOnIdle {
            harness.nextSearchResult = SearchResult.Success(1, false, SearchPage("12", 1, emptyList(), emptyMeta()))
            harness.authState.value = AuthState.SignedIn(harness.account)
        }
        composeRule.runOnIdle {
            assertEquals(listOf(1, 1), harness.requestedPages)
            assertEquals("续登", vm.uiState.value.submittedQuery)
            assertEquals("12", vm.uiState.value.searchId)
        }
    }

    @Test
    fun emptyFirstPageWithMore_retriesNextPageAndStopsAtLastPage() {
        val harness = SearchTestHarness(emptyList(), hiddenAuthors = setOf("甲"))
        val vm = harness.viewModel
        val hidden = SearchItem("8", null, "帖子", null, "甲", "1", null, null, null)
        harness.nextSearchResult = SearchResult.Success(1, false, SearchPage("123", 2, listOf(hidden), emptyMeta()))
        harness.pagedResults[2] = SearchError.NetworkError("offline")
        composeRule.setContent { SearchTestHost(vm) }
        composeRule.runOnIdle {
            vm.onQueryChange("屏幕")
            vm.submitSearch()
        }
        composeRule.onNodeWithText("加载更多").performClick()
        composeRule.onNodeWithText("重试").assertIsDisplayed()
        harness.pagedResults[2] = SearchResult.Success(2, false, SearchPage("123", 2, emptyList(), emptyMeta()))
        composeRule.onNodeWithText("重试").performClick()
        composeRule.onNodeWithText("加载更多").assertDoesNotExist()
        assertEquals(listOf(1, 2, 2), harness.requestedPages)
    }

    private class SearchTestHarness(initialHistory: List<String>, hiddenAuthors: Set<String> = emptySet()) {
        var gate: CompletableDeferred<Unit>? = null
        val historyFlow = MutableStateFlow(initialHistory)
        var nextSearchResult: SearchResult = SearchResult.Success(1, false, SearchPage("sid-1", 1, emptyList(), emptyMeta()))
        val pagedResults = HashMap<Int, SearchResult>()
        val requestedPages = java.util.concurrent.CopyOnWriteArrayList<Int>()
        var lastForumId: Int? = null
        var lastFullText: Boolean = false
        var lastSearchId: String? = null
        var lastSearchTerms: Pair<String, String>? = null

        private val searchRepo = object : SearchRepository {
            override val searchHistory: Flow<List<String>> = historyFlow
            override suspend fun search(query: String, author: String, forumId: Int?, fullText: Boolean, page: Int, searchId: String?, priority: AccessPriority, recordHistory: Boolean, sortOrder: net.jejer.hipda.data.search.SearchSortOrder, timeRange: net.jejer.hipda.data.search.SearchTimeRange, digestOnly: Boolean): SearchResult {
                requestedPages += page
                lastSearchTerms = query to author
                lastForumId = forumId
                lastFullText = fullText
                lastSearchId = searchId
                if (recordHistory && query.isNotBlank()) recordSearchHistory(query)
                gate?.let { withContext(NonCancellable) { it.await() } }
                return pagedResults[page] ?: nextSearchResult
            }
            override suspend fun getNewPosts(page: Int, searchId: String?, priority: AccessPriority, hours: Int) = nextSearchResult
            override suspend fun getMyThreads(page: Int, priority: AccessPriority): MyThreadsResult = throw UnsupportedOperationException()
            override suspend fun getMyReplies(page: Int, priority: AccessPriority): MyRepliesResult = throw UnsupportedOperationException()
            override suspend fun recordSearchHistory(query: String): List<String> {
                historyFlow.update { listOf(query) + it.filterNot { x -> x == query } }
                return historyFlow.value
            }
            override suspend fun removeSearchHistory(query: String): RemovedSearchHistoryEntry? {
                val idx = historyFlow.value.indexOf(query)
                if (idx < 0) return null
                historyFlow.update { it.filterNot { x -> x == query } }
                return RemovedSearchHistoryEntry(query, idx)
            }
            override suspend fun restoreSearchHistory(query: String, index: Int): List<String> {
                historyFlow.update { cur ->
                    val list = cur.filterNot { it == query }.toMutableList()
                    list.add(index.coerceIn(0, list.size), query)
                    list
                }
                return historyFlow.value
            }
            override suspend fun clearSearchHistory() { historyFlow.value = emptyList() }
            override suspend fun resolveForumLink(rawInput: String): ResolvedForumLink? = ForumLinkResolver.resolve(rawInput)
        }

        private val settingsRepo = FakeSettingsRepository(
            if (hiddenAuthors.isEmpty()) AppSettings() else AppSettings(blacklistDisplayMode = BlacklistDisplayMode.HIDE),
        )

        val account = SavedAccount("42", "HiPDA", "0".repeat(32), lastLoginAt = 1L)
        val currentAccount = MutableStateFlow<SavedAccount?>(account)
        val authState = MutableStateFlow<AuthState>(AuthState.SignedIn(account))
        private val authRepo = object : AuthRepository {
            override val currentAccount = this@SearchTestHarness.currentAccount.asStateFlow()
            override val savedAccounts: StateFlow<List<SavedAccount>> = MutableStateFlow(listOf(account)).asStateFlow()
            override val authState = this@SearchTestHarness.authState.asStateFlow()
            override val sessionEpoch: Long = 1L
            override suspend fun login(username: String, passwordOrMd5: String, securityQuestionId: Int, securityAnswer: String) = LoginResult.Failure("offline")
            override suspend fun switchAccount(uid: String) = LoginResult.Failure("offline")
            override suspend fun logout() = Unit
            override suspend fun removeAccount(uid: String) = Unit
            override suspend fun trySilentRelogin(failedEpoch: Long, priority: AccessPriority) = SilentReloginResult.NotLoggedIn
        }

        val viewModel = SearchViewModel(
            searchRepository = searchRepo,
            settingsRepository = settingsRepo,
            authRepository = authRepo,
            siteAccessGateway = SiteAccessGateway(OkHttpClient(), ChallengeDetector(), ChallengeSolver { SolveResult.Cancelled }),
            blacklistRepository = object : BlacklistRepository {
                override val blockedUsernames = MutableStateFlow(hiddenAuthors)
                override val lastSyncedAtMs = MutableStateFlow<Long?>(null)
                override fun isBlocked(username: String) = username in hiddenAuthors
                override suspend fun syncBlacklist(priority: AccessPriority) = error("unused")
                override suspend fun addToBlacklist(username: String, formhash: String?, priority: AccessPriority) = error("unused")
                override suspend fun removeFromBlacklist(username: String, formhash: String?, priority: AccessPriority) = error("unused")
            },
        )
    }

    private companion object {
        fun emptyMeta() = DiscuzPageMeta(DiscuzSessionInfo(true, "42", "HiPDA"), "fh", null, PromptCounts())
    }
}
