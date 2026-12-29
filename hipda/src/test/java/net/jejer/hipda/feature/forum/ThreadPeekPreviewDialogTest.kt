package net.jejer.hipda.feature.forum

import android.app.Application
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import net.jejer.hipda.feature.imageviewer.FakeImageViewerMediaActions
import net.jejer.hipda.feature.imageviewer.FakeOriginalImageDownloader
import net.jejer.hipda.feature.imageviewer.ImageViewerOverlay
import net.jejer.hipda.feature.imageviewer.ViewerTestImageLoader
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import net.jejer.hipda.data.settings.PostImageQuality
import net.jejer.hipda.data.threaddetail.ThreadDetailLoadResult
import net.jejer.hipda.feature.app.OfflineTestImageLoader
import net.jejer.hipda.feature.common.ImageViewerLaunchArgs
import net.jejer.hipda.feature.common.LocalHiImageLoader
import net.jejer.hipda.feature.common.ThreadNavArgs
import net.jejer.hipda.feature.imageviewer.LocalImageViewerVisible
import net.jejer.hipda.feature.threaddetail.media.LocalPostImageQuality
import net.jejer.hipda.parser.common.DiscuzPageMeta
import net.jejer.hipda.parser.common.DiscuzSessionInfo
import net.jejer.hipda.parser.common.PromptCounts
import net.jejer.hipda.parser.threaddetail.ContentBlock
import net.jejer.hipda.parser.threaddetail.InlineSpan
import net.jejer.hipda.parser.threaddetail.PostFloor
import net.jejer.hipda.parser.threaddetail.TextFormat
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
        )
        return ThreadDetailLoadResult.Success(page = page, forumName = "Discovery")
    }

    @Test
    fun ngClassic_previewTitleAndAuthorUseSameAccentAsThread() = withAnimatorDurationScale(0f) {
        val cached = sampleCachedSuccess()
        val special = mutableStateOf<String?>(null)
        setContent {
            HiTheme(themeMode = HiThemeMode.LIGHT, showAvatars = false) {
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
                val expected = if (text == "速览标题" && raw == "#8b0000") androidx.compose.ui.graphics.Color(0xFF8B0000) else HiColorPresets.Brand.color
                assertEquals(expected, results.single().layoutInput.style.color)
            }
        }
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
        onNodeWithText("直达末页").assertIsDisplayed().performClick()
        waitForIdle()

        assertTrue(dismissed)
        assertNotNull(openedArgs)
        assertTrue(openedArgs!!.openLastPage)
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w320dp-h640dp-xhdpi", fontScale = 1.3f)
    fun compactPreview_narrowLargeText_keepsAllActionsReadable() = checkCompactActions()

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w640dp-h320dp-land-xhdpi", fontScale = 1.3f)
    fun compactPreview_landscape_keepsActionsAboveLongBody() = checkCompactActions()

    private fun checkCompactActions() = withAnimatorDurationScale(0f) {
        val cached = sampleCachedSuccess()
        val body = ContentBlock.Text(listOf(InlineSpan.Plain("长正文内容。".repeat(100), TextFormat())))
        val floor = cached.page.floors.first().copy(blocks = listOf(body))
        val longPost = cached.copy(page = cached.page.copy(floors = listOf(floor)))
        setContent {
            HiTheme {
                ThreadPeekPreviewDialog(
                    navArgs = ThreadNavArgs("777001", title = "速览主题".repeat(12), author = "tester"),
                    initialCached = longPost,
                    loadPreview = { _, _, _ -> error("不应重新请求") },
                    onDismiss = {},
                    onOpenThread = {},
                )
            }
        }
        for (label in listOf("只看楼主", "直达末页", "进入帖子")) {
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
    fun headerAttentionButton_togglesAndReflectsState() = withAnimatorDurationScale(0f) {
        val attention = mutableStateOf(false)
        var toggles = 0
        val cached = sampleCachedSuccess()
        setContent {
            HiTheme {
                CompositionLocalProvider(LocalPostImageQuality provides PostImageQuality.CLICK_TO_LOAD) {
                    ThreadPeekPreviewDialog(
                        navArgs = ThreadNavArgs("777001", title = "速览关注测试"),
                        initialCached = cached,
                        loadPreview = { _, _, _ -> error("已缓存") },
                        onDismiss = {},
                        onOpenThread = {},
                        isAttention = attention.value,
                        onToggleAttention = {
                            toggles++
                            attention.value = !attention.value
                        },
                    )
                }
            }
        }
        onNodeWithContentDescription("关注").assertIsDisplayed().performClick()
        waitForIdle()
        assertEquals(1, toggles)
        onNodeWithContentDescription("取消关注").assertIsDisplayed()
    }
}
