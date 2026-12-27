package net.jejer.hipda.feature.threaddetail

import android.app.Application
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.lifecycle.HasDefaultViewModelProviderFactory
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import net.jejer.hipda.data.local.ReadingFilterMode
import net.jejer.hipda.data.local.ReadingPositionEntity
import net.jejer.hipda.data.network.ChallengeDetector
import net.jejer.hipda.data.network.access.AccessPriority
import net.jejer.hipda.data.network.access.ChallengeSolver
import net.jejer.hipda.data.network.access.SiteAccessGateway
import net.jejer.hipda.data.network.access.SolveResult
import net.jejer.hipda.data.settings.AppSettings
import net.jejer.hipda.data.threaddetail.PollVoteResult
import net.jejer.hipda.data.threaddetail.ThreadDetailError
import net.jejer.hipda.data.threaddetail.ThreadDetailFilter
import net.jejer.hipda.data.threaddetail.ThreadDetailFloorItem
import net.jejer.hipda.data.threaddetail.ThreadDetailLoadResult
import net.jejer.hipda.data.threaddetail.ThreadDetailRepository
import net.jejer.hipda.feature.app.NextAppHostViewModel
import net.jejer.hipda.feature.app.NextAppRoot
import net.jejer.hipda.feature.app.OfflineAuthRepository
import net.jejer.hipda.feature.app.OfflineSearchRepository
import net.jejer.hipda.feature.app.OfflineTestImageLoader
import net.jejer.hipda.feature.app.OfflineThreadListRepository
import net.jejer.hipda.feature.app.RecordingSettingsRepository
import net.jejer.hipda.feature.common.DetailChromeSpec
import net.jejer.hipda.feature.common.LocalPostLinkDispatcher
import net.jejer.hipda.feature.common.ThreadNavArgs
import net.jejer.hipda.feature.forum.ForumViewModel
import net.jejer.hipda.feature.routing.DeepLinkTarget
import net.jejer.hipda.feature.routing.DefaultPostLinkDispatcher
import net.jejer.hipda.feature.routing.ExternalLinkOpener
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
import net.jejer.hipda.ui.designsystem.glass.GlassEnvironmentState
import net.jejer.hipda.ui.designsystem.glass.ProvideGlassEnvironment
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
import org.robolectric.shadows.ShadowLooper

/**
 * 同帖重复点击链接或「直达末页」应再次定位，即使目标楼层没有变化。
 * 旋转重建时相同 navSeq 不重放跳转，系统返回一次即可关闭帖子。
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34], qualifiers = "w411dp-h891dp-xhdpi")
class SameThreadRepeatJumpNavSeqTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun sameLinkAndLastPage_repeatAfterGoingToTop_rotationDoesNotReplay() {
        val repo = RepeatJumpThreadRepository()
        val gateway = SiteAccessGateway(OkHttpClient(), ChallengeDetector(), ChallengeSolver { SolveResult.Cancelled })
        val vm = ThreadDetailViewModel(repo, gateway)
        val hostVm = NextAppHostViewModel(RecordingSettingsRepository(AppSettings()), repo)
        hostVm.openThread(ThreadNavArgs(tid = "88100", title = "同帖重复跳楼测试", fid = 2))

        val linkDispatcher = DefaultPostLinkDispatcher(
            forumServerProvider = { "https://www.4d4y.com" },
            onOpenForum = {},
            onOpenThread = { tid, page -> hostVm.applyDeepLink(DeepLinkTarget.Thread(tid, page)) },
            onOpenThreadLastPage = { tid -> hostVm.applyDeepLink(DeepLinkTarget.ThreadLastPage(tid)) },
            onOpenPost = { tid, pid -> hostVm.applyDeepLink(DeepLinkTarget.Post(tid, pid)) },
            onOpenUserProfile = {},
            externalLinkOpener = ExternalLinkOpener { false },
        )

        var rotationGeneration by mutableIntStateOf(0)
        lateinit var listState: LazyListState

        composeRule.setContent {
            val appState by hostVm.state.collectAsState()
            val selected = requireNotNull(appState.selectedThread)
            CompositionLocalProvider(LocalPostLinkDispatcher provides linkDispatcher) {
                HiTheme(themeMode = HiThemeMode.LIGHT, seed = HiColorPresets.Brand.toSeed()) {
                    // key(rotationGeneration) 模拟屏幕旋转后 Composable 树重建但 ViewModel 保活的场景
                    key(rotationGeneration) {
                        listState = rememberLazyListState()
                        ThreadDetailPane(
                            args = selected,
                            chromeSpec = DetailChromeSpec(showBack = true),
                            onBack = {},
                            onOpenLogin = {},
                            listState = listState,
                            viewModel = vm,
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()
        assertTrue("初始应停留在 1 楼", listState.layoutInfo.visibleItemsInfo.any { it.key == "floor:1001" })
        assertFalse("前提：第 18 楼初始应在视口外", listState.layoutInfo.visibleItemsInfo.any { it.key == "floor:1018" })

        fun jumpToTop() {
            composeRule.runOnIdle { vm.jumpToFirstFloor() }
            composeRule.waitForIdle()
            assertEquals(1, vm.uiState.value.page)
            assertTrue(listState.layoutInfo.visibleItemsInfo.any { it.key == "floor:1001" })
            assertFalse(listState.layoutInfo.visibleItemsInfo.any { it.key == "floor:1018" })
        }

        fun clickSameThreadLink() {
            val seq = hostVm.state.value.selectedThread!!.navSeq
            composeRule.onNodeWithText("跳转到同帖第18楼链接").performTouchInput { click(Offset(12f, centerY)) }
            composeRule.waitForIdle()
            val selected = requireNotNull(hostVm.state.value.selectedThread)
            assertTrue("每次点击同一链接 navSeq 都应递增", selected.navSeq > seq)
            assertEquals("1018", selected.targetPid)
            assertTrue("点击后应定位到第 18 楼", listState.layoutInfo.visibleItemsInfo.any { it.key == "floor:1018" })
        }

        fun openLastPage() {
            val seq = hostVm.state.value.selectedThread!!.navSeq
            hostVm.openThread(ThreadNavArgs(tid = "88100", title = "同帖重复跳楼测试", openLastPage = true))
            awaitCondition { hostVm.state.value.selectedThread!!.navSeq > seq }
            composeRule.waitForIdle()
            assertEquals("3020", hostVm.state.value.selectedThread?.targetPid)
            assertEquals(3, vm.uiState.value.page)
            assertTrue("末楼 pid 未变时也应定位到末楼", listState.layoutInfo.visibleItemsInfo.any { it.key == "floor:3020" })
        }

        // 主动回到顶楼，不改变宿主保留的跳转参数。重建时不应重放，重新点击才跳转。
        clickSameThreadLink()
        jumpToTop()
        val linkArgs = hostVm.state.value.selectedThread
        rotationGeneration += 1
        composeRule.waitForIdle()
        assertEquals(linkArgs, hostVm.state.value.selectedThread)
        assertTrue("旋转后应停留在 1 楼", listState.layoutInfo.visibleItemsInfo.any { it.key == "floor:1001" })
        clickSameThreadLink()
        jumpToTop()

        openLastPage()
        jumpToTop()
        openLastPage()
        jumpToTop()

        val loadByPidBeforeRotation = repo.loadByPidCalls.size
        val loadLastPageBeforeRotation = repo.loadLastPageCalls
        rotationGeneration += 1
        composeRule.waitForIdle()
        assertEquals("旋转重建不得重新触发末页跳转", 1, vm.uiState.value.page)
        assertTrue(listState.layoutInfo.visibleItemsInfo.any { it.key == "floor:1001" })
        assertEquals("旋转重建不得多发 loadByPostId 请求", loadByPidBeforeRotation, repo.loadByPidCalls.size)
        assertEquals(loadLastPageBeforeRotation, repo.loadLastPageCalls)
    }

    /** R-M7-P2 S1 ①：进程被杀从保存态重建（navSeq == 0L）且 Room 已有阅读进度时，优先恢复阅读进度，不重放 targetPid / openLastPage。 */
    @Test
    fun s1_processDeathRestore_withSavedReadingPosition_prefersReadingPositionOverTargetPidAndOpenLastPage() {
        val savedPosition = ReadingPositionEntity(
            tid = "88100",
            page = 2,
            pid = "2008",
            offsetPx = 36,
            filterMode = ReadingFilterMode.NONE,
            updatedAt = 1_700_000_000_000L,
        )
        val repoWithPid = RepeatJumpThreadRepository(savedPosition = savedPosition)
        val repoWithLastPage = RepeatJumpThreadRepository(savedPosition = savedPosition)
        val gateway = SiteAccessGateway(OkHttpClient(), ChallengeDetector(), ChallengeSolver { SolveResult.Cancelled })
        val vmTargetPid = ThreadDetailViewModel(repoWithPid, gateway)
        val vmOpenLast = ThreadDetailViewModel(repoWithLastPage, gateway)
        var subCase by mutableIntStateOf(0)
        lateinit var listState1: LazyListState
        lateinit var listState2: LazyListState

        composeRule.setContent {
            HiTheme(themeMode = HiThemeMode.LIGHT, seed = HiColorPresets.Brand.toSeed()) {
                if (subCase == 0) {
                    listState1 = rememberLazyListState()
                    ThreadDetailPane(
                        args = ThreadNavArgs(tid = "88100", title = "进程重建优先阅读进度", fid = 2, targetPid = "3020", navSeq = 0L),
                        chromeSpec = DetailChromeSpec(showBack = true),
                        onBack = {},
                        onOpenLogin = {},
                        listState = listState1,
                        viewModel = vmTargetPid,
                    )
                } else {
                    listState2 = rememberLazyListState()
                    ThreadDetailPane(
                        args = ThreadNavArgs(tid = "88100", title = "进程重建末页标记", fid = 2, openLastPage = true, navSeq = 0L),
                        chromeSpec = DetailChromeSpec(showBack = true),
                        onBack = {},
                        onOpenLogin = {},
                        listState = listState2,
                        viewModel = vmOpenLast,
                    )
                }
            }
        }
        composeRule.waitForIdle()

        assertEquals("保存态恢复且有阅读进度时应落在已保存的第 2 页，而非重放 targetPid=3020", 2, vmTargetPid.uiState.value.page)
        assertEquals("保存态恢复且有阅读进度时不得调用 loadByPostId 重放 targetPid", emptyList<String>(), repoWithPid.loadByPidCalls)
        assertEquals("应恢复至第 2 页第 8 楼（索引 7）", 7, listState1.firstVisibleItemIndex)
        assertEquals("应恢复原始像素偏移 36", 36, listState1.firstVisibleItemScrollOffset)

        // openLastPage = true 且 navSeq == 0L 同样优先恢复 Room 阅读进度
        subCase = 1
        composeRule.waitForIdle()
        assertEquals("保存态恢复且有阅读进度时应落在第 2 页，而非重放 openLastPage", 2, vmOpenLast.uiState.value.page)
        assertEquals("不得调用 loadLastPage 重放 openLastPage", 0, repoWithLastPage.loadLastPageCalls)
        assertEquals("应恢复至第 2 页第 8 楼（索引 7）", 7, listState2.firstVisibleItemIndex)
        assertEquals("应恢复原始像素偏移 36", 36, listState2.firstVisibleItemScrollOffset)
    }

    /** R-M7-P2 S1 ②：保存态恢复（navSeq == 0L）但 Room 无阅读进度时，保持现有行为跳至 targetPid。 */
    @Test
    fun s1_processDeathRestore_withoutSavedReadingPosition_fallsBackToTargetPid() {
        val repo = RepeatJumpThreadRepository(savedPosition = null)
        val gateway = SiteAccessGateway(OkHttpClient(), ChallengeDetector(), ChallengeSolver { SolveResult.Cancelled })
        val vm = ThreadDetailViewModel(repo, gateway)
        lateinit var listState: LazyListState

        composeRule.setContent {
            HiTheme(themeMode = HiThemeMode.LIGHT, seed = HiColorPresets.Brand.toSeed()) {
                listState = rememberLazyListState()
                ThreadDetailPane(
                    args = ThreadNavArgs(tid = "88100", title = "无进度保存态恢复", fid = 2, targetPid = "3020", navSeq = 0L),
                    chromeSpec = DetailChromeSpec(showBack = true),
                    onBack = {},
                    onOpenLogin = {},
                    listState = listState,
                    viewModel = vm,
                )
            }
        }
        composeRule.waitForIdle()

        assertEquals(listOf("3020"), repo.loadByPidCalls)
        assertEquals(3, vm.uiState.value.page)
        assertTrue("无保存阅读进度时应回退跳转至 floor:3020", listState.layoutInfo.visibleItemsInfo.any { it.key == "floor:3020" })
    }

    /** R-M7-P2 S1 ③：用户点击产生的新跳转（navSeq > 0L），即使 Room 已有阅读进度，仍直接跳至 targetPid。 */
    @Test
    fun s1_newUserClickJump_withPositiveNavSeq_overridesSavedReadingPositionAndJumpsToTargetPid() {
        val savedPosition = ReadingPositionEntity(
            tid = "88100",
            page = 2,
            pid = "2008",
            offsetPx = 36,
            filterMode = ReadingFilterMode.NONE,
            updatedAt = 1_700_000_000_000L,
        )
        val repo = RepeatJumpThreadRepository(savedPosition = savedPosition)
        val gateway = SiteAccessGateway(OkHttpClient(), ChallengeDetector(), ChallengeSolver { SolveResult.Cancelled })
        val vm = ThreadDetailViewModel(repo, gateway)
        lateinit var listState: LazyListState

        composeRule.setContent {
            HiTheme(themeMode = HiThemeMode.LIGHT, seed = HiColorPresets.Brand.toSeed()) {
                listState = rememberLazyListState()
                ThreadDetailPane(
                    args = ThreadNavArgs(tid = "88100", title = "用户主动点击跳楼", fid = 2, targetPid = "3020", navSeq = 1L),
                    chromeSpec = DetailChromeSpec(showBack = true),
                    onBack = {},
                    onOpenLogin = {},
                    listState = listState,
                    viewModel = vm,
                )
            }
        }
        composeRule.waitForIdle()

        assertEquals(listOf("3020"), repo.loadByPidCalls)
        assertEquals(3, vm.uiState.value.page)
        assertTrue("navSeq > 0 的新跳转必须落位至 floor:3020", listState.layoutInfo.visibleItemsInfo.any { it.key == "floor:3020" })
    }

    /** 通过三栏 NextAppRoot 重复点击同帖链接，验证复用详情且一次返回关闭右栏。 */
    @Test
    @Config(qualifiers = "w933dp-h696dp-xhdpi")
    fun threePane_repeatedSameThreadLink_oneBackClosesRightPane() {
        val settingsRepo = RecordingSettingsRepository(AppSettings())
        val authRepo = OfflineAuthRepository()
        val smsUnread = MutableStateFlow(0)
        val notifyUnread = MutableStateFlow(0)
        val gateway = SiteAccessGateway(OkHttpClient(), ChallengeDetector(), ChallengeSolver { SolveResult.Cancelled })
        val threadListRepo = OfflineThreadListRepository()
        val searchRepo = OfflineSearchRepository()
        val detailRepo = RepeatJumpThreadRepository()
        val hostVm = NextAppHostViewModel(settingsRepo, detailRepo)
        val forumVm = ForumViewModel(threadListRepo, searchRepo, settingsRepo, authRepo, gateway)
        val createdDetailVms = mutableListOf<ThreadDetailViewModel>()

        val vmFactory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T = when {
                modelClass.isAssignableFrom(NextAppHostViewModel::class.java) -> hostVm as T
                modelClass.isAssignableFrom(ForumViewModel::class.java) -> forumVm as T
                modelClass.isAssignableFrom(ThreadDetailViewModel::class.java) ->
                    ThreadDetailViewModel(detailRepo, gateway).also(createdDetailVms::add) as T
                else -> throw IllegalArgumentException("Unexpected ViewModel: $modelClass")
            }
        }
        val parentOwner = object : ViewModelStoreOwner, HasDefaultViewModelProviderFactory {
            override val viewModelStore: ViewModelStore = ViewModelStore()
            override val defaultViewModelProviderFactory: ViewModelProvider.Factory = vmFactory
        }

        hostVm.openThread(ThreadNavArgs(tid = "88100", title = "三栏同帖重跳测试", fid = 2))
        var hostBackDispatcher: OnBackPressedDispatcher? = null

        composeRule.setContent {
            hostBackDispatcher = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
            ProvideGlassEnvironment(state = GlassEnvironmentState.RefractionAndBlur) {
                CompositionLocalProvider(LocalViewModelStoreOwner provides parentOwner) {
                    NextAppRoot(
                        settingsFlow = settingsRepo.settings,
                        currentAccountFlow = authRepo.currentAccount,
                        smsUnreadCountFlow = smsUnread.asStateFlow(),
                        notifyUnreadCountFlow = notifyUnread.asStateFlow(),
                        imageLoader = OfflineTestImageLoader,
                        hostViewModel = hostVm,
                        forumViewModel = forumVm,
                    )
                }
            }
        }
        composeRule.waitForIdle()

        // 前提：w933dp 三栏同时展示中栏帖子列表与右栏帖子 1 楼，第 18 楼尚未进入视口
        composeRule.onNodeWithText("测试帖子标题 1001").assertIsDisplayed()
        composeRule.onNodeWithText("跳转到同帖第18楼链接").assertIsDisplayed()
        assertEquals(0, composeRule.onAllNodesWithText("第 1 页第 18 楼正文", substring = true).fetchSemanticsNodes().size)
        assertEquals(1, createdDetailVms.size)

        // 首次点击正文原始链接，经 NextAppRoot 跳至 18 楼。
        val seq0 = hostVm.state.value.selectedThread!!.navSeq
        composeRule.onNodeWithText("跳转到同帖第18楼链接").performTouchInput { click(Offset(12f, centerY)) }
        composeRule.waitForIdle()
        val seq1 = hostVm.state.value.selectedThread!!.navSeq
        assertTrue("首次点击 navSeq 必须递增", seq1 > seq0)
        assertEquals("1018", hostVm.state.value.selectedThread?.targetPid)
        composeRule.onNodeWithText("第 1 页第 18 楼正文", substring = true).assertIsDisplayed()
        assertEquals("同帖跳楼不得重建 ThreadDetailViewModel", 1, createdDetailVms.size)

        // 点「顶楼」让原链接再次可见，保留同一个详情会话。
        composeRule.onNodeWithContentDescription("顶楼").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("跳转到同帖第18楼链接").assertIsDisplayed()
        assertEquals("88100", hostVm.state.value.selectedThread?.tid)
        composeRule.onNodeWithText("第 1 页第 18 楼正文", substring = true).assertDoesNotExist()

        // 再点同一链接，新的 navSeq 应触发定位。
        composeRule.onNodeWithText("跳转到同帖第18楼链接").performTouchInput { click(Offset(12f, centerY)) }
        composeRule.waitForIdle()
        val seq2 = hostVm.state.value.selectedThread!!.navSeq
        assertTrue("再次点击同一链接 navSeq 必须继续递增", seq2 > seq1)
        composeRule.onNodeWithText("第 1 页第 18 楼正文", substring = true).assertIsDisplayed()
        assertEquals("1018", hostVm.state.value.selectedThread?.targetPid)
        assertEquals("再次跳楼仍复用同一 ThreadDetailViewModel", 1, createdDetailVms.size)

        composeRule.runOnIdle { requireNotNull(hostBackDispatcher).onBackPressed() }
        composeRule.waitForIdle()
        assertNull("同帖链接跳转后第一次返回应关闭右栏帖子", hostVm.state.value.selectedThread)
        composeRule.onNodeWithText("选一篇帖子开始阅读").assertIsDisplayed()
        composeRule.onNodeWithText("测试帖子标题 1001").assertIsDisplayed()
    }

    private fun awaitCondition(timeoutMs: Long = 5_000L, predicate: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!predicate()) {
            ShadowLooper.idleMainLooper()
            composeRule.waitForIdle()
            if (System.currentTimeMillis() >= deadline) {
                throw AssertionError("Timed out waiting for condition")
            }
            Thread.sleep(10L)
        }
    }

    private class RepeatJumpThreadRepository(
        private val savedPosition: ReadingPositionEntity? = null,
    ) : ThreadDetailRepository {
        val loadByPidCalls = mutableListOf<String>()
        var loadLastPageCalls: Int = 0

        private val page1Floors: List<PostFloor> = (1..20).map { idx ->
            val pid = (1000 + idx).toString()
            val blocks = if (idx == 1) {
                listOf(
                    ContentBlock.Text(
                        listOf(
                            InlineSpan.Link(
                                label = "跳转到同帖第18楼链接",
                                url = "https://www.4d4y.com/forum/redirect.php?goto=findpost&ptid=88100&pid=1018",
                            ),
                        ),
                    ),
                )
            } else {
                listOf(ContentBlock.Text(listOf(InlineSpan.Plain("第 1 页第 $idx 楼正文\n补充行 1\n补充行 2\n补充行 3"))))
            }
            PostFloor(pid, idx, 1, "u$idx", "用户$idx", null, "2026-11-27 10:0$idx", false, null, null, null, blocks)
        }

        private val page2Floors: List<PostFloor> = (1..20).map { idx ->
            val pid = (2000 + idx).toString()
            PostFloor(
                pid, 20 + idx, 2, "u2_$idx", "二页用户$idx", null, "2026-11-27 11:0$idx", false, null, null, null,
                listOf(ContentBlock.Text(listOf(InlineSpan.Plain("第 2 页第 ${20 + idx} 楼正文\n内容行 1\n内容行 2\n内容行 3")))),
            )
        }

        private val page3Floors: List<PostFloor> = (1..20).map { idx ->
            val pid = (3000 + idx).toString()
            PostFloor(
                pid, 40 + idx, 3, "u3_$idx", "末页用户$idx", null, "2026-11-27 12:0$idx", false, null, null, null,
                listOf(ContentBlock.Text(listOf(InlineSpan.Plain("第 3 页第 ${40 + idx} 楼正文\n内容行 1\n内容行 2")))),
            )
        }

        private fun meta() = DiscuzPageMeta(DiscuzSessionInfo(true, "100", "Tester"), "fh", null, PromptCounts())

        private fun pageResult(pageNum: Int, floors: List<PostFloor>, targetPid: String? = null) = ThreadDetailLoadResult.Success(
            page = ThreadDetailPage("88100", 2, "同帖重复跳楼测试", pageNum, 3, floors, 20, meta(), true),
            filter = ThreadDetailFilter.All,
            threadAuthorId = "u1",
            forumName = "Discovery",
            targetPostId = targetPid,
        )

        override suspend fun loadPage(tid: String, page: Int, filter: ThreadDetailFilter, recordHistory: Boolean, forumName: String?, priority: AccessPriority): ThreadDetailLoadResult =
            when (page) {
                1 -> pageResult(1, page1Floors)
                2 -> pageResult(2, page2Floors)
                3 -> pageResult(3, page3Floors)
                else -> ThreadDetailError.InvalidPage("unsupported page $page")
            }

        override suspend fun loadLastPage(tid: String, recordHistory: Boolean, forumName: String?, priority: AccessPriority): ThreadDetailLoadResult {
            loadLastPageCalls += 1
            return pageResult(3, page3Floors, targetPid = page3Floors.last().postId)
        }

        override suspend fun loadByPostId(pid: String, tid: String?, recordHistory: Boolean, forumName: String?, priority: AccessPriority): ThreadDetailLoadResult {
            loadByPidCalls += pid
            return when {
                pid.startsWith("3") -> pageResult(3, page3Floors, targetPid = pid)
                pid.startsWith("2") -> pageResult(2, page2Floors, targetPid = pid)
                else -> pageResult(1, page1Floors, targetPid = pid)
            }
        }

        override suspend fun getReadingPosition(tid: String): ReadingPositionEntity? =
            savedPosition?.takeIf { it.tid == tid }
        override suspend fun saveReadingPosition(tid: String, page: Int, pid: String, offsetPx: Int, filterMode: ReadingFilterMode, filterUid: String?, filterUserName: String?) = Unit
        override fun observeFloors(floorsFlow: Flow<List<PostFloor>>): Flow<List<ThreadDetailFloorItem>> =
            floorsFlow.map { list -> list.map { ThreadDetailFloorItem(it, false) } }
        override fun observeVisibleFloors(floorsFlow: Flow<List<PostFloor>>): Flow<List<ThreadDetailFloorItem>> = observeFloors(floorsFlow)
        override fun mapFloorsWithBlacklist(floors: List<PostFloor>, blockedUsernames: Set<String>?): List<ThreadDetailFloorItem> =
            floors.map { ThreadDetailFloorItem(it, false) }
        override fun filterBlockedFloors(floors: List<PostFloor>, blockedUsernames: Set<String>?): List<PostFloor> = floors
        override suspend fun submitPollVote(fid: Int, tid: String, formhash: String, optionIds: List<String>, maxChoices: Int?, priority: AccessPriority): PollVoteResult =
            ThreadDetailError.InvalidInput("unused")
    }
}
