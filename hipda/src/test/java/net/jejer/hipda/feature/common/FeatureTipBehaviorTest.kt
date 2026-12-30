package net.jejer.hipda.feature.common

import android.app.Application
import android.content.Context
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import net.jejer.hipda.data.account.SavedAccount
import net.jejer.hipda.data.auth.AuthRepository
import net.jejer.hipda.data.auth.AuthState
import net.jejer.hipda.data.auth.LoginResult
import net.jejer.hipda.data.auth.SilentReloginResult
import net.jejer.hipda.data.local.ReadingFilterMode
import net.jejer.hipda.data.local.ReadingPositionEntity
import net.jejer.hipda.data.network.ChallengeDetector
import net.jejer.hipda.data.network.access.AccessPriority
import net.jejer.hipda.data.network.access.ChallengeSolver
import net.jejer.hipda.data.network.access.SiteAccessGateway
import net.jejer.hipda.data.network.access.SolveResult
import net.jejer.hipda.data.search.MyRepliesResult
import net.jejer.hipda.data.search.MyThreadsResult
import net.jejer.hipda.data.search.RemovedSearchHistoryEntry
import net.jejer.hipda.data.search.ResolvedForumLink
import net.jejer.hipda.data.search.SearchRepository
import net.jejer.hipda.data.search.SearchResult
import net.jejer.hipda.data.search.SearchSortOrder
import net.jejer.hipda.data.search.SearchTimeRange
import net.jejer.hipda.parser.search.SearchPage
import net.jejer.hipda.data.settings.AppSettings
import net.jejer.hipda.data.settings.FakeSettingsRepository
import net.jejer.hipda.data.settings.ThreadLongPressAction
import net.jejer.hipda.data.settings.ThreadTopBarAction
import net.jejer.hipda.data.threaddetail.PollVoteResult
import net.jejer.hipda.data.threaddetail.ThreadDetailFilter
import net.jejer.hipda.data.threaddetail.ThreadDetailFloorItem
import net.jejer.hipda.data.threaddetail.ThreadDetailLoadResult
import net.jejer.hipda.data.threaddetail.ThreadDetailRepository
import net.jejer.hipda.data.threadlist.ThreadListBackfillStopReason
import net.jejer.hipda.data.threadlist.ThreadListBatchResult
import net.jejer.hipda.data.threadlist.ThreadListItem
import net.jejer.hipda.data.threadlist.ThreadListLoadResult
import net.jejer.hipda.data.threadlist.ThreadListLoadState
import net.jejer.hipda.data.threadlist.ThreadListQuery
import net.jejer.hipda.data.threadlist.ThreadListRepository
import net.jejer.hipda.feature.app.FeatureTip
import net.jejer.hipda.feature.app.SharedPrefsFeatureTipStore
import net.jejer.hipda.feature.forum.ForumPane
import net.jejer.hipda.feature.forum.ForumViewModel
import net.jejer.hipda.feature.threaddetail.ThreadDetailPane
import net.jejer.hipda.feature.threaddetail.ThreadDetailViewModel
import net.jejer.hipda.parser.common.DiscuzPageMeta
import net.jejer.hipda.parser.common.DiscuzSessionInfo
import net.jejer.hipda.parser.common.PromptCounts
import net.jejer.hipda.parser.threaddetail.ContentBlock
import net.jejer.hipda.parser.threaddetail.InlineSpan
import net.jejer.hipda.parser.threaddetail.PostFloor
import net.jejer.hipda.parser.threaddetail.ThreadDetailPage
import net.jejer.hipda.parser.threadlist.ThreadSummary
import net.jejer.hipda.ui.designsystem.HiTheme
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34], qualifiers = "w411dp-h891dp-xhdpi")
class FeatureTipBehaviorTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun sharedPrefsFeatureTipStore_persistsSeenTipsIndependently() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        app.getSharedPreferences(SharedPrefsFeatureTipStore.PREFS_NAME, Context.MODE_PRIVATE).edit().clear().commit()
        val store = SharedPrefsFeatureTipStore(app, Dispatchers.Unconfined)
        assertTrue(store.loadSeenTips().isEmpty())

        store.markSeen(FeatureTip.FORUM_LIST)
        assertEquals(setOf(FeatureTip.FORUM_LIST), store.loadSeenTips())

        val reloaded = SharedPrefsFeatureTipStore(app, Dispatchers.Unconfined)
        assertEquals(setOf(FeatureTip.FORUM_LIST), reloaded.loadSeenTips())

        reloaded.markSeen(FeatureTip.THREAD_DETAIL)
        assertEquals(setOf(FeatureTip.FORUM_LIST, FeatureTip.THREAD_DETAIL), reloaded.loadSeenTips())
    }

    @Test
    fun forumPane_tipAdaptsToStickyAndTabs_andAutoDismissesOnLongPress() {
        var seen by mutableStateOf(emptySet<FeatureTip>())
        var showForumTabs by mutableStateOf(false)
        var longPressAction by mutableStateOf(ThreadLongPressAction.PREVIEW)
        val vmWithSticky = buildForumViewModel(stickyCount = 1, newRepliesAt = 40)
        val vmNoSticky = buildForumViewModel(stickyCount = 0)
        var useSticky by mutableStateOf(true)
        var previewed = false

        compose.setContent {
            HiTheme {
                CompositionLocalProvider(
                    LocalFeatureTipController provides FeatureTipController(seen) { tip -> seen = seen + tip },
                    LocalThreadPrefetchConfig provides ThreadPrefetchConfig(longPressAction = longPressAction),
                ) {
                    ForumPane(
                        source = ForumListSource.Forum(2),
                        chromeSpec = ForumChromeSpec(showForumTabs = showForumTabs, useGlassTopBar = false, onOpenSidebar = {}),
                        selectedTid = null,
                        onSelectSource = {},
                        onOpenThread = {},
                        onOpenLogin = {},
                        onPreviewThread = { _, _ -> previewed = true },
                        viewModel = if (useSticky) vmWithSticky else vmNoSticky,
                    )
                }
            }
        }
        compose.waitForIdle()

        // 屏外的新增数不抢占提示。
        compose.onNodeWithText("小技巧：长按帖子可速览首楼、看图或待读；右滑屏幕可拉出侧边栏，点「置顶帖」可收起").assertIsDisplayed()

        // 切换标签行 + 无置顶帖
        showForumTabs = true
        useSticky = false
        longPressAction = ThreadLongPressAction.LAST_PAGE
        compose.waitForIdle()
        compose.onNodeWithText("小技巧：长按帖子可直达末页；左右滑列表可切换版块").assertIsDisplayed()

        // 恢复速览并长按帖子 -> 自动消失且永久标记已看
        longPressAction = ThreadLongPressAction.PREVIEW
        compose.waitForIdle()
        compose.onNodeWithText("测试帖子 1").performTouchInput { longClick() }
        compose.waitForIdle()
        assertTrue(previewed)
        assertTrue(FeatureTip.FORUM_LIST in seen)
        compose.onNodeWithText("小技巧：", substring = true).assertDoesNotExist()
    }

    @Test
    fun forumPane_periodTipTakesPrecedenceAndOnlyChangingRangeMarksItSeen() {
        var seen by mutableStateOf(emptySet<FeatureTip>())
        val vm = buildForumViewModel(stickyCount = 0, newRepliesAt = 1)
        compose.setContent {
            HiTheme {
                CompositionLocalProvider(LocalFeatureTipController provides FeatureTipController(seen) { seen = seen + it }) {
                    ForumPane(
                        source = ForumListSource.HotDay,
                        chromeSpec = ForumChromeSpec(showForumTabs = true, useGlassTopBar = false),
                        selectedTid = null, onSelectSource = {}, onOpenThread = {}, onOpenLogin = {}, viewModel = vm,
                    )
                }
            }
        }
        val tip = compose.onNodeWithText("点顶部时间，切换查看范围。")
        tip.assertIsDisplayed()
        compose.onNodeWithText("测试帖子 1").performTouchInput { longClick() }
        tip.assertIsDisplayed()
        compose.onNodeWithText("近一天").performClick()
        compose.onNodeWithText("近两天").performClick()
        compose.waitForIdle()
        assertTrue(FeatureTip.FORUM_LIST in seen)
        tip.assertDoesNotExist()
        compose.onNodeWithContentDescription("知道了，关闭提示").assertDoesNotExist()
    }

    @Test
    fun forumPane_visibleNewRepliesTipDismissesOnCountTapOnly() {
        var seen by mutableStateOf(emptySet<FeatureTip>())
        var openNewReplies = false
        val vm = buildForumViewModel(stickyCount = 0, newRepliesAt = 1)
        compose.setContent {
            HiTheme {
                CompositionLocalProvider(LocalFeatureTipController provides FeatureTipController(seen) { seen = seen + it }) {
                    ForumPane(
                        source = ForumListSource.Forum(2),
                        chromeSpec = ForumChromeSpec(showForumTabs = true, useGlassTopBar = false),
                        selectedTid = null, onSelectSource = {}, onOpenThread = { openNewReplies = it.openNewReplies },
                        onOpenLogin = {}, viewModel = vm,
                    )
                }
            }
        }
        val tip = compose.onNodeWithText("点标题接着读，点 +N 看新增回复。")
        tip.assertIsDisplayed()
        compose.onNodeWithText("测试帖子 1").performClick()
        tip.assertIsDisplayed()
        compose.onNodeWithText("+2", substring = true).performClick()
        compose.waitForIdle()
        assertTrue(openNewReplies)
        assertTrue(FeatureTip.FORUM_LIST in seen)
        tip.assertDoesNotExist()
        compose.onNodeWithContentDescription("知道了，关闭提示").assertDoesNotExist()
    }

    @Test
    fun forumPane_tipDismissButtonWorks_andHiddenWhenControllerNull_andRendersInEInk() {
        var seen by mutableStateOf(emptySet<FeatureTip>())
        var provideController by mutableStateOf(false)
        val vm = buildForumViewModel(stickyCount = 1)

        compose.setContent {
            HiTheme(eInkMode = true) {
                CompositionLocalProvider(
                    LocalFeatureTipController provides if (provideController) {
                        FeatureTipController(seen) { tip -> seen = seen + tip }
                    } else null,
                ) {
                    ForumPane(
                        source = ForumListSource.Forum(2),
                        chromeSpec = ForumChromeSpec(showForumTabs = false, useGlassTopBar = false),
                        selectedTid = null,
                        onSelectSource = {},
                        onOpenThread = {},
                        onOpenLogin = {},
                        viewModel = vm,
                    )
                }
            }
        }
        compose.waitForIdle()
        // Controller 为 null（旧测试/未加载完成）时不渲染
        compose.onNodeWithText("小技巧：", substring = true).assertDoesNotExist()

        provideController = true
        compose.waitForIdle()
        compose.onNodeWithText("小技巧：", substring = true).assertIsDisplayed()
        compose.onNodeWithContentDescription("知道了，关闭提示").performClick()
        compose.waitForIdle()
        assertTrue(FeatureTip.FORUM_LIST in seen)
        compose.onNodeWithText("小技巧：", substring = true).assertDoesNotExist()
    }

    @Test
    fun threadDetailPane_tipFollowsTypographyEntry_andOnlyDismissesOnCloseOrOpeningTypography() {
        var seen by mutableStateOf(emptySet<FeatureTip>())
        var typography by mutableStateOf<ReadingTypographyController?>(null)
        val vm = ThreadDetailViewModel(FakeDetailRepo(totalPages = 2), idleGateway())

        compose.setContent {
            HiTheme {
                CompositionLocalProvider(
                    LocalFeatureTipController provides FeatureTipController(seen) { tip -> seen = seen + tip },
                    LocalReadingTypographyController provides typography,
                ) {
                    ThreadDetailPane(
                        args = ThreadNavArgs(tid = "5001", title = "实用提示测试帖标题", fid = 2),
                        chromeSpec = DetailChromeSpec(showBack = true),
                        onBack = {},
                        onOpenLogin = {},
                        listState = rememberLazyListState(),
                        viewModel = vm,
                    )
                }
            }
        }
        compose.waitForIdle()

        val tipText = "底部按钮太低？点 Aa → 悬浮按钮，调高翻页和回复按钮。"
        compose.onNodeWithContentDescription("知道了，关闭提示").assertDoesNotExist()
        typography = ReadingTypographyController()
        compose.onNodeWithText(tipText).assertIsDisplayed()
        compose.onNodeWithText("实用提示测试帖标题").assertIsDisplayed()

        // 手动关闭
        compose.onNodeWithContentDescription("知道了，关闭提示").performClick()
        compose.waitForIdle()
        assertTrue(FeatureTip.THREAD_DETAIL in seen)
        compose.onNodeWithText(tipText).assertDoesNotExist()

        // 楼层菜单与排版提示无关。
        seen = emptySet()
        compose.waitForIdle()
        compose.onNodeWithText(tipText).assertIsDisplayed()
        compose.onNodeWithText("1楼").performClick()
        compose.waitForIdle()
        assertTrue(FeatureTip.THREAD_DETAIL !in seen)
        compose.onNodeWithText("引用回复").assertIsDisplayed()
        compose.onNodeWithText("复制").performClick()
        compose.waitForIdle()
        compose.onNodeWithText(tipText).assertIsDisplayed()

        compose.runOnIdle { vm.toggleThreadTopBarPinnedAction(ThreadTopBarAction.TYPOGRAPHY) }
        val moreTip = "从「更多 → 字号与排版 → 悬浮按钮」调节底部间距。"
        compose.onNodeWithText(tipText).assertDoesNotExist()
        compose.onNodeWithText(moreTip).assertIsDisplayed()
        compose.onNodeWithContentDescription("更多").performClick()
        compose.onNodeWithText("字号与排版").performClick()
        compose.waitForIdle()
        assertTrue(FeatureTip.THREAD_DETAIL in seen)
        compose.onNodeWithText(moreTip).assertDoesNotExist()
    }

    private fun buildForumViewModel(stickyCount: Int, newRepliesAt: Int? = null): ForumViewModel {
        val raw = (1..maxOf(4, newRepliesAt ?: 0)).map { idx ->
            ThreadSummary(
                tid = (1000 + idx).toString(),
                title = "测试帖子 $idx",
                titleColor = null,
                typeName = null,
                isSticky = idx <= stickyCount,
                isNew = false,
                isPoll = false,
                author = "作者$idx",
                authorId = idx.toString(),
                avatarUrl = null,
                timeCreate = "2026-12-29",
                timeUpdate = "刚刚",
                lastPostAuthor = "回复者",
                replyCountText = "5",
                viewCountText = "50",
                withPic = false,
                maxPage = 1,
            )
        }
        val states = LinkedHashMap<ThreadListQuery, MutableStateFlow<ThreadListLoadState>>()
        val threadRepo = object : ThreadListRepository {
            override suspend fun loadPage(query: ThreadListQuery, startPage: Int, existingTids: Set<String>, minVisibleItems: Int, maxAutoBackfillPages: Int, priority: AccessPriority) =
                refresh(query, minVisibleItems, maxAutoBackfillPages, priority)
            override suspend fun refresh(query: ThreadListQuery, minVisibleItems: Int, maxAutoBackfillPages: Int, priority: AccessPriority): ThreadListLoadResult {
                val items = raw.mapIndexed { index, thread ->
                    if (index + 1 == newRepliesAt) ThreadListItem(thread, true, lastReadReplies = 3)
                    else ThreadListItem(thread, false)
                }
                states.getOrPut(query) { MutableStateFlow(ThreadListLoadState(query = query)) }.value =
                    ThreadListLoadState(query, items, 1, 1, false, 1, emptyMeta(), false, stopReason = ThreadListBackfillStopReason.REACHED_LAST_PAGE)
                return ThreadListBatchResult(query, false, raw, items, 1, 1, false, 1, emptyMeta(), stopReason = ThreadListBackfillStopReason.REACHED_LAST_PAGE)
            }
            override suspend fun loadMore(query: ThreadListQuery, minVisibleItems: Int, maxAutoBackfillPages: Int, priority: AccessPriority) =
                refresh(query, minVisibleItems, maxAutoBackfillPages, priority)
            override fun observeThreadList(query: ThreadListQuery): Flow<ThreadListLoadState> =
                states.getOrPut(query) { MutableStateFlow(ThreadListLoadState(query = query)) }
            override fun observeFiltered(rawThreads: Flow<List<ThreadSummary>>) =
                rawThreads.map { l -> l.map { ThreadListItem(it, false) } }
        }
        val searchRepo = object : SearchRepository {
            override val searchHistory: Flow<List<String>> = MutableStateFlow(emptyList())
            override suspend fun search(query: String, author: String, forumId: Int?, fullText: Boolean, page: Int, searchId: String?, priority: AccessPriority, recordHistory: Boolean, sortOrder: SearchSortOrder, timeRange: SearchTimeRange, digestOnly: Boolean) =
                getNewPosts(page, searchId, priority)
            override suspend fun getNewPosts(page: Int, searchId: String?, priority: AccessPriority, hours: Int) =
                SearchResult.Success(page, false, SearchPage("sid", 1, emptyList(), emptyMeta()))
            override suspend fun getMyThreads(page: Int, priority: AccessPriority): MyThreadsResult = throw UnsupportedOperationException()
            override suspend fun getMyReplies(page: Int, priority: AccessPriority): MyRepliesResult = throw UnsupportedOperationException()
            override suspend fun recordSearchHistory(query: String) = emptyList<String>()
            override suspend fun removeSearchHistory(query: String): RemovedSearchHistoryEntry? = null
            override suspend fun restoreSearchHistory(query: String, index: Int) = emptyList<String>()
            override suspend fun clearSearchHistory() = Unit
            override suspend fun resolveForumLink(rawInput: String): ResolvedForumLink? = null
        }
        val account = SavedAccount("42", "HiUser", "0".repeat(32), lastLoginAt = 1L)
        val authRepo = object : AuthRepository {
            override val currentAccount: StateFlow<SavedAccount?> = MutableStateFlow(account).asStateFlow()
            override val savedAccounts: StateFlow<List<SavedAccount>> = MutableStateFlow(listOf(account)).asStateFlow()
            override val authState: StateFlow<AuthState> = MutableStateFlow<AuthState>(AuthState.SignedIn(account)).asStateFlow()
            override val sessionEpoch: Long = 1L
            override suspend fun login(username: String, passwordOrMd5: String, securityQuestionId: Int, securityAnswer: String) = LoginResult.Failure("offline")
            override suspend fun switchAccount(uid: String) = LoginResult.Failure("offline")
            override suspend fun logout() = Unit
            override suspend fun removeAccount(uid: String) = Unit
            override suspend fun trySilentRelogin(failedEpoch: Long, priority: AccessPriority) = SilentReloginResult.NotLoggedIn
        }
        return ForumViewModel(threadRepo, searchRepo, FakeSettingsRepository(AppSettings()), authRepo, idleGateway())
    }

    private class FakeDetailRepo(private val totalPages: Int) : ThreadDetailRepository {
        override suspend fun loadPage(
            tid: String,
            page: Int,
            filter: ThreadDetailFilter,
            recordHistory: Boolean,
            forumName: String?,
            priority: AccessPriority,
        ): ThreadDetailLoadResult {
            val floors = (1..3).map { idx ->
                PostFloor(
                    postId = "${tid}_p${page}_$idx",
                    floor = (page - 1) * 3 + idx,
                    page = page,
                    uid = if (idx == 1) "1001" else "200$idx",
                    author = if (idx == 1) "楼主" else "坛友$idx",
                    avatarUrl = null,
                    timePost = "2026-12-29 10:0$idx",
                    isWarned = false,
                    postStatus = null,
                    signature = null,
                    poll = null,
                    blocks = listOf(ContentBlock.Text(listOf(InlineSpan.Plain("第 $page 页第 $idx 楼正文内容。")))),
                )
            }
            return ThreadDetailLoadResult.Success(
                page = ThreadDetailPage(
                    tid = tid,
                    fid = 2,
                    title = "实用提示测试帖标题",
                    page = page,
                    lastPage = totalPages,
                    floors = floors,
                    postsPerPageEstimate = 3,
                    meta = emptyMeta(),
                    hasPostList = true,
                ),
                filter = filter,
                threadAuthorId = "1001",
            )
        }
        override suspend fun loadLastPage(tid: String, recordHistory: Boolean, forumName: String?, priority: AccessPriority) =
            loadPage(tid, totalPages, ThreadDetailFilter.All, recordHistory, forumName, priority)
        override suspend fun loadByPostId(pid: String, tid: String?, recordHistory: Boolean, forumName: String?, priority: AccessPriority) =
            loadPage(tid ?: "5001", 1, ThreadDetailFilter.All, recordHistory, forumName, priority)
        override suspend fun getReadingPosition(tid: String): ReadingPositionEntity? = null
        override suspend fun saveReadingPosition(tid: String, page: Int, pid: String, offsetPx: Int, filterMode: ReadingFilterMode, filterUid: String?, filterUserName: String?) = Unit
        override fun observeFloors(floorsFlow: Flow<List<PostFloor>>): Flow<List<ThreadDetailFloorItem>> =
            floorsFlow.map { list -> list.map { ThreadDetailFloorItem(it, isAuthorBlocked = false) } }
        override fun observeVisibleFloors(floorsFlow: Flow<List<PostFloor>>): Flow<List<ThreadDetailFloorItem>> = observeFloors(floorsFlow)
        override fun mapFloorsWithBlacklist(floors: List<PostFloor>, blockedUsernames: Set<String>?) =
            floors.map { ThreadDetailFloorItem(it, isAuthorBlocked = false) }
        override fun filterBlockedFloors(floors: List<PostFloor>, blockedUsernames: Set<String>?) = floors
        override suspend fun submitPollVote(fid: Int, tid: String, formhash: String, optionIds: List<String>, maxChoices: Int?, priority: AccessPriority): PollVoteResult =
            throw UnsupportedOperationException()
    }

    companion object {
        private fun emptyMeta() = DiscuzPageMeta(DiscuzSessionInfo(true, "42", "HiUser"), "fh", null, PromptCounts())
        private fun idleGateway() = SiteAccessGateway(OkHttpClient(), ChallengeDetector(), ChallengeSolver { SolveResult.Cancelled })
    }
}
