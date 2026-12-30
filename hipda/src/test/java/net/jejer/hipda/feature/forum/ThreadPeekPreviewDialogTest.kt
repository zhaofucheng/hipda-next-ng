package net.jejer.hipda.feature.forum

import net.jejer.hipda.data.favorite.FavoriteCacheSnapshot
import net.jejer.hipda.data.favorite.FavoriteKind
import net.jejer.hipda.feature.common.LocalThreadRelations
import android.app.Application
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import net.jejer.hipda.data.readlater.ReadLaterStore
import net.jejer.hipda.data.settings.PostImageQuality
import net.jejer.hipda.data.threaddetail.ThreadDetailLoadResult
import net.jejer.hipda.feature.app.LocalReadLater
import net.jejer.hipda.feature.app.OfflineTestImageLoader
import net.jejer.hipda.feature.app.ReadLaterActions
import net.jejer.hipda.feature.common.ImageViewerLaunchArgs
import net.jejer.hipda.feature.common.LocalHiImageLoader
import net.jejer.hipda.feature.common.SingleHostPaneSnackbarController
import net.jejer.hipda.feature.common.ThreadNavArgs
import net.jejer.hipda.feature.imageviewer.FakeImageViewerMediaActions
import net.jejer.hipda.feature.imageviewer.FakeOriginalImageDownloader
import net.jejer.hipda.feature.imageviewer.ImageViewerOverlay
import net.jejer.hipda.feature.imageviewer.LocalImageViewerVisible
import net.jejer.hipda.feature.imageviewer.ViewerTestImageLoader
import net.jejer.hipda.feature.threaddetail.body.TextColorContrastAdjuster
import net.jejer.hipda.feature.threaddetail.media.LocalPostImageQuality
import net.jejer.hipda.parser.common.DiscuzPageMeta
import net.jejer.hipda.parser.common.DiscuzSessionInfo
import net.jejer.hipda.parser.common.PromptCounts
import net.jejer.hipda.parser.threaddetail.ContentBlock
import net.jejer.hipda.parser.threaddetail.InlineSpan
import net.jejer.hipda.parser.threaddetail.PostFloor
import net.jejer.hipda.parser.threaddetail.TextFormat
import net.jejer.hipda.parser.threaddetail.ThreadAuthorStats
import net.jejer.hipda.parser.threaddetail.ThreadDetailPage
import net.jejer.hipda.testing.withAnimatorDurationScale
import net.jejer.hipda.ui.designsystem.HiColorPresets
import net.jejer.hipda.ui.designsystem.HiTheme
import net.jejer.hipda.ui.designsystem.HiThemeMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34], qualifiers = "w411dp-h891dp-xhdpi")
class ThreadPeekPreviewDialogTest {

    private fun sampleCachedSuccess(): ThreadDetailLoadResult.Success {
        val page = ThreadDetailPage(
            tid = "777001",
            fid = 2,
            title = "长按速览回归测试标题",
            page = 1,
            lastPage = 3,
            floors = listOf(
                PostFloor(
                    postId = "10001",
                    floor = 1,
                    page = 1,
                    uid = "42",
                    author = "tester",
                    avatarUrl = null,
                    timePost = "2026-12-26 01:00",
                    isWarned = false,
                    postStatus = null,
                    signature = null,
                    poll = null,
                    blocks = listOf(
                        ContentBlock.Text(listOf(InlineSpan.Plain("速览正文内容测试", TextFormat()))),
                        ContentBlock.Quote(
                            authorAndTime = "alice 发表于 2026-12-25",
                            contentHtml = "",
                            contentText = "这是一段引用内容",
                            targetTid = null,
                            targetPid = "9999",
                        ),
                        ContentBlock.Image("https://img.example.com/1.jpg", "https://img.example.com/1_t.jpg", 1024L),
                        ContentBlock.Image("https://img.example.com/2.jpg", "https://img.example.com/2_t.jpg", 2048L),
                        ContentBlock.Image("https://img.example.com/3.jpg", "https://img.example.com/3_t.jpg", 3072L),
                        ContentBlock.Image("https://img.example.com/4.jpg", "https://img.example.com/4_t.jpg", 4096L),
                    ),
                ),
            ),
            postsPerPageEstimate = null,
            meta = DiscuzPageMeta(
                session = DiscuzSessionInfo(isLoggedIn = true, uid = "42", username = "tester"),
                formhash = "abc12345",
                errorMessage = null,
                promptCounts = PromptCounts(),
            ),
            hasPostList = true,
            authorStats = ThreadAuthorStats(2011, 706),
        )
        return ThreadDetailLoadResult.Success(page = page, forumName = "Discovery")
    }

    @Test
    fun ngClassic_previewUsesNormalTitleUnlessForumSetsColorAndCorrectsSmallAuthorText() = withAnimatorDurationScale(0f) {
        val cached = sampleCachedSuccess()
        val special = mutableStateOf<String?>(null)
        var background = Color.Unspecified
        var defaultTitle = Color.Unspecified
        setContent {
            HiTheme(themeMode = HiThemeMode.LIGHT, showAvatars = false) {
                background = MaterialTheme.colorScheme.surfaceContainer
                defaultTitle = MaterialTheme.colorScheme.onSurface
                ThreadPeekPreviewDialog(
                    navArgs = ThreadNavArgs("777001", title = "速览标题", titleColor = special.value),
                    initialCached = cached, loadPreview = { _, _, _ -> error("无需重新请求") },
                    onDismiss = {}, onOpenThread = {},
                )
            }
        }
        for (raw in listOf(null, "#8b0000", "invalid")) {
            runOnIdle { special.value = raw }
            for (text in listOf("速览标题", "tester")) {
                val node = onNodeWithText(text, useUnmergedTree = true).assertIsDisplayed().fetchSemanticsNode()
                val results = mutableListOf<TextLayoutResult>()
                node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(results)
                val color = results.single().layoutInput.style.color
                if (text == "速览标题") {
                    assertEquals(if (raw == "#8b0000") Color(0xFF8B0000) else defaultTitle, color)
                } else {
                    assertTrue(TextColorContrastAdjuster.wcagContrastRatio(color, background) >= 4.5f)
                }
            }
        }
    }

    @Test
    fun preview_authorStatsRequireMatchingFirstFloorAndRefreshWhenBlocked() = withAnimatorDurationScale(0f) {
        val cached = sampleCachedSuccess()
        val online = cached.copy(page = cached.page.copy(authorStats = ThreadAuthorStats(2011, 706, true)))
        val data = mutableStateOf(online)
        val blocked = mutableStateOf(emptySet<String>())
        val hideBlocked = mutableStateOf(false)
        var dismissCount = 0
        setContent {
            HiTheme(showAvatars = false) {
                ThreadPeekPreviewDialog(
                    ThreadNavArgs("777001", title = "资料", author = "旧昵称"), data.value,
                    loadPreview = { _, _, _ -> error("已缓存") }, onDismiss = { dismissCount++ }, onOpenThread = {},
                    blockedUsernames = blocked.value, hideBlockedAuthors = hideBlocked.value,
                )
            }
        }
        val stats = "2011 年注册 · 706 帖"
        onNodeWithText(stats).assertIsDisplayed()
        onNodeWithText("在线").assertIsDisplayed()
        runOnIdle { blocked.value = setOf("tester") }
        onNodeWithText(stats).assertDoesNotExist()
        onNodeWithText("在线").assertDoesNotExist()
        onNodeWithText("黑名单").assertIsDisplayed()
        runOnIdle {
            blocked.value = emptySet()
            data.value = online.copy(threadAuthorId = "99")
        }
        onNodeWithText("黑名单").assertDoesNotExist()
        onNodeWithText(stats).assertDoesNotExist()
        onNodeWithText("在线").assertDoesNotExist()
        runOnIdle { data.value = cached.copy(page = cached.page.copy(authorStats = ThreadAuthorStats(2011, null))) }
        onNodeWithText("2011 年注册").assertIsDisplayed()
        onNodeWithText("离线").assertDoesNotExist()
        runOnIdle {
            assertEquals(0, dismissCount)
            hideBlocked.value = true
            blocked.value = setOf("tester")
        }
        onNodeWithText("资料").assertDoesNotExist()
        runOnIdle { assertEquals(1, dismissCount) }
    }

    @Test
    fun preview_deltaAuthorAndDefaultKeepTheOriginalReadingSnapshot() = withAnimatorDurationScale(0f) {
        val args = ThreadNavArgs("777001", title = "浏览", replyCountAtOpen = 68, previousReplies = 61)
        val cached = sampleCachedSuccess()
        val events = mutableListOf<ThreadNavArgs>()
        var dismissals = 0
        setContent {
            HiTheme {
                ThreadPeekPreviewDialog(
                    args, cached, loadPreview = { _, _, _ -> error("已缓存") },
                    onDismiss = { dismissals++ }, onOpenThread = { events += it },
                )
            }
        }
        onNodeWithText("68 回复").assertIsDisplayed()
        assertTrue(events.isEmpty())
        onNodeWithText("+7").assertIsDisplayed().performClick()
        onNodeWithText("只看楼主").performClick()
        onNodeWithText("进入帖子").performClick()
        assertEquals(listOf(args.copy(openNewReplies = true), args.copy(authorOnly = true), args), events)
        assertEquals(3, dismissals)
    }

    @Test
    fun preview_hidesSecondaryJumpsOnlyWithConfirmedSingleFloor() = withAnimatorDurationScale(0f) {
        val cached = sampleCachedSuccess()
        val single = cached.copy(page = cached.page.copy(lastPage = 1))
        val data = mutableStateOf(single)
        val count = mutableStateOf(0)
        setContent {
            HiTheme {
                ThreadPeekPreviewDialog(
                    ThreadNavArgs("777001", title = "单楼", replyCountAtOpen = count.value), data.value,
                    loadPreview = { _, _, _ -> error("已缓存") }, onDismiss = {}, onOpenThread = {},
                )
            }
        }
        onNodeWithText("暂无回复").assertIsDisplayed()
        onNodeWithText("进入帖子").assertIsDisplayed()
        onNodeWithText("到末楼").assertDoesNotExist()
        onNodeWithText("只看楼主").assertDoesNotExist()
        runOnIdle { count.value = 1 }
        onNodeWithText("到末楼").assertIsDisplayed()
        onNodeWithText("只看楼主").assertIsDisplayed()
        runOnIdle { count.value = 0; data.value = cached }
        onNodeWithText("暂无回复").assertDoesNotExist()
        onNodeWithText("到末楼").assertIsDisplayed()
        runOnIdle { data.value = single.copy(page = single.page.copy(floors = emptyList())) }
        onNodeWithText("只看楼主").assertIsDisplayed()
        onNodeWithText("2011 年注册 · 706 帖").assertDoesNotExist()
    }

    @Test
    fun previewAuthor_hidingAvatarsKeepsNameClickableAndUsesRealFirstFloor() = withAnimatorDurationScale(0f) {
        val cached = sampleCachedSuccess()
        val events = mutableListOf<String>()
        setContent {
            HiTheme(showAvatars = false) {
                ThreadPeekPreviewDialog(
                    navArgs = ThreadNavArgs("777001", title = "标题", author = "旧昵称"),
                    initialCached = cached, listAuthorId = "99",
                    loadPreview = { _, _, _ -> error("不应重新请求") },
                    onDismiss = { events += "close" },
                    onOpenThread = { error("不应进入帖子") },
                    onOpenUserProfile = { uid, name -> events += "$uid/$name" },
                )
            }
        }
        onNodeWithText("tester").assertIsDisplayed().performClick()
        assertEquals(listOf("42/tester"), events)
    }

    @Test
    @Config(qualifiers = "w320dp-h640dp-xhdpi", fontScale = 1.3f)
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun previewAuthor_longNameScrollDoesNotOpenProfileOrMoveFilter() = withAnimatorDurationScale(0f) {
        val cached = sampleCachedSuccess()
        val name = "楼主名字很长".repeat(8)
        val data = cached.copy(page = cached.page.copy(
            floors = listOf(cached.page.floors.first().copy(author = name)),
            authorStats = ThreadAuthorStats(2011, 123456, false),
        ))
        val actions = mutableListOf<String>()
        setContent {
            HiTheme(eInkMode = true) {
                ThreadPeekPreviewDialog(
                    ThreadNavArgs("777001", title = "速览", replyCountAtOpen = 4), data,
                    loadPreview = { _, _, _ -> error("无需重载") },
                    onDismiss = { actions += "close" },
                    onOpenThread = { if (it.authorOnly) actions += "author" },
                    onOpenUserProfile = { uid, _ -> actions += uid },
                )
            }
        }
        onNodeWithText("离线").assertIsDisplayed()
        val filter = onNodeWithText("只看楼主").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        val before = filter.fetchSemanticsNode().boundsInRoot
        val scroll = SemanticsProperties.HorizontalScrollAxisRange
        val names = onNode(SemanticsMatcher.keyIsDefined(scroll) and hasAnyDescendant(hasText(name)), useUnmergedTree = true)
        assertTrue(names.fetchSemanticsNode().config[scroll].maxValue() > 0)
        names.performTouchInput { swipeLeft() }
        waitForIdle()
        assertTrue(names.fetchSemanticsNode().config[scroll].value() > 0)
        assertEquals(before, filter.fetchSemanticsNode().boundsInRoot)
        assertTrue(actions.isEmpty())
        names.performTouchInput { click() }
        assertEquals(listOf("42"), actions)
        filter.performClick()
        assertEquals(listOf("42", "close", "author"), actions)
    }

    @Test
    fun previewAuthor_missingFirstFloorDoesNotLinkToAReplyOrInvalidUid() = withAnimatorDurationScale(0f) {
        val cached = sampleCachedSuccess()
        val reply = cached.page.floors.single().copy(floor = 2)
        val withoutOp = cached.copy(page = cached.page.copy(floors = listOf(reply)))
        setContent {
            HiTheme {
                ThreadPeekPreviewDialog(
                    navArgs = ThreadNavArgs("777001", title = "标题", author = "未知楼主"),
                    initialCached = null, listAuthorId = "0",
                    loadPreview = { _, _, _ -> withoutOp },
                    onDismiss = {}, onOpenThread = {}, onOpenUserProfile = { _, _ -> error("没有有效楼主") },
                )
            }
        }
        onNodeWithText("未知楼主").assertIsDisplayed().assertHasNoClickAction()
        onNodeWithText("tester").assertDoesNotExist()
        onNodeWithText("速览正文内容测试").assertDoesNotExist()
    }

    @Test
    fun dialog_rendersCachedBodyQuoteAndOpensLastPageWithoutOom() = withAnimatorDurationScale(1f) {
        var dismissed = false
        var openedArgs: ThreadNavArgs? = null
        val navArgs = ThreadNavArgs(
            tid = "777001",
            title = "长按速览回归测试标题",
            fid = 2,
            forumName = "Discovery",
            author = "tester",
        )
        val cached = sampleCachedSuccess()

        setContent {
            HiTheme(HiThemeMode.LIGHT, seed = HiColorPresets.Brand.toSeed()) {
                ThreadPeekPreviewDialog(
                    navArgs = navArgs,
                    initialCached = cached,
                    loadPreview = { _, _, _ -> cached },
                    onDismiss = { dismissed = true },
                    onOpenThread = { openedArgs = it },
                )
            }
        }
        waitForIdle()

        onNodeWithText("长按速览回归测试标题").assertIsDisplayed()
        onNodeWithText("速览正文内容测试").assertIsDisplayed()
        onNodeWithText("这是一段引用内容").assertIsDisplayed()
        onNodeWithText("只看楼主").assertIsDisplayed()
        onNodeWithText("进入帖子").assertIsDisplayed()
        onNodeWithText("到末楼").assertIsDisplayed().performClick()
        waitForIdle()

        assertTrue(dismissed)
        assertNotNull(openedArgs)
        assertTrue(openedArgs!!.openLastPage)
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w360dp-h800dp-xhdpi")
    fun compactPreview_phoneKeepsAllFiveActionsOnOneLine() = checkCompactActions("phone")

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w320dp-h640dp-xhdpi", fontScale = 1.3f)
    fun compactPreview_narrowLargeText_keepsAllActionsReadable() = checkCompactActions("narrow")

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w640dp-h320dp-land-xhdpi", fontScale = 1.3f)
    fun compactPreview_landscape_keepsActionsAboveLongBody() = checkCompactActions("landscape")

    @androidx.compose.runtime.Composable
    private fun testReadLater(): ReadLaterActions {
        val scope = rememberCoroutineScope()
        val resources = LocalContext.current.resources
        return remember { ReadLaterActions(scope, SingleHostPaneSnackbarController(SnackbarHostState()), resources) }
    }

    private fun checkCompactActions(name: String) = withAnimatorDurationScale(0f) {
        val cached = sampleCachedSuccess()
        val body = ContentBlock.Text(listOf(InlineSpan.Plain("长正文内容。".repeat(100), TextFormat())))
        val floor = cached.page.floors.first().copy(blocks = listOf(body))
        val longPost = cached.copy(page = cached.page.copy(floors = listOf(floor)))
        setContent {
            HiTheme {
                CompositionLocalProvider(
                    LocalReadLater provides testReadLater(),
                    LocalThreadRelations provides FavoriteCacheSnapshot(favoriteTids = setOf("777001"), attentionTids = setOf("777001")),
                ) {
                    ThreadPeekPreviewDialog(
                        navArgs = ThreadNavArgs(
                            "777001", title = "速览主题".repeat(12), author = "tester",
                            replyCountAtOpen = 68, previousReplies = 61,
                        ),
                        initialCached = longPost,
                        loadPreview = { _, _, _ -> error("不应重新请求") },
                        onDismiss = {}, onOpenThread = {}, onOpenUserProfile = { _, _ -> },
                        onToggleRelation = {},
                    )
                }
            }
        }
        val favorite = onNodeWithContentDescription("取消收藏").fetchSemanticsNode().boundsInRoot
        val enter = onNodeWithText("进入帖子").fetchSemanticsNode().boundsInRoot
        if (name == "narrow") assertTrue(favorite.bottom <= enter.top)
        else assertEquals(favorite.center.y, enter.center.y, 1f)
        for (description in listOf("取消关注帖子", "取消收藏", "加入稍后待读")) {
            onNodeWithContentDescription(description).assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        }
        onNodeWithText("+7").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        for (label in listOf("只看楼主", "到末楼", "进入帖子")) {
            onNodeWithText(label).assertIsDisplayed().assertHeightIsAtLeast(48.dp)
            val node = onNodeWithText(label, useUnmergedTree = true).fetchSemanticsNode()
            val results = mutableListOf<TextLayoutResult>()
            node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(results)
            val layout = results.single()
            // 按可见行的实际边界检查，避免把段落向上取整的空白当成裁字。
            assertEquals(label.length, layout.getLineEnd(0, visibleEnd = true))
            assertTrue("$label 文字被截断", layout.getLineLeft(0) >= 0f && layout.getLineRight(0) <= layout.size.width)
            assertFalse(layout.didOverflowHeight)
        }
    }

    @Test
    fun preview_showsNoticeAndFallback_andKeepsOriginalImagePositionInThumbOnlyMode() = withAnimatorDurationScale(0f) {
        val cached = sampleCachedSuccess()
        val blocks = mutableStateOf<List<ContentBlock>>(listOf(ContentBlock.Notice("需要回复才能查看")))
        var viewer: ImageViewerLaunchArgs? = null
        setContent {
            val floor = cached.page.floors.first().copy(blocks = blocks.value)
            val post = cached.copy(page = cached.page.copy(floors = listOf(floor)))
            HiTheme {
                CompositionLocalProvider(
                    LocalHiImageLoader provides OfflineTestImageLoader,
                    LocalPostImageQuality provides PostImageQuality.THUMB_ONLY,
                ) {
                    key(blocks.value) {
                        ThreadPeekPreviewDialog(
                            navArgs = ThreadNavArgs("777001", title = "速览"),
                            initialCached = post,
                            loadPreview = { _, _, _ -> error("不应重新请求") },
                            onDismiss = {},
                            onOpenThread = {},
                            onOpenImageViewer = { viewer = it },
                        )
                    }
                }
            }
        }
        onNodeWithText("需要回复才能查看").assertIsDisplayed()
        runOnIdle { blocks.value = listOf(ContentBlock.Code("code")) }
        onNodeWithText("请进入帖子查看完整内容").assertIsDisplayed()
        runOnIdle {
            blocks.value = listOf(
                ContentBlock.Image("https://img.example.com/1.jpg", null, 1024L),
                ContentBlock.Image("https://img.example.com/2.jpg", "https://img.example.com/2_t.jpg", 2048L),
            )
        }
        onNodeWithContentDescription("查看第 2 张图片，共 2 张").assertIsDisplayed().performClick()
        assertEquals(1, viewer?.initialIndex)
        runOnIdle {
            blocks.value = List(9) { ContentBlock.Notice("段落$it") } + cached.page.floors.single().blocks
        }
        onNodeWithText("段落8").assertDoesNotExist()
        onNodeWithText("后续内容请进入帖子查看").performScrollTo().assertIsDisplayed()
        onNodeWithContentDescription("查看第 3 张图片，共 4 张").performScrollTo().performClick()
        assertEquals(2, viewer?.initialIndex)
        assertEquals(4, viewer?.urls?.size)
    }

    @Test
    fun dialog_clickToLoadModeHidesControlsFromAccessibilityUntilViewerCloses() = withAnimatorDurationScale(1f) {
        var dismissed = false
        var viewerArgs: ImageViewerLaunchArgs? = null
        val viewerVisible = mutableStateOf(false)
        val navArgs = ThreadNavArgs(
            tid = "777001",
            title = "长按速览回归测试标题",
            fid = 2,
            forumName = "Discovery",
            author = "tester",
        )
        val cached = sampleCachedSuccess()

        setContent {
            HiTheme(HiThemeMode.LIGHT, seed = HiColorPresets.Brand.toSeed()) {
                CompositionLocalProvider(
                    LocalPostImageQuality provides PostImageQuality.CLICK_TO_LOAD,
                    LocalImageViewerVisible provides viewerVisible.value,
                ) {
                    ThreadPeekPreviewDialog(
                        navArgs = navArgs,
                        initialCached = cached,
                        loadPreview = { _, _, _ -> cached },
                        onDismiss = { dismissed = true },
                        onOpenThread = {},
                        onOpenImageViewer = {
                            viewerArgs = it
                            viewerVisible.value = true
                        },
                    )
                }
            }
        }
        waitForIdle()

        onNodeWithText("含 4 张图片 · 点此查看").assertIsDisplayed().performClick()
        waitForIdle()

        assertFalse(dismissed)
        onNodeWithText("速览正文内容测试").assertDoesNotExist()
        onNodeWithText("速览正文内容测试", useUnmergedTree = true).assertIsDisplayed()
        runOnIdle { viewerVisible.value = false }
        waitForIdle()
        onNodeWithText("速览正文内容测试").assertIsDisplayed()
        assertFalse(dismissed)
        assertNotNull(viewerArgs)
        assertEquals(
            listOf(
                "https://img.example.com/1.jpg",
                "https://img.example.com/2.jpg",
                "https://img.example.com/3.jpg",
                "https://img.example.com/4.jpg",
            ),
            viewerArgs!!.urls,
        )
        assertEquals(
            listOf(
                "https://img.example.com/1_t.jpg",
                "https://img.example.com/2_t.jpg",
                "https://img.example.com/3_t.jpg",
                "https://img.example.com/4_t.jpg",
            ),
            viewerArgs.thumbnailUrls,
        )
    }

    @Test
    fun viewerBack_keepsSameScrolledCardForEveryExitFrame_andDoesNotReload() = withAnimatorDurationScale(1f) {
        val sample = sampleCachedSuccess()
        val floor = sample.page.floors.first()
        val longText = ContentBlock.Text(listOf(InlineSpan.Plain("需要滚动的正文。".repeat(110), TextFormat())))
        val page = sample.copy(page = sample.page.copy(floors = listOf(floor.copy(blocks = listOf(longText) + floor.blocks))))
        val loader = ViewerTestImageLoader.solid()
        val downloader = FakeOriginalImageDownloader()
        val actions = FakeImageViewerMediaActions()
        val viewer = mutableStateOf<ImageViewerLaunchArgs?>(null)
        val profile = mutableStateOf(false)
        lateinit var back: OnBackPressedDispatcher
        var loads = 0
        var dismissals = 0
        setContent {
            back = checkNotNull(LocalOnBackPressedDispatcherOwner.current).onBackPressedDispatcher
            HiTheme {
                CompositionLocalProvider(
                    LocalPostImageQuality provides PostImageQuality.THUMB_ONLY,
                    LocalHiImageLoader provides loader,
                    LocalImageViewerVisible provides (viewer.value != null),
                ) {
                    Box {
                        ThreadPeekPreviewDialog(
                            navArgs = ThreadNavArgs("777001", title = "速览"), initialCached = null,
                            coveredByProfile = profile.value,
                            loadPreview = { _, _, _ -> loads++; page },
                            onDismiss = { dismissals++ }, onOpenThread = {}, onOpenImageViewer = { viewer.value = it },
                        )
                        viewer.value?.let { ImageViewerOverlay(it, { viewer.value = null }, downloader, actions) }
                    }
                }
            }
        }
        val image = onNodeWithContentDescription("查看第 1 张图片，共 4 张", useUnmergedTree = true)
        image.performScrollTo().assertIsDisplayed()
        val before = image.fetchSemanticsNode()
        val bounds = before.boundsInRoot
        onNodeWithContentDescription("查看第 1 张图片，共 4 张").performClick()
        onNodeWithContentDescription("关闭").assertIsDisplayed()
        val requests = loader.requestCount
        mainClock.autoAdvance = false
        runOnIdle { back.onBackPressed() }
        var frames = 0
        while (viewer.value != null && frames < 80) {
            mainClock.advanceTimeByFrame()
            val current = image.fetchSemanticsNode()
            assertEquals(before.id, current.id)
            assertEquals(bounds, current.boundsInRoot)
            assertEquals(0, dismissals)
            frames++
        }
        mainClock.autoAdvance = true
        waitForIdle()
        assertTrue("应经历完整退场并关闭图片", frames in 2..79 && viewer.value == null)
        assertEquals(1, loads)
        assertEquals(requests, loader.requestCount)
        assertEquals(before.id, image.fetchSemanticsNode().id)
        runOnIdle { profile.value = true }
        onNodeWithText("进入帖子").assertDoesNotExist()
        runOnIdle { profile.value = false }
        onNodeWithText("进入帖子").assertIsDisplayed()
        assertEquals(before.id, image.fetchSemanticsNode().id)
        assertEquals(bounds, image.fetchSemanticsNode().boundsInRoot)
        assertEquals(1, loads)
        assertEquals(requests, loader.requestCount)
        runOnIdle { back.onBackPressed() }
        assertEquals(1, dismissals)
    }

    @Test
    fun scrim_onlyOutsideTapDismissesPreview() = withAnimatorDurationScale(0f) {
        var dismissals = 0
        val cached = sampleCachedSuccess()
        setContent {
            HiTheme {
                CompositionLocalProvider(LocalPostImageQuality provides PostImageQuality.CLICK_TO_LOAD) {
                    ThreadPeekPreviewDialog(
                        ThreadNavArgs("777001", title = "速览"), cached,
                        loadPreview = { _, _, _ -> error("已缓存") },
                        onDismiss = { dismissals++ }, onOpenThread = {},
                    )
                }
            }
        }
        onNodeWithText("速览").performTouchInput { click() }
        assertEquals(0, dismissals)
        onRoot().performTouchInput { click(Offset(4f, 4f)) }
        waitForIdle()
        assertEquals(1, dismissals)
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun footerTools_toggleAndReflectState() = withAnimatorDurationScale(0f) {
        ReadLaterStore.clearInMemoryForTest()
        val relations = mutableStateOf(FavoriteCacheSnapshot())
        val toggles = mutableListOf<FavoriteKind>()
        val cached = sampleCachedSuccess()
        setContent {
            HiTheme(HiThemeMode.LIGHT) {
                CompositionLocalProvider(
                    LocalPostImageQuality provides PostImageQuality.CLICK_TO_LOAD,
                    LocalReadLater provides testReadLater(),
                    LocalThreadRelations provides relations.value,
                ) {
                    ThreadPeekPreviewDialog(
                        navArgs = ThreadNavArgs("777001", title = "分享一个单手浏览的小技巧", replyCountAtOpen = 68, previousReplies = 61),
                        onOpenUserProfile = { _, _ -> },
                        initialCached = cached,
                        loadPreview = { _, _, _ -> error("已缓存") },
                        onDismiss = {},
                        onOpenThread = {},
                        onToggleRelation = { kind ->
                            toggles += kind
                            val current = relations.value
                            val next = if ("777001" in current.tidsFor(kind)) emptySet() else setOf("777001")
                            relations.value = when (kind) {
                                FavoriteKind.ATTENTION -> current.copy(attentionTids = next)
                                FavoriteKind.FAVORITE -> current.copy(favoriteTids = next)
                            }
                        },
                    )
                }
            }
        }
        onNodeWithText("2011 年注册 · 706 帖").assertIsDisplayed()
        onNodeWithContentDescription("关注帖子").assertIsDisplayed().performClick()
        waitForIdle()
        onNodeWithContentDescription("收藏").assertIsDisplayed().performClick()
        onNodeWithContentDescription("取消关注帖子").assertIsDisplayed()
        onNodeWithContentDescription("取消收藏").assertIsDisplayed().performClick()
        onNodeWithContentDescription("收藏").assertIsDisplayed()
        onNodeWithContentDescription("取消关注帖子").assertIsDisplayed()
        assertEquals(listOf(FavoriteKind.ATTENTION, FavoriteKind.FAVORITE, FavoriteKind.FAVORITE), toggles)
        try {
            onNodeWithContentDescription("加入稍后待读").assertIsDisplayed().performClick()
            onNodeWithContentDescription("移出稍后待读").assertIsDisplayed().performClick()
            onNodeWithContentDescription("加入稍后待读").assertIsDisplayed()
        } finally {
            ReadLaterStore.clearInMemoryForTest()
        }
    }
}
