package net.jejer.hipda.feature.threaddetail.media

import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import coil3.ImageLoader
import coil3.asImage
import coil3.decode.DataSource
import coil3.disk.DiskCache
import coil3.disk.directory
import coil3.memory.MemoryCache
import coil3.request.CachePolicy
import coil3.request.SuccessResult
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import net.jejer.hipda.data.network.InMemorySiteCookieStore
import net.jejer.hipda.data.settings.PostImageQuality
import net.jejer.hipda.di.ImageLoaderModule
import net.jejer.hipda.feature.common.LocalHiImageLoader
import net.jejer.hipda.feature.common.imageViewerBoundsKey
import net.jejer.hipda.feature.imageviewer.ImageViewerSources
import net.jejer.hipda.feature.imageviewer.LocalImageViewerSources
import net.jejer.hipda.feature.imageviewer.LocalImageViewerVisible
import net.jejer.hipda.feature.imageviewer.createPngBytes
import net.jejer.hipda.parser.threaddetail.ContentBlock
import net.jejer.hipda.ui.designsystem.HiColorPresets
import net.jejer.hipda.ui.designsystem.HiTheme
import net.jejer.hipda.ui.designsystem.HiThemeMode
import okhttp3.OkHttpClient
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34], qualifiers = "w411dp-h840dp-xhdpi")
class PostImageCacheReentryTest {
    @get:Rule val compose = createComposeRule()
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private lateinit var saved: SavedTestNetworkState
    private val full = "https://img.example.invalid/full.jpg"
    private val thumb = "https://img.example.invalid/thumb.jpg"
    private val visible = mutableStateOf(true)
    private val viewerOpen = mutableStateOf(false)
    private val requests = ThreadImageRequests()
    private val sources = ImageViewerSources()
    private val image = hasClickAction() and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Image)
    private val cacheCheck = CompletableDeferred<Unit>()
    private val cache = MemoryCache.Builder().maxSizeBytes(4_000_000L).weakReferencesEnabled(false).build()
    private val disk = DiskCache.Builder().directory(File(context.cacheDir, "post-reentry")).maxSizeBytes(1_000_000).build()

    @Before
    fun setUp() {
        saved = captureTestNetworkState(context)
        configureTestNetworkState(context, false, ConnectivityManager.RESTRICT_BACKGROUND_STATUS_DISABLED)
        ImageAspectRatioCache.Default.clear()
    }

    @After
    fun tearDown() {
        disk.shutdown()
        restoreTestNetworkState(context, saved)
        ImageAspectRatioCache.Default.clear()
    }

    @Test
    fun clickToLoad_afterOneTap_reentryDisplaysOriginalWithoutAnotherRequest() {
        val loader = show(PostImageQuality.CLICK_TO_LOAD, fullWidth = 960)
        awaitTapPrompt()
        assertEquals(0, loader.requestCount)
        compose.onNodeWithText("点击加载图片").performClick()
        assertOriginalDisplayed()
        assertEquals(listOf(full), loader.requestedUrls)

        reenter()
        assertOriginalDisplayed()
        assertEquals(listOf(full), loader.requestedUrls)
    }

    @Test
    fun progressive_smallCompleteOriginalAndThumbnailCached_reentryNeverFallsBackToThumbnail() {
        val loader = show(PostImageQuality.HIGH_PROGRESSIVE, fullWidth = 320, thumbUrl = thumb)
        compose.waitUntil(4_000) { full in loader.requestedUrls }
        assertOriginalDisplayed()
        assertEquals(listOf(thumb, full), loader.requestedUrls)

        reenter()
        // 原图小于容器，允许 Coil 再核对尺寸。核对期间也必须展示原图。
        assertOriginalDisplayed()
        cacheCheck.complete(Unit)
        assertOriginalDisplayed()
        assertEquals(1, loader.requestedUrls.count { it == thumb })
    }

    @Test
    fun progressive_diskHitDoesNotQueueBehindFourSlowNetworkUpgrades() = assertDiskHitBypassesQueue(thumb)

    private fun assertDiskHitBypassesQueue(thumbUrl: String?) {
        repeat(4) { check(requests.hdSlots.tryAcquire()) }
        cache[MemoryCache.Key(full)] = MemoryCache.Value(createSyntheticBitmap(160, 120).asImage())
        moveOriginalToDisk()
        cacheCheck.complete(Unit)
        val loader = show(PostImageQuality.HIGH_PROGRESSIVE, fullWidth = 960, thumbUrl = thumbUrl)
        compose.waitUntil(4_000) { loader.requestCount > 0 }
        assertOriginalDisplayed()
        assertEquals(CachePolicy.DISABLED, loader.requests.single().networkCachePolicy)
    }

    @Test
    fun singleUrl_diskHitBypassesOccupiedNetworkSlots() = assertDiskHitBypassesQueue(null)

    @Test
    fun progressive_diskOriginalBeatsMemoryThumbnailEvenWhileDecodeIsPending() {
        val loader = show(PostImageQuality.HIGH_PROGRESSIVE, fullWidth = 960, thumbUrl = thumb)
        compose.waitUntil(4_000) { full in loader.requestedUrls }
        assertOriginalDisplayed()
        moveOriginalToDisk()
        reenter()
        compose.waitUntil(4_000) { loader.requestCount > 2 }
        compose.onNodeWithText("缩略图", substring = true).assertDoesNotExist()
        cacheCheck.complete(Unit)
        assertOriginalDisplayed()
        assertEquals(listOf(thumb, full, full), loader.requestedUrls)
    }

    @Test
    fun clickToLoad_restoresFromDiskWithoutNetworkAndClearingReturnsToTap() {
        val loader = show(PostImageQuality.CLICK_TO_LOAD, fullWidth = 960)
        awaitTapPrompt()
        compose.onNodeWithText("点击加载图片").performClick()
        assertOriginalDisplayed()
        moveOriginalToDisk()
        reenter()
        compose.waitUntil(4_000) { loader.requestCount > 1 }
        compose.onNodeWithText("点击加载图片").assertDoesNotExist()
        assertEquals(CachePolicy.DISABLED, loader.requests.last().networkCachePolicy)
        cacheCheck.complete(Unit)
        assertOriginalDisplayed()
        cache.clear()
        disk.clear()
        reenter()
        awaitTapPrompt()
        assertEquals(listOf(full, full), loader.requestedUrls)
    }

    @Test
    fun clickToLoad_onlyCachedThumbnailRemains_showsItWithoutFetchingOriginal() {
        cache[MemoryCache.Key(thumb)] = MemoryCache.Value(createSyntheticBitmap(120, 90).asImage())
        val loader = show(PostImageQuality.CLICK_TO_LOAD, fullWidth = 960, thumbUrl = thumb)
        compose.waitUntil(4_000) { compose.onAllNodesWithText("缩略图").fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(image).assertIsDisplayed()
        compose.onNodeWithText("点击加载图片").assertDoesNotExist()
        assertEquals(0, loader.requestCount)
    }

    @Test
    fun clickToLoad_returnFromViewerRestoresNewlyCachedOriginalWithoutReopeningThread() {
        cache[MemoryCache.Key(thumb)] = MemoryCache.Value(createSyntheticBitmap(120, 90).asImage())
        val loader = show(PostImageQuality.CLICK_TO_LOAD, fullWidth = 960, thumbUrl = thumb)
        compose.waitUntil(4_000) { compose.onAllNodesWithText("缩略图").fetchSemanticsNodes().isNotEmpty() }
        compose.runOnIdle { viewerOpen.value = true }
        compose.runOnIdle {
            cache[MemoryCache.Key(full)] = MemoryCache.Value(createSyntheticBitmap(960, 720).asImage())
            viewerOpen.value = false
        }
        assertOriginalDisplayed()
        assertEquals(0, loader.requestCount)
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun realLoader_manualLoadThenDiskReentryAndProgressiveReentry_makeNoExtraGets() {
        MockWebServer().use { server ->
            server.start()
            val url = server.url("/photo.png?aid=7").toString()
            val small = server.url("/thumb.png").toString()
            val png = createPngBytes(96, 72)
            repeat(4) {
                server.enqueue(MockResponse.Builder().addHeader("Content-Type", "image/png")
                    .addHeader("Cache-Control", "public, max-age=600").body(Buffer().write(png)).build())
            }
            val loader = ImageLoaderModule.provideImageLoader(context, OkHttpClient(), InMemorySiteCookieStore())
            try {
                val quality = mutableStateOf(PostImageQuality.CLICK_TO_LOAD)
                setContent(loader, ContentBlock.Image(url, small, 0L)) { quality.value }
                awaitTapPrompt()
                assertEquals(0, server.requestCount)
                compose.onNodeWithText("点击加载图片").performClick()
                fun awaitOriginal() {
                    compose.waitUntil(8_000) {
                        compose.runOnIdle { sources.resolve(imageViewerBoundsKey("p", 0), url)?.memoryCacheKey == MemoryCache.Key(url) }
                    }
                    compose.onNode(image).assertIsDisplayed()
                    compose.onNodeWithText("缩略图", substring = true).assertDoesNotExist()
                }
                awaitOriginal()
                assertEquals(1, server.requestCount)
                assertEquals("/photo.png?aid=7", server.takeRequest().target)
                loader.memoryCache!!.clear()
                reenter()
                awaitOriginal()
                loader.memoryCache!!.clear()
                loader.diskCache!!.remove(small)
                compose.runOnIdle { visible.value = false; quality.value = PostImageQuality.HIGH_PROGRESSIVE }
                reenter()
                awaitOriginal()
                assertEquals(1, server.requestCount)
            } finally {
                loader.shutdown()
            }
        }
    }

    private fun moveOriginalToDisk() {
        check(cache.remove(MemoryCache.Key(full)))
        check(cache[MemoryCache.Key(full)] == null)
        val editor = requireNotNull(disk.openEditor(full))
        editor.data.toFile().writeText("cached")
        editor.commit()
        check(disk.openSnapshot(full)?.use { it.data.toFile().length() } == 6L)
    }

    private fun show(quality: PostImageQuality, fullWidth: Int, thumbUrl: String? = null): OfflineTestImageLoader {
        val delegate = OfflineTestImageLoader { request ->
            val key = MemoryCache.Key(request.data.toString())
            val hit = cache[key]
            if (hit != null) {
                cacheCheck.await()
                SuccessResult(hit.image, request, DataSource.MEMORY_CACHE, memoryCacheKey = key)
            } else if (disk.openSnapshot(key.key)?.use { true } == true) {
                cacheCheck.await()
                SuccessResult(createSyntheticBitmap(fullWidth, fullWidth * 3 / 4).asImage(), request, DataSource.DISK, memoryCacheKey = key)
            } else {
                val width = if (request.data == thumb) 120 else fullWidth
                val decoded = createSyntheticBitmap(width, width * 3 / 4).asImage()
                cache[key] = MemoryCache.Value(decoded)
                SuccessResult(decoded, request, DataSource.NETWORK, memoryCacheKey = key, isSampled = false)
            }
        }
        val loader = object : ImageLoader by delegate {
            override val memoryCache = cache
            override val diskCache = disk
        }
        setContent(loader, ContentBlock.Image(full, thumbUrl, 0L)) { quality }
        return delegate
    }

    private fun setContent(loader: ImageLoader, block: ContentBlock.Image, quality: () -> PostImageQuality) {
        compose.setContent {
            CompositionLocalProvider(
                LocalHiImageLoader provides loader,
                LocalPostImageQuality provides quality(),
                LocalImageViewerSources provides sources,
                LocalImageViewerVisible provides viewerOpen.value,
                LocalThreadImageRequests provides requests,
                LocalFloorImageIndex provides 0,
            ) {
                HiTheme(themeMode = HiThemeMode.LIGHT, seed = HiColorPresets.Brand.toSeed()) {
                    if (visible.value) PostImageBlock(block, "p", rememberLazyListState(), {})
                }
            }
        }
    }

    private fun reenter() {
        compose.runOnIdle { visible.value = false }
        compose.onNode(image).assertDoesNotExist()
        compose.runOnIdle { visible.value = true }
        compose.waitForIdle()
    }

    private fun awaitTapPrompt() {
        compose.waitUntil(4_000) { compose.onAllNodesWithText("点击加载图片").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("点击加载图片").assertIsDisplayed()
    }

    private fun assertOriginalDisplayed() {
        compose.onNode(image).assertIsDisplayed()
        compose.onNodeWithText("点击加载图片", substring = true).assertDoesNotExist()
        compose.onNodeWithText("缩略图", substring = true).assertDoesNotExist()
        compose.runOnIdle {
            assertEquals(MemoryCache.Key(full), sources.resolve(imageViewerBoundsKey("p", 0), full)?.memoryCacheKey)
        }
    }
}
