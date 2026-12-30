package net.jejer.hipda.feature.imageviewer

import android.app.Application
import android.content.Context
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.test.core.app.ApplicationProvider
import coil3.ImageLoader
import coil3.asImage
import coil3.decode.DataSource
import coil3.disk.DiskCache
import coil3.disk.directory
import coil3.memory.MemoryCache
import coil3.request.SuccessResult
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableSharedFlow
import net.jejer.hipda.feature.common.ImageViewerLaunchArgs
import net.jejer.hipda.feature.common.ImageViewerPageMeta
import net.jejer.hipda.feature.common.LocalHiImageLoader
import net.jejer.hipda.ui.designsystem.HiColorPresets
import net.jejer.hipda.ui.designsystem.HiTheme
import net.jejer.hipda.ui.designsystem.HiThemeMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34], qualifiers = "w411dp-h891dp-xhdpi")
class ImageViewerSessionTest {
    @get:Rule val composeRule = createComposeRule()

    @Test
    fun swipingBindsEachAttachmentSizeWithoutLeakingPreviousPage() {
        val args = ImageViewerLaunchArgs(
            listOf("https://img.example.invalid/one.jpg", "https://img.example.invalid/two.jpg"),
            pageMeta = listOf(ImageViewerPageMeta(fileSizeBytes = 262144), ImageViewerPageMeta(fileSizeBytes = -1)),
        )
        val loader = ViewerTestImageLoader.solid()
        composeRule.setContent {
            CompositionLocalProvider(LocalHiImageLoader provides loader) {
                HiTheme { ImageViewerOverlay(args, {}, FakeOriginalImageDownloader(), FakeImageViewerMediaActions()) }
            }
        }
        composeRule.onNodeWithText("查看原图 · 256 KB").assertIsDisplayed()
        composeRule.onRoot().performTouchInput { swipeLeft() }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("查看原图").assertIsDisplayed()
        composeRule.onNodeWithText("256 KB", substring = true).assertDoesNotExist()
    }

    @Test
    fun fileActionUsesExactSizeThenProgressThenNonClickableOriginal() {
        var state by mutableStateOf<OriginalDownloadState>(OriginalDownloadState.Idle)
        var cached by mutableStateOf<Long?>(2048L)
        composeRule.setContent {
            HiTheme {
                ImageViewerBottomBar(state, true, false, false, {}, {}, {}, metadataBytes = 4096L, cachedBytes = cached)
            }
        }
        composeRule.onNodeWithText("查看原图 · 2 KB").assertIsDisplayed()
        composeRule.onNodeWithText("已缓存").assertIsDisplayed()
        composeRule.runOnIdle { cached = null; state = OriginalDownloadState.Downloading(512, 2048, 0.25f) }
        composeRule.onNodeWithText("25% · 2 KB").assertIsDisplayed()
        composeRule.runOnIdle { state = OriginalDownloadState.Downloading(1024, null, null) }
        composeRule.onNodeWithText("已下载 1 KB").assertIsDisplayed()
        composeRule.runOnIdle { state = OriginalDownloadState.Completed(File("unused"), "image/png", 2048) }
        composeRule.onNodeWithText("原图 · 2 KB").assertIsDisplayed().assertHasNoClickAction()
    }

    @Test
    fun eInkOriginal_coarseProgressKeepsSizeCancelAndRetry() {
        val url = "https://img.example.invalid/one.jpg"
        val stream = MutableSharedFlow<OriginalDownloadState>(extraBufferCapacity = 2)
        val downloader = FakeOriginalImageDownloader { stream }
        val loader = ViewerTestImageLoader.solid()
        val args = ImageViewerLaunchArgs(listOf(url))
        composeRule.setContent {
            CompositionLocalProvider(LocalHiImageLoader provides loader) {
                HiTheme(eInkMode = true) { ImageViewerOverlay(args, {}, downloader, FakeImageViewerMediaActions()) }
            }
        }
        composeRule.onNodeWithText("查看原图").performClick()
        composeRule.runOnIdle { stream.tryEmit(OriginalDownloadState.Downloading(512, 2048, 0.25f)) }
        composeRule.onNodeWithText("20% · 2 KB").assertIsDisplayed()
        composeRule.runOnIdle { stream.tryEmit(OriginalDownloadState.Downloading(1536, 2048, 0.75f)) }
        composeRule.mainClock.advanceTimeBy(550)
        composeRule.onNodeWithText("70% · 2 KB").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("正在加载图片，点击取消").performClick()
        composeRule.onNodeWithText("查看原图").assertIsDisplayed().performClick()
        composeRule.runOnIdle { stream.tryEmit(OriginalDownloadState.Downloading(1024, null, null)) }
        composeRule.onNodeWithText("加载中").assertIsDisplayed()
        composeRule.runOnIdle { stream.tryEmit(OriginalDownloadState.Failed) }
        composeRule.onNodeWithText("重试原图").assertIsDisplayed().performClick()
        composeRule.onNodeWithContentDescription("正在加载图片，点击取消").assertIsDisplayed()
        assertEquals(1, downloader.cancelledCount.get())
        assertEquals(3, downloader.requestedUrls.size)
    }

    @Test
    fun swipeThenTapTitle_dismissesAndJumpsToDisplayedFloorEvenWhenItsCardIsOffscreen() {
        val urls = listOf("https://img.example.invalid/one.jpg", "https://img.example.invalid/two.jpg")
        val args = ImageViewerLaunchArgs(
            urls = urls,
            pageMeta = listOf(ImageViewerPageMeta(3, "甲", "p3#0"), ImageViewerPageMeta(9, "乙", "p9#0")),
        )
        val events = mutableListOf<String>()
        val sources = ImageViewerSources()
        sources.register("p3#0", ImageViewerSources.Source(urls.first(), null) { events.add("jump-$it") })
        val loader = ViewerTestImageLoader.solid()
        composeRule.setContent {
            CompositionLocalProvider(LocalHiImageLoader provides loader, LocalImageViewerSources provides sources) {
                HiTheme(HiThemeMode.DARK, seed = HiColorPresets.Brand.toSeed()) {
                    ImageViewerOverlay(args, { events.add("close") }, FakeOriginalImageDownloader(), FakeImageViewerMediaActions())
                }
            }
        }
        composeRule.onNodeWithText("第 3 楼 · 甲").assertIsDisplayed()
        composeRule.onRoot().performTouchInput { swipeLeft() }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("第 9 楼 · 乙").performClick()
        composeRule.waitForIdle()
        assertEquals(listOf("close", "jump-9"), events)
    }

    @Test
    fun changingGallery_cancelsPreviousShareWithoutWaitingForViewerDisposal() {
        val started = CompletableDeferred<Unit>()
        val cancelled = CompletableDeferred<Unit>()
        val actions = object : ImageViewerMediaActions {
            override suspend fun saveImage(url: String, cachedFile: File?) = false
            override suspend fun shareImage(url: String, cachedFile: File?): Boolean {
                started.complete(Unit)
                try {
                    awaitCancellation()
                } finally {
                    cancelled.complete(Unit)
                }
            }
        }
        var args by mutableStateOf(ImageViewerLaunchArgs(listOf("https://img.example.invalid/a.jpg")))
        val loader = ViewerTestImageLoader.solid()
        composeRule.setContent {
            CompositionLocalProvider(LocalHiImageLoader provides loader) {
                HiTheme(HiThemeMode.DARK, seed = HiColorPresets.Brand.toSeed()) {
                    ImageViewerOverlay(args, {}, FakeOriginalImageDownloader(), actions)
                }
            }
        }
        composeRule.onNodeWithContentDescription("分享").performClick()
        composeRule.waitForIdle()
        assertTrue(started.isCompleted)
        composeRule.runOnIdle { args = ImageViewerLaunchArgs(listOf("https://img.example.invalid/b.jpg")) }
        composeRule.waitForIdle()
        assertTrue(cancelled.isCompleted)
    }

    @Test
    fun diskOriginal_skipsThumbnailRequestWhileDecodingAndFallsBackIfUnreadable() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val url = "https://img.example.invalid/photo.jpg"
        val thumb = "https://img.example.invalid/thumb.jpg"
        val disk = DiskCache.Builder().directory(File(context.cacheDir, "viewer-disk")).maxSizeBytes(1_000_000).build()
        try {
            val editor = requireNotNull(disk.openEditor(url))
            editor.data.toFile().writeText("unreadable")
            editor.commit()
            val gate = CompletableDeferred<Unit>()
            val delegate = ViewerTestImageLoader { request ->
                if (request.data == url) {
                    gate.await()
                    throw java.io.IOException("bad cached file")
                }
                SuccessResult(createViewerPhotoBitmap(160, 120).asImage(), request, DataSource.NETWORK)
            }
            val loader = object : ImageLoader by delegate { override val diskCache = disk }
            val args = ImageViewerLaunchArgs(listOf(url), thumbnailUrls = listOf(thumb))
            composeRule.setContent {
                CompositionLocalProvider(LocalHiImageLoader provides loader) {
                    HiTheme { ImageViewerOverlay(args, {}, FakeOriginalImageDownloader(), FakeImageViewerMediaActions()) }
                }
            }
            composeRule.waitForIdle()
            assertEquals(listOf(url), delegate.requestedUrls)
            gate.complete(Unit)
            composeRule.waitUntil(4_000) { thumb in delegate.requestedUrls }
            composeRule.onNodeWithText("缩略图").assertIsDisplayed()
            assertEquals(listOf(url, thumb), delegate.requestedUrls)
        } finally {
            disk.shutdown()
        }
    }

    @Test
    fun placeholder_usesExactDecodedKeyWithExtrasAndSkipsRedundantThumbnailRequest() {
        val url = "https://img.example.invalid/a.jpg"
        val thumb = "https://img.example.invalid/a_small.jpg"
        val key = MemoryCache.Key(thumb, mapOf("size" to "640x480"))
        val cache = MemoryCache.Builder().maxSizeBytes(1024L * 1024).build()
        val image = createViewerPhotoBitmap(160, 120).asImage()
        cache[key] = MemoryCache.Value(image)
        val loader = ViewerTestImageLoader(cache) { request -> SuccessResult(image, request, DataSource.DISK) }
        val sources = ImageViewerSources()
        sources.register("p3#0", ImageViewerSources.Source(url, key, null))
        val args = ImageViewerLaunchArgs(listOf(url), pageMeta = listOf(ImageViewerPageMeta(boundsKey = "p3#0")), thumbnailUrls = listOf(thumb))
        composeRule.setContent {
            CompositionLocalProvider(LocalHiImageLoader provides loader, LocalImageViewerSources provides sources) {
                HiTheme(HiThemeMode.DARK, seed = HiColorPresets.Brand.toSeed()) {
                    ImageViewerOverlay(args, {}, FakeOriginalImageDownloader(), FakeImageViewerMediaActions())
                }
            }
        }
        composeRule.waitForIdle()
        assertEquals(listOf(url), loader.requestedUrls)
        assertEquals(key, loader.requests.single().placeholderMemoryCacheKey)
    }
}
