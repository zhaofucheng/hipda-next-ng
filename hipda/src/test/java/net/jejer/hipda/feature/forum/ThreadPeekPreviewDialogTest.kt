package net.jejer.hipda.feature.forum

import android.app.Application
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import net.jejer.hipda.data.settings.PostImageQuality
import net.jejer.hipda.data.threaddetail.ThreadDetailLoadResult
import net.jejer.hipda.feature.common.ImageViewerLaunchArgs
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
    fun dialog_clickToLoadModeHidesWindowAndRestoresPreviewAfterViewer() = withAnimatorDurationScale(1f) {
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
}
