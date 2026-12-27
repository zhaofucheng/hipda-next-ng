package net.jejer.hipda.feature.imageviewer

import android.app.Application
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import coil3.ImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout
import net.jejer.hipda.data.network.InMemorySiteCookieStore
import net.jejer.hipda.di.ImageLoaderModule
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.GraphicsMode
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.Call
import okhttp3.OkHttpClient
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * E14 验收项 3（收口 R-E2b S4）：`MockWebServer` 节流响应验证 [CoilOriginalImageDownloader]
 * - 已知 `Content-Length` 逐块回调真实确定进度（`0 < p < 1`）并产出完整文件；
 * - 未知 `Content-Length`（chunked）回退不确定态（`progress == null`）；
 * - 中途取消协程立即调用底层 `Call.cancel()` 中止传输并清理临时文件。
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class OriginalImageDownloaderTest {

    private lateinit var server: MockWebServer
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val capturedCall = AtomicReference<Call?>(null)
    private lateinit var loader: ImageLoader
    private lateinit var downloader: OriginalImageDownloader

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            capturedCall.set(chain.call())
            chain.proceed(chain.request())
        }.build()
        loader = ImageLoaderModule.provideImageLoader(app, client, InMemorySiteCookieStore())
        downloader = CoilOriginalImageDownloader(app, loader)
    }

    @After
    fun tearDown() {
        loader.shutdown()
        server.close()
    }

    private fun exercise(block: suspend CoroutineScope.() -> Unit) = runBlocking {
        val task = async(Dispatchers.IO, block = block)
        withTimeout(15_000L) {
            while (!task.isCompleted) {
                shadowOf(Looper.getMainLooper()).idle()
                delay(5)
            }
            task.await()
        }
    }

    @Test
    fun temporaryResponsesAreRemovedByImageCacheCleanup() = exercise {
        val png = createPngBytes(50, 36)
        server.enqueue(MockResponse.Builder().addHeader("Content-Type", "image/png").addHeader("Cache-Control", "private")
            .body(Buffer().write(png)).build())
        val url = server.url("/temporary.png").toString()
        val response = downloader.download(url).toList().last() as OriginalDownloadState.Completed
        val manager = net.jejer.hipda.feature.settings.AndroidSettingsCacheManager(app, loader)
        assertTrue(response.temporary)
        assertTrue(manager.getImageCacheSizeBytes() >= png.size)
        assertTrue(manager.clearImageCache() >= png.size)
        assertTrue(!response.file.exists())
    }

    @Test
    fun originalThenPreviewAndSharingReuseExactBytes() = exercise {
        val png = createPngBytes(160, 120)
        server.enqueue(MockResponse.Builder().addHeader("Content-Type", "image/png").body(Buffer().write(png)).build())
        val url = server.url("/share.png").toString()
        val original = downloader.download(url).toList().last() as OriginalDownloadState.Completed
        assertTrue(loader.execute(ImageRequest.Builder(app).data(url).size(40, 30).build()) is SuccessResult)
        var shared: ByteArray? = null
        val actions = AndroidImageViewerMediaActions(app, downloader, uriProvider = { _, file ->
            shared = file.readBytes()
            android.net.Uri.parse("content://test/shared.png")
        }, diskCacheProvider = { loader.diskCache })
        assertTrue(actions.shareImage(url))
        assertTrue(png.contentEquals(shared))
        assertTrue(original.file.isFile)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun previewInFlightAndRepeatedOriginalUseOneFileAndOneGet() = exercise {
        val png = createPngBytes(160, 120)
        server.enqueue(MockResponse.Builder().addHeader("Content-Type", "image/png")
            .body(Buffer().write(png)).bodyDelay(240, TimeUnit.MILLISECONDS).build())
        val url = server.url("/inflight.png").toString()
        val preview = async { loader.execute(ImageRequest.Builder(app).data(url).size(40, 30).build()) }
        while (server.requestCount == 0) delay(5)
        val original = downloader.download(url).toList().last() as OriginalDownloadState.Completed
        assertTrue(preview.await() is SuccessResult)
        assertTrue(png.contentEquals(original.file.readBytes()))
        assertEquals(png.size.toLong(), original.bytes)
        assertTrue(!original.temporary)
        val again = downloader.download(url).toList().last() as OriginalDownloadState.Completed
        assertEquals(original.file, again.file)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun cancellingOneReaderKeepsConcurrentPreviewAlive() = exercise {
        val png = createPngBytes(160, 120) + ByteArray(102400)
        server.enqueue(MockResponse.Builder().addHeader("Content-Type", "image/png")
            .body(Buffer().write(png)).throttleBody(8192L, 30L, TimeUnit.MILLISECONDS).build())
        val url = server.url("/shared.png").toString()
        val preview = async { loader.execute(ImageRequest.Builder(app).data(url).size(40, 30).build()) }
        while (server.requestCount == 0) delay(5)
        downloader.download(url).takeWhile { it !is OriginalDownloadState.Downloading || it.bytesRead == 0L }.collect {}
        assertTrue(preview.await() is SuccessResult)
        assertEquals(1, server.requestCount)
        assertTrue(capturedCall.get()?.isCanceled() == false)
    }

    @Test
    fun noStoreOriginalOnlyHasTemporaryCopyAndHtmlIsRejected() = exercise {
        val png = createPngBytes(160, 120)
        server.enqueue(MockResponse.Builder().addHeader("Content-Type", "image/png").addHeader("Cache-Control", "no-store")
            .body(Buffer().write(png)).build())
        val url = server.url("/private.png").toString()
        val completed = downloader.download(url).toList().last() as OriginalDownloadState.Completed
        assertTrue(completed.temporary && completed.file.readBytes().contentEquals(png))
        assertNull(loader.diskCache?.openSnapshot(url))
        completed.file.delete()
        server.enqueue(MockResponse.Builder().addHeader("Content-Type", "text/html").body("<html>login</html>").build())
        assertEquals(OriginalDownloadState.Failed, downloader.download(url).toList().last())
    }

    @Test
    fun throttledKnownContentLength_emitsIncrementalDeterminateProgressAndCompletes() = exercise {
        val rawPng = createPngBytes(width = 160, height = 120)
        // 拼装足够大的体量（>= 48 KB）确保在 进度节流下产生多段中间确定进度
        val padding = ByteArray(48 * 1024) { (it % 251).toByte() }
        val payload = rawPng + padding

        server.enqueue(
            MockResponse.Builder()
                .code(200)
                .addHeader("Content-Type", "image/png")
                .body(Buffer().write(payload))
                .throttleBody(bytesPerPeriod = 8192L, period = 50L, unit = TimeUnit.MILLISECONDS)
                .build(),
        )

        val url = server.url("/original.png").toString()
        val states = downloader.download(url).toList()

        val downloading = states.filterIsInstance<OriginalDownloadState.Downloading>()
        val intermediate = downloading.mapNotNull { it.progress }.filter { it > 0f && it < 1f }
        assertTrue("节流响应必须产出至少 2 个真实中间确定进度 (0 < p < 1)，实际: $downloading", intermediate.size >= 2)
        // 进度严格单调不减
        for (i in 1 until intermediate.size) {
            assertTrue("进度必须单调不减: $intermediate", intermediate[i] >= intermediate[i - 1])
        }
        assertTrue(
            "每个 Downloading 状态都应携带真实 Content-Length",
            downloading.all { it.totalBytes == payload.size.toLong() },
        )

        val completed = states.last() as? OriginalDownloadState.Completed
        assertNotNull("最终状态必须为 Completed，实际: ${states.lastOrNull()}", completed)
        assertEquals("image/png", completed!!.mimeType)
        assertEquals(payload.size.toLong(), completed.file.length())
        assertTrue("下载完成后不应残留 临时文件", app.cacheDir.resolve(ORIGINAL_TEMP_DIR).listFiles().isNullOrEmpty())
    }

    @Test
    fun chunkedUnknownContentLength_fallsBackToIndeterminateProgressThenCompletes() = exercise {
        val pngBytes = createPngBytes(width = 64, height = 64)
        server.enqueue(
            MockResponse.Builder()
                .code(200)
                .addHeader("Content-Type", "image/png")
                .chunkedBody(Buffer().write(pngBytes), maxChunkSize = 512)
                .build(),
        )

        val states = downloader.download(server.url("/chunked.png").toString()).toList()
        val downloading = states.filterIsInstance<OriginalDownloadState.Downloading>()
        assertTrue("未知长度必须至少发出一次 Downloading 态", downloading.isNotEmpty())
        downloading.forEach { state ->
            assertNull("未知 Content-Length 应回退 totalBytes == null", state.totalBytes)
            assertNull("未知 Content-Length 应回退不确定进度 progress == null", state.progress)
        }
        val completed = states.last() as? OriginalDownloadState.Completed
        assertNotNull(completed)
        assertEquals(pngBytes.size.toLong(), completed!!.file.length())
    }

    @Test
    fun cancellingFlow_cancelsUnderlyingHttpCallAndCleansUpTempFile() = exercise {
        val largePayload = ByteArray(160 * 1024) { 0x5A }
        server.enqueue(
            MockResponse.Builder()
                .code(200)
                .addHeader("Content-Type", "image/jpeg")
                .body(Buffer().write(largePayload))
                .throttleBody(bytesPerPeriod = 4096L, period = 120L, unit = TimeUnit.MILLISECONDS)
                .build(),
        )

        var sawIntermediateProgress = false
        val job = launch {
            try {
                downloader.download(server.url("/slow_large.jpg").toString())
                    .takeWhile { state ->
                        if (state is OriginalDownloadState.Downloading && (state.progress ?: 0f) > 0f) {
                            sawIntermediateProgress = true
                            false // 收到首个进度块后立即停止收集，触发上游 Flow 取消
                        } else {
                            true
                        }
                    }
                    .collect {}
            } catch (_: CancellationException) {
                // expected
            }
        }
        job.join()

        assertTrue("取消前应已收到真实中间进度块", sawIntermediateProgress)
        val call = capturedCall.get()
        assertNotNull("应已创建底层 HTTP Call", call)
        assertTrue("取消下载后必须立即中止底层 HTTP Call (call.isCanceled())", call!!.isCanceled())
        assertTrue("取消后不得残留 临时文件", app.cacheDir.resolve(ORIGINAL_TEMP_DIR).listFiles().isNullOrEmpty())
    }
}
