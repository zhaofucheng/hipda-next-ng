package net.jejer.hipda.feature.threaddetail.media

import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import coil3.ImageLoader
import coil3.asImage
import coil3.decode.DataSource
import coil3.memory.MemoryCache
import coil3.request.ErrorResult
import coil3.request.SuccessResult
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import net.jejer.hipda.data.network.ImageTransfers
import net.jejer.hipda.data.settings.PostImageQuality
import net.jejer.hipda.data.threaddetail.ThreadDetailFloorItem
import net.jejer.hipda.feature.common.LocalHiImageLoader
import net.jejer.hipda.feature.imageviewer.FakeAnimatableDrawable
import net.jejer.hipda.feature.imageviewer.LocalImageViewerVisible
import net.jejer.hipda.parser.threaddetail.ContentBlock
import net.jejer.hipda.parser.threaddetail.PostFloor
import net.jejer.hipda.ui.designsystem.HiColorPresets
import net.jejer.hipda.ui.designsystem.HiTheme
import net.jejer.hipda.ui.designsystem.HiThemeMode
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttp
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.asResponseBody
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34], qualifiers = "w411dp-h840dp-xhdpi")
class PostImageViewportTest {
    @get:Rule val compose = createComposeRule()
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private lateinit var saved: SavedTestNetworkState
    private lateinit var list: LazyListState
    private val viewer = mutableStateOf(false)
    private val eInk = mutableStateOf(false)
    private val mounted = mutableStateOf(true)
    private val floorMounted = mutableStateOf(true)
    private val tid = mutableStateOf("t")
    private val images = List(7) { i ->
        ContentBlock.Image("https://img.example.invalid/full$i", "https://img.example.invalid/thumb$i", 0L)
    }

    @Before
    fun setUp() {
        saved = captureTestNetworkState(context)
        setMetered(false)
        ImageAspectRatioCache.Default.clear()
    }

    @After
    fun tearDown() {
        restoreTestNetworkState(context, saved)
        ImageAspectRatioCache.Default.clear()
    }

    private fun setMetered(value: Boolean) = configureTestNetworkState(
        context, value, ConnectivityManager.RESTRICT_BACKGROUND_STATUS_DISABLED,
    )

    // 所有 4:3 图片同属一个 LazyColumn item，默认视口恰好容纳一张。
    private fun show(
        loader: ImageLoader,
        quality: PostImageQuality = PostImageQuality.HIGH_PROGRESSIVE,
        blocks: List<ContentBlock.Image> = images,
        width: Dp = 320.dp,
    ) {
        val floor = PostFloor(
            postId = "p", floor = 1, page = 1, uid = "1", author = "a", avatarUrl = null,
            timePost = "", isWarned = false, postStatus = null, signature = null, poll = null, blocks = blocks,
        )
        val floors = listOf(ThreadDetailFloorItem(floor, isAuthorBlocked = false))
        val gallery = extractThreadGalleryItems(floors)
        compose.setContent {
            CompositionLocalProvider(
                LocalHiImageLoader provides loader,
                LocalPostImageQuality provides quality,
                LocalImageViewerVisible provides viewer.value,
            ) {
                if (!mounted.value) return@CompositionLocalProvider
                list = rememberLazyListState()
                val requests = rememberThreadImageRequests(tid.value, list, floors, gallery)
                CompositionLocalProvider(LocalThreadImageRequests provides requests) {
                    HiTheme(themeMode = HiThemeMode.LIGHT, seed = HiColorPresets.Brand.toSeed(), eInkMode = eInk.value) {
                        LazyColumn(state = list, modifier = Modifier.size(width, 240.dp)) {
                            item(key = "floor:p") {
                                if (floorMounted.value) Column { blocks.forEach { PostImageBlock(it, "p", list, {}) } }
                            }
                        }
                    }
                }
            }
        }
        settle()
    }

    private fun closeViewerAfterOpening() {
        compose.runOnIdle { viewer.value = true }
        compose.runOnIdle { viewer.value = false }
        settle()
    }

    private fun scrollToImage(index: Int) {
        compose.runOnIdle { list.requestScrollToItem(0, index * list.layoutInfo.viewportSize.height) }
        settle()
    }

    private fun settle() {
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(300)
        compose.waitForIdle()
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun loadingHintIsActuallyPaintedAndStaysInViewOnATallImage() {
        val image = images.first().copy(thumbUrl = null)
        ImageAspectRatioCache.Default.put(image.fullUrl, 320, 1280)
        show(OfflineTestImageLoader { awaitCancellation() }, blocks = listOf(image))
        // 仅检查语义树无法发现占位层遮住进度文字的问题。
        val hint = compose.onNodeWithText("加载中").assertIsDisplayed()
        val pixels = hint.captureToImage().toPixelMap()
        assertTrue((0 until pixels.height).any { y -> (0 until pixels.width).any { x -> pixels[x, y].red < 0.6f } })
        scrollToImage(4)
        hint.assertIsDisplayed()
    }

    @Test
    fun tallImage_tapAndRetryHintsStayReachableAtEitherEnd() {
        val image = images.first().copy(thumbUrl = null)
        ImageAspectRatioCache.Default.put(image.fullUrl, 320, 1280)
        val loader = OfflineTestImageLoader.failure()
        show(loader, PostImageQuality.CLICK_TO_LOAD, listOf(image))
        compose.onNodeWithText("点击加载图片", useUnmergedTree = true).assertIsDisplayed().performClick()
        settle()
        compose.onNodeWithText("重试").assertIsDisplayed()
        scrollToImage(4)
        compose.onNodeWithText("重试").assertIsDisplayed().performClick()
        settle()
        assertEquals(2, loader.requestCount)
    }

    @Test
    fun visibleHintUsesActualBytesAndDoesNotCarryProgressToNextImage() {
        val pair = images.take(2).map { it.copy(thumbUrl = null) }
        OkHttp.initialize(context)
        val client = OkHttpClient.Builder().addInterceptor(ImageTransfers).addInterceptor { chain ->
            val request = chain.request()
            val resumed = request.header("Range") != null
            val length = when {
                resumed -> 65536L
                request.url.toString() == pair.first().fullUrl -> 131072L
                else -> -1L
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).message("test")
                .code(if (resumed) 206 else 200).header("ETag", "\"photo\"")
                .apply { if (resumed) header("Content-Range", "bytes 65536-131071/131072") }
                .body(Buffer().write(ByteArray(if (length < 0) 16384 else length.toInt()))
                    .asResponseBody("image/jpeg".toMediaType(), length)).build()
        }.build()
        fun open(index: Int) = client.newCall(Request.Builder().url(pair[index].fullUrl).build()).execute()
        // 首次中断后使用续传起点作为确定的 50%，不依赖网络进度合并时钟。
        open(0).use { it.body.source().readByteArray(65536) }
        open(0).use { known ->
            show(OfflineTestImageLoader { awaitCancellation() }, blocks = pair)
            compose.onNodeWithText("50%").assertIsDisplayed()
            compose.runOnIdle { eInk.value = true }
            compose.onNodeWithText("50%").assertIsDisplayed()
            compose.runOnIdle { eInk.value = false }
            compose.onNodeWithText("50%").assertIsDisplayed()
            scrollToImage(1)
            compose.onNodeWithText("50%").assertDoesNotExist()
            compose.onNodeWithText("加载中").assertIsDisplayed()
            open(1).use { unknown ->
                unknown.body.source().readByteArray()
                settle()
                compose.onNodeWithText("已下载 16 KB").assertIsDisplayed()
                compose.runOnIdle { eInk.value = true }
                compose.onNodeWithText("已下载 16 KB").assertDoesNotExist()
                compose.onNodeWithText("加载中").assertIsDisplayed()
            }
            known.body.source().readByteArray()
        }
    }

    @Test
    fun eInkSlowThumbnailHasTextBeforeHeadersArrive() {
        eInk.value = true
        show(OfflineTestImageLoader { awaitCancellation() }, PostImageQuality.THUMB_ONLY, images.take(1))
        compose.onNodeWithText("缩略图 · 加载中").assertIsDisplayed()
    }

    @Test
    fun inlineGif_followsEInkWithoutRestartingRequest() {
        val drawable = FakeAnimatableDrawable()
        val loader = OfflineTestImageLoader { request ->
            SuccessResult(drawable.asImage(), request, DataSource.NETWORK)
        }
        eInk.value = true
        show(loader, blocks = listOf(images.first().copy(thumbUrl = null)))
        assertFalse(drawable.isRunning)
        compose.runOnIdle { eInk.value = false }
        settle()
        assertTrue(drawable.isRunning)
        compose.runOnIdle { eInk.value = true }
        settle()
        assertFalse(drawable.isRunning)
        assertEquals(1, loader.requestCount)
    }

    @Test
    fun openingSameImageKeepsTheInFlightUpgradeForCoilToShare() {
        val gate = CompletableDeferred<Unit>()
        val full = images.first().fullUrl
        val loader = OfflineTestImageLoader { request ->
            if (request.data == full) gate.await()
            SuccessResult(createSyntheticBitmap(800, 600).asImage(), request, DataSource.NETWORK)
        }
        show(loader, blocks = images.take(1))
        compose.waitUntil(4000) { full in loader.requestedUrls }
        compose.runOnIdle { viewer.value = true }
        settle()
        assertEquals(0, loader.cancelledCount.get())
        gate.complete(Unit)
        settle()
        compose.runOnIdle { viewer.value = false }
        settle()
        assertEquals(1, loader.requestedUrls.count { it == full })
        compose.onNodeWithText("缩略图", substring = true).assertDoesNotExist()
    }

    @Test
    fun thumbnailSettingLabelsTheRealThumbnailAndLeavesFullUrlUntouched() {
        val loader = OfflineTestImageLoader { request ->
            SuccessResult(createSyntheticBitmap(320, 240).asImage(), request, DataSource.NETWORK)
        }
        show(loader, PostImageQuality.THUMB_ONLY, blocks = images.take(1))
        compose.onNodeWithText("缩略图").assertIsDisplayed()
        assertEquals(listOf(images.first().thumbUrl), loader.requestedUrls)
    }

    @Test
    fun originalSizesFollowDuplicateUrlsByFloorAndSingleFallback() {
        val url = images.first().fullUrl
        val gallery = listOf(ThreadGalleryItem(url, "a", 1, "A", fileSizeBytes = 222),
            ThreadGalleryItem(url, "b", 2, "B", fileSizeBytes = 444))
        val args = buildGalleryLaunchArgs(url, "b", gallery, null, 0)
        assertEquals(1, args.initialIndex)
        assertEquals(listOf(222L, 444L), args.pageMeta.map { it.fileSizeBytes })
        val fallback = buildGalleryLaunchArgs(url, "a", emptyList(), null, clickedFileSizeBytes = 123)
        assertEquals(123L, fallback.pageMeta.single().fileSizeBytes)
    }

    @Test
    fun stalledThumbnailDoesNotBlockVisibleHdOnUnmeteredNetwork() {
        val loader = OfflineTestImageLoader { request ->
            if (request.data == images.first().thumbUrl) awaitCancellation()
            SuccessResult(createSyntheticBitmap(800, 600).asImage(), request, DataSource.NETWORK)
        }
        show(loader, blocks = images.take(1))
        compose.waitUntil(4000) { images[0].fullUrl in loader.requestedUrls }
        settle()
        assertEquals(1, loader.cancelledCount.get())
        compose.onNodeWithText("缩略图").assertDoesNotExist()
        assertFirstImageDisplayed()
    }

    @Test
    fun thumbnailBadgeRetriesOnlyHdAndClearsAfterSuccess() {
        var attempts = 0
        val loader = OfflineTestImageLoader { request ->
            if (request.data == images[0].fullUrl && attempts++ == 0) ErrorResult(null, request, IllegalStateException("offline"))
            else SuccessResult(createSyntheticBitmap(800, 600).asImage(), request, DataSource.NETWORK)
        }
        show(loader, blocks = images.take(1))
        compose.waitUntil(4000) { attempts == 1 }
        settle()
        compose.onNodeWithText("缩略图 · 重试").assertIsDisplayed().performClick()
        // 真实 IO 调度器完成本地缓存检查后才会重试，不能只推进 Compose 时钟。
        compose.waitUntil(4000) { loader.requestedUrls.count { it == images[0].fullUrl } >= 2 }
        settle()
        assertEquals(2, attempts)
        assertEquals(1, loader.requestedUrls.count { it == images[0].thumbUrl })
        compose.onNodeWithText("缩略图", substring = true).assertDoesNotExist()
    }

    @Test
    fun drag_keepsVisibleUpgradesAndDefersQueuedAndNewlyVisibleImagesUntilIdle() {
        val gate = CompletableDeferred<Unit>()
        val blocks = images.take(6)
        val fullUrls = blocks.map { it.fullUrl }
        val loader = OfflineTestImageLoader { request ->
            if (request.data.toString() in fullUrls) gate.await()
            SuccessResult(createSyntheticBitmap(160, 120).asImage(), request, DataSource.NETWORK)
        }
        fun upgrades() = loader.requestedUrls.filter { it in fullUrls }

        // 恰好显示五张图：四张正在升级，一张等待名额，第六张仍在邻屏。
        show(loader, blocks = blocks, width = 64.dp)
        val started = upgrades()
        assertEquals(4, started.size)
        assertTrue(fullUrls.last() !in started)
        assertTrue(loader.requestedUrls.containsAll(blocks.mapNotNull { it.thumbUrl }))

        val column = compose.onNode(hasScrollAction())
        column.performTouchInput {
            down(center)
            repeat(2) { moveBy(Offset(0f, -centerY / 8)) }
        }
        settle()
        compose.runOnIdle {
            assertTrue(list.isScrollInProgress)
            assertTrue(list.firstVisibleItemScrollOffset in 1 until list.layoutInfo.viewportSize.height / 5)
        }
        assertEquals(0, loader.cancelledCount.get())
        gate.complete(Unit)
        settle()
        // 按住不松手，名额已释放，但排队和刚进入视口的两张仍只显示缩略图。
        assertEquals(started, upgrades())
        compose.onAllNodesWithText("缩略图", substring = true).assertCountEquals(2)

        column.performTouchInput {
            advanceEventTime(200L)
            moveBy(Offset.Zero)
            up()
        }
        settle()
        assertEquals(fullUrls.sorted(), upgrades().sorted())
        assertEquals(0, loader.cancelledCount.get())
        compose.onNodeWithText("缩略图", substring = true).assertDoesNotExist()
    }

    @Test
    fun upgrade_keepsRunningBeyondOneScreenAndDoesNotRestartOnReturn() {
        val gate = CompletableDeferred<Unit>()
        val loader = OfflineTestImageLoader { request ->
            when (request.data) {
                images[0].fullUrl -> gate.await()
                images[1].fullUrl -> awaitCancellation()
            }
            SuccessResult(createSyntheticBitmap(800, 600).asImage(), request, DataSource.NETWORK)
        }
        show(loader)
        scrollToImage(1)
        assertEquals(0, loader.cancelledCount.get())
        assertEquals(listOf(images[0].fullUrl, images[1].fullUrl), loader.requestedUrls.filter { "/full" in it })
        gate.complete(Unit)
        settle()

        scrollToImage(2)
        assertEquals(0, loader.cancelledCount.get())
        scrollToImage(3)
        assertEquals(0, loader.cancelledCount.get())
        scrollToImage(2)
        assertEquals(1, loader.requestedUrls.count { it == images[1].fullUrl })
        scrollToImage(1)
        assertEquals(1, loader.requestedUrls.count { it == images[1].fullUrl })
        scrollToImage(0)
        assertEquals(1, loader.requestedUrls.count { it == images[0].fullUrl })
    }

    @Test
    fun longFloor_loadsOnlyNearbyThumbsAndKeepsStartedOriginal() {
        val loader = OfflineTestImageLoader { request ->
            if (request.data == images.first().fullUrl) awaitCancellation()
            SuccessResult(createSyntheticBitmap(800, 600).asImage(), request, DataSource.NETWORK)
        }
        show(loader)
        val expected = listOfNotNull(images[0].thumbUrl, images[1].thumbUrl, images[0].fullUrl)
        assertEquals(expected.sorted(), loader.requestedUrls.sorted())
        scrollToImage(5)
        assertEquals(0, loader.cancelledCount.get())
        assertEquals(listOf(images[0].fullUrl, images[5].fullUrl), loader.requestedUrls.filter { "/full" in it })
        scrollToImage(0)
        assertEquals(1, loader.requestedUrls.count { it == images[0].fullUrl })
        assertEquals(1, loader.requestedUrls.count { it == images[0].thumbUrl })
    }

    @Test
    fun singleUrl_startsInViewAndFinishesEvenFarAway() {
        val loader = OfflineTestImageLoader { request ->
            if (request.data == images[0].fullUrl) awaitCancellation()
            SuccessResult(createSyntheticBitmap(800, 600).asImage(), request, DataSource.NETWORK)
        }
        show(loader, blocks = images.map { it.copy(thumbUrl = null) })
        assertEquals(listOf(images[0].fullUrl), loader.requestedUrls)
        scrollToImage(1)
        assertEquals(0, loader.cancelledCount.get())
        scrollToImage(3)
        assertEquals(0, loader.cancelledCount.get())
        scrollToImage(1)
        assertEquals(1, loader.requestedUrls.count { it == images[0].fullUrl })
        scrollToImage(0)
        assertEquals(1, loader.requestedUrls.count { it == images[0].fullUrl })
    }

    @Test
    fun disposedFloor_rejoinsUpgradeAndSwitchingThreadsCancelsTheOldDownload() {
        val loader = OfflineTestImageLoader { request ->
            if (request.data == images.first().fullUrl) awaitCancellation()
            SuccessResult(createSyntheticBitmap(800, 600).asImage(), request, DataSource.NETWORK)
        }
        show(loader, blocks = images.take(1))
        compose.runOnIdle { floorMounted.value = false }
        settle()
        assertEquals(0, loader.cancelledCount.get())
        compose.runOnIdle { floorMounted.value = true }
        settle()
        assertEquals(listOf(images[0].thumbUrl, images[0].fullUrl), loader.requestedUrls)
        compose.runOnIdle { tid.value = "other" }
        settle()
        assertEquals(1, loader.cancelledCount.get())
        assertEquals(2, loader.requestedUrls.count { it == images[0].fullUrl })
        compose.runOnIdle { mounted.value = false }
        settle()
        assertEquals(2, loader.cancelledCount.get())
    }

    @Test
    fun manualLoad_rejoinsAfterRecyclingAndCanStillBeCancelled() {
        val loader = OfflineTestImageLoader { awaitCancellation() }
        show(loader, PostImageQuality.CLICK_TO_LOAD, blocks = images.take(1))
        compose.onNodeWithText("点击加载图片").performClick()
        settle()
        compose.runOnIdle { floorMounted.value = false }
        settle()
        assertEquals(0, loader.cancelledCount.get())
        compose.runOnIdle { floorMounted.value = true }
        settle()
        compose.onNodeWithContentDescription("正在加载图片，点击取消").performClick()
        settle()
        compose.onNodeWithText("点击加载图片").assertIsDisplayed()
        assertEquals(listOf(images[0].fullUrl), loader.requestedUrls)
        assertEquals(1, loader.cancelledCount.get())
    }

    @Test
    fun failedUpgrade_keepsThumbnailWithoutRetryingOnReentry() {
        val loader = OfflineTestImageLoader { request ->
            if (request.data == images[0].fullUrl) ErrorResult(null, request, IllegalStateException("offline"))
            else SuccessResult(createSyntheticBitmap(800, 600).asImage(), request, DataSource.NETWORK)
        }
        show(loader)
        closeViewerAfterOpening()
        assertEquals(1, loader.requestedUrls.count { it == images[0].fullUrl })
        assertFirstImageDisplayed()
    }

    @Test
    fun meteredBeforeUpgrade_doesNotRearmAfterViewerCloses() {
        val gate = CompletableDeferred<Unit>()
        val loader = OfflineTestImageLoader { request ->
            gate.await()
            SuccessResult(createSyntheticBitmap(800, 600).asImage(), request, DataSource.NETWORK)
        }
        show(loader, PostImageQuality.WIFI_ONLY_HIGH)
        setMetered(true)
        gate.complete(Unit)
        compose.waitForIdle()
        assertFirstImageDisplayed()
        settle()
        setMetered(false)
        closeViewerAfterOpening()
        assertEquals(0, loader.requestedUrls.count { it == images[0].fullUrl })
    }

    @Test
    fun thumbnailFailsAfterSwitchToMetered_doesNotBypassWifiOnly() {
        val gate = CompletableDeferred<Unit>()
        val loader = OfflineTestImageLoader { request ->
            gate.await()
            ErrorResult(null, request, IllegalStateException("thumbnail unavailable"))
        }
        show(loader, PostImageQuality.WIFI_ONLY_HIGH, images.take(1))
        setMetered(true)
        gate.complete(Unit)
        settle()
        assertEquals(listOf(images[0].thumbUrl), loader.requestedUrls)
        compose.onNodeWithText("点击加载图片").assertIsDisplayed()
    }

    @Test
    fun cachedOriginal_skipsReadySizeButUpgradesSmallerOneOnlyWhenVisible() {
        val delegate = OfflineTestImageLoader.success(width = 800, height = 600)
        val loader = object : ImageLoader by delegate {
            override val memoryCache = MemoryCache.Builder().maxSizeBytes(4_000_000L).build()
        }
        loader.memoryCache[MemoryCache.Key(images[0].fullUrl)] = MemoryCache.Value(createSyntheticBitmap(800, 600).asImage())
        loader.memoryCache[MemoryCache.Key(images[1].fullUrl)] = MemoryCache.Value(createSyntheticBitmap(320, 240).asImage())
        show(loader)
        assertFirstImageDisplayed()
        assertEquals(emptyList<String>(), delegate.requestedUrls)
        scrollToImage(1)
        assertEquals(1, delegate.requestedUrls.count { it == images[1].fullUrl })
        assertEquals(0, delegate.requestedUrls.count { it == images[1].thumbUrl })
    }

    @Test
    fun previewKey_drawsWhileThumbnailIsPendingAndNeverReplacesOriginal() {
        val gate = CompletableDeferred<Unit>()
        val delegate = OfflineTestImageLoader { request ->
            gate.await()
            SuccessResult(createSyntheticBitmap(800, 600).asImage(), request, DataSource.NETWORK)
        }
        val loader = object : ImageLoader by delegate {
            override val memoryCache = MemoryCache.Builder().maxSizeBytes(1_000_000L).build()
        }
        loader.memoryCache[MemoryCache.Key("preview_thumb:${images[0].thumbUrl}")] =
            MemoryCache.Value(createSyntheticBitmap(240, 180).asImage())
        show(loader)
        assertFirstImageDisplayed()
        gate.complete(Unit)
        compose.waitForIdle()
        assertEquals(1, delegate.requestedUrls.count { it == images[0].fullUrl })
    }

    private fun assertFirstImageDisplayed() {
        compose.onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Image))[0].assertIsDisplayed()
    }
}
