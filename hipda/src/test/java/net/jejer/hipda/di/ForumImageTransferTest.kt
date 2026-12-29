package net.jejer.hipda.di

import android.app.Application
import android.graphics.Bitmap
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import coil3.ImageLoader
import coil3.decode.DataSource
import coil3.memory.MemoryCache
import coil3.request.ErrorResult
import coil3.request.ImageRequest
import coil3.request.ImageResult
import coil3.request.SuccessResult
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.random.Random
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import net.jejer.hipda.data.network.AppCookieInterceptor
import net.jejer.hipda.data.network.HttpClientModule
import net.jejer.hipda.data.network.ImageTransfers
import net.jejer.hipda.data.network.InMemorySiteCookieStore
import net.jejer.hipda.data.network.ManualRedirectInterceptor
import net.jejer.hipda.feature.common.hasCachedOriginal
import net.jejer.hipda.feature.settings.AndroidSettingsCacheManager
import net.jejer.hipda.feature.threaddetail.media.ThreadImageRequests
import net.jejer.hipda.feature.threaddetail.media.postImageRequest
import okhttp3.Cache
import okhttp3.Call
import okhttp3.OkHttp
import okhttp3.OkHttpClient
import okhttp3.brotli.BrotliInterceptor
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ForumImageTransferTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val server = MockWebServer()
    private lateinit var loader: ImageLoader
    private lateinit var client: OkHttpClient
    private lateinit var httpCache: Cache
    private lateinit var png: ByteArray
    private val imageETag = "\"photo-v1\""
    private val firstCall = CompletableDeferred<Call>()

    @Before
    fun start() {
        OkHttp.initialize(app)
        server.start()
        httpCache = Cache(File(app.cacheDir, "http-test"), 1_048_576)
        val cookies = InMemorySiteCookieStore()
        client = OkHttpClient.Builder().cache(httpCache).followRedirects(false)
            .addInterceptor { chain ->
                firstCall.complete(chain.call())
                chain.proceed(chain.request())
            }
            .addInterceptor(ManualRedirectInterceptor())
            .addInterceptor(AppCookieInterceptor(cookies))
            .addInterceptor(BrotliInterceptor)
            .addNetworkInterceptor(HttpClientModule.publicMediaCachePolicy).build()
        loader = ImageLoaderModule.provideImageLoader(app, client, cookies)
        png = ByteArrayOutputStream().use { bytes ->
            Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, bytes)
            bytes.toByteArray()
        }
    }

    @After
    fun stop() {
        loader.shutdown()
        ImageTransfers.clearPartialImages()
        httpCache.close()
        server.close()
    }

    private fun respondImage(cache: String = "max-age=5184000") {
        server.enqueue(MockResponse.Builder().addHeader("Content-Type", "image/png")
            .addHeader("Cache-Control", cache).body(Buffer().write(png))
            .bodyDelay(60, TimeUnit.MILLISECONDS).build())
    }

    private fun load(path: String, vararg sizes: Int): List<ImageResult> {
        val url = server.url(path).toString()
        return execute(sizes.map { size ->
            ImageRequest.Builder(app).data(url).size(size, size).memoryCacheKey("$url#$size").build()
        })
    }

    private fun execute(requests: List<ImageRequest>): List<ImageResult> = runWithMainLooper {
        requests.map { request -> async { loader.execute(request) } }.awaitAll()
    }

    private fun <T> runWithMainLooper(block: suspend CoroutineScope.() -> T): T = runBlocking {
        withTimeout(10_000L) {
            val task = async(Dispatchers.IO, block = block)
            while (!task.isCompleted) {
                shadowOf(Looper.getMainLooper()).idle()
                delay(5)
            }
            task.await()
        }
    }

    private fun success(result: ImageResult): SuccessResult {
        if (result is ErrorResult) throw AssertionError("Image request failed", result.throwable)
        return result as SuccessResult
    }

    private fun rangeStart(request: RecordedRequest): Int? =
        Regex("""bytes=(\d+)-""").matchEntire(request.headers["Range"].orEmpty())?.groupValues?.get(1)?.toIntOrNull()

    private fun takeImageGet(url: String, expectedCount: Int): RecordedRequest {
        assertEquals(expectedCount, server.requestCount)
        val request = server.takeRequest()
        assertEquals("GET", request.method)
        assertEquals(url, request.url.toString())
        return request
    }

    private fun serveResumableImage(bytes: ByteArray) {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val response = MockResponse.Builder()
                    .addHeader("Content-Type", "image/png")
                    .addHeader("Cache-Control", "public, max-age=600")
                    .addHeader("Accept-Ranges", "bytes")
                    .addHeader("ETag", imageETag)
                if (server.requestCount == 1) {
                    return response.body(Buffer().write(bytes)).throttleBody(8192L, 30L, TimeUnit.MILLISECONDS).build()
                }
                val start = rangeStart(request) ?: return response.body(Buffer().write(bytes)).build()
                if (start !in bytes.indices) return response.code(416).build()
                return response.code(206)
                    .addHeader("Content-Range", "bytes $start-${bytes.lastIndex}/${bytes.size}")
                    .body(Buffer().write(bytes, start, bytes.size - start))
                    .build()
            }
        }
    }

    private fun largePng() = png + Random(0).nextBytes(512 * 1024 - png.size)

    private fun cancelPartialDownload(url: String): ByteArray {
        val original = largePng()
        serveResumableImage(original)
        runWithMainLooper {
            val download = async { loader.execute(postImageRequest(app, url, 1080)) }
            val progress = ImageTransfers.observe(url).filterNotNull().first { it.read >= 64 * 1024L }
            download.cancelAndJoin()
            assertTrue(download.isCancelled)
            assertTrue(firstCall.await().isCanceled())
            assertEquals(original.size.toLong(), progress.total)
            assertTrue(progress.read < original.size)
            assertFalse(loader.hasCachedOriginal(url))
        }
        val first = takeImageGet(url, expectedCount = 1)
        assertNull(first.headers["Range"])
        assertNull(first.headers["If-Range"])
        return original
    }

    private fun reloadAndCheckDiskCache(url: String, original: ByteArray): RecordedRequest {
        fun loadImage(cacheOnly: Boolean): SuccessResult {
            val request = postImageRequest(app, url, 1080, cacheOnly)
            return success(execute(listOf(request)).single())
        }
        assertEquals(DataSource.NETWORK, loadImage(cacheOnly = false).dataSource)
        val second = takeImageGet(url, expectedCount = 2)
        loader.memoryCache!!.clear()
        checkNotNull(loader.diskCache!!.openSnapshot(url)).use {
            assertArrayEquals(original, it.data.toFile().readBytes())
        }
        assertEquals(DataSource.DISK, loadImage(cacheOnly = true).dataSource)
        assertEquals(2, server.requestCount)
        return second
    }

    @Test
    fun onlyNetworkReadersKeepASharedTransferRunning() {
        val url = server.url("/readers.png").toString()
        val original = largePng()
        serveResumableImage(original)
        runWithMainLooper {
            val first = async { loader.execute(postImageRequest(app, url, 1080)) }
            val progress = ImageTransfers.observe(url).filterNotNull()
            val initial = progress.first { it.read >= 64 * 1024L }
            val call = firstCall.await()

            // 进入取数阶段时已经过消费者登记，返回 null 继续交由 Coil 的网络 Fetcher 处理。
            suspend fun joinReader(cacheOnly: Boolean): Deferred<ImageResult> {
                val started = CompletableDeferred<Unit>()
                val request = postImageRequest(app, url, 640, cacheOnly).newBuilder()
                    .fetcherFactory<Any> { _, _, _ ->
                        started.complete(Unit)
                        null
                    }
                    .build()
                val reader = async { loader.execute(request) }
                started.await()
                return reader
            }
            val second = joinReader(cacheOnly = false)
            first.cancel()
            assertFalse(call.isCanceled())
            val continued = progress.first { it.read > initial.read }
            assertTrue(continued.read < original.size)
            val local = joinReader(cacheOnly = true)
            second.cancelAndJoin()
            assertTrue(call.isCanceled())
            first.join()
            assertTrue(local.await() is ErrorResult)
            assertFalse(loader.hasCachedOriginal(url))
        }
        takeImageGet(url, expectedCount = 1)
        val resumed = reloadAndCheckDiskCache(url, original)
        val start = rangeStart(resumed)
        assertTrue(start != null && start in 64 * 1024 until original.size)
        assertEquals(imageETag, resumed.headers["If-Range"])
    }

    @Test
    fun scrollingKeepsReadingBytesUntilPostExitThenReentryResumesAndCachesTheWholeFile() {
        val url = server.url("/reader.png").toString()
        val original = largePng()
        serveResumableImage(original)
        val lastRead = runWithMainLooper {
            withContext(Dispatchers.Main.immediate) {
                val post = Job(coroutineContext[Job])
                val requests = ThreadImageRequests(CoroutineScope(coroutineContext + post))
                val floor = async {
                    requests.load(url, 640, slots = requests.hdSlots) {
                        success(loader.execute(postImageRequest(app, url, 640)))
                    }
                }
                try {
                    val progress = ImageTransfers.observe(url).filterNotNull()
                    val before = progress.first { it.read >= 64 * 1024 }.read
                    floor.cancelAndJoin()
                    val after = progress.first { it.read >= before + 64 * 1024 }.read
                    assertTrue(after < original.size)
                    assertFalse(firstCall.await().isCanceled())
                    assertEquals(1, server.requestCount)
                    after
                } finally {
                    post.cancelAndJoin()
                }
            }
        }
        runBlocking {
            assertTrue(firstCall.await().isCanceled())
            assertFalse(loader.hasCachedOriginal(url))
        }
        takeImageGet(url, expectedCount = 1)
        val resumed = reloadAndCheckDiskCache(url, original)
        val offset = requireNotNull(rangeStart(resumed))
        assertTrue("Offset $offset, observed $lastRead", offset >= lastRead && offset < original.size)
        assertEquals(imageETag, resumed.headers["If-Range"])
    }

    @Test
    fun cancelledImageResumesWithRangeAndCachesCompleteOriginal() {
        val url = server.url("/resume.png?aid=12").toString()
        val original = cancelPartialDownload(url)
        val localOnly = postImageRequest(app, url, 1080, cacheOnly = true)
        assertTrue(execute(listOf(localOnly)).single() is ErrorResult)
        assertEquals(1, server.requestCount)
        val resumed = reloadAndCheckDiskCache(url, original)
        val start = rangeStart(resumed)
        assertTrue("Range: ${resumed.headers["Range"]}", start != null && start in 64 * 1024 until original.size)
        assertEquals(imageETag, resumed.headers["If-Range"])
    }

    @Test
    fun clearingImageCacheAfterCancellationRestartsDownloadWithoutRange() {
        val url = server.url("/clear.png").toString()
        val original = cancelPartialDownload(url)
        runBlocking { AndroidSettingsCacheManager(app, loader).clearImageCache() }
        val restarted = reloadAndCheckDiskCache(url, original)
        assertNull(restarted.headers["Range"])
        assertNull(restarted.headers["If-Range"])
    }

    @Test
    fun reenterPost_restoresSmallOriginalFromMemoryThenDiskAndNeverDownloadsOnCacheMiss() {
        val url = server.url("/original.jpg?aid=12").toString()
        val request = postImageRequest(app, url, 1080)
        val localOnly = postImageRequest(app, url, 1080, cacheOnly = true)
        fun get(req: ImageRequest) = execute(listOf(req)).single()
        repeat(2) { respondImage() }
        val first = success(get(request))
        assertEquals(DataSource.NETWORK, first.dataSource)
        assertTrue(first.image.width < 1080 && !first.isSampled)
        assertEquals(MemoryCache.Key(url), first.memoryCacheKey)
        assertEquals(DataSource.MEMORY_CACHE, success(get(localOnly)).dataSource)
        loader.memoryCache!!.clear()
        assertTrue(runBlocking { loader.hasCachedOriginal(url) })
        assertEquals(DataSource.DISK, success(get(localOnly)).dataSource)
        loader.memoryCache!!.clear()
        loader.diskCache!!.clear()
        assertFalse(runBlocking { loader.hasCachedOriginal(url) })
        assertTrue(get(localOnly) is ErrorResult)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun concurrentSizesUseOneTransferAndClearingLeavesDiskReusable() {
        val settings = AndroidSettingsCacheManager(app, loader)
        repeat(3) { respondImage() }
        val sources = load("/photo.png", 24, 64).map { success(it).dataSource }
        assertEquals(setOf(DataSource.NETWORK, DataSource.DISK), sources.toSet())
        assertEquals(DataSource.MEMORY_CACHE, success(load("/photo.png", 24).single()).dataSource)
        loader.memoryCache?.clear()
        assertEquals(DataSource.DISK, success(load("/photo.png", 24).single()).dataSource)
        assertEquals(1, server.requestCount)
        runBlocking {
            val size = settings.getImageCacheSizeBytes()
            assertTrue(size >= png.size)
            assertEquals(size, settings.clearImageCache())
            assertEquals(0L, settings.getImageCacheSizeBytes())
        }
        assertEquals(DataSource.NETWORK, success(load("/photo.png", 24).single()).dataSource)
        loader.memoryCache?.clear()
        assertEquals(DataSource.DISK, success(load("/photo.png", 24).single()).dataSource)
        assertEquals(2, server.requestCount)
    }

    @Test
    fun errorsAndHtmlDoNotPoisonSubsequentLoads() {
        for (status in listOf(404, 200)) {
            server.enqueue(MockResponse.Builder().code(status).addHeader("Content-Type", "text/html; charset=utf-8")
                .body("<html>Temporarily unavailable</html>").build())
            respondImage()
            val path = "/$status.jpg"
            assertTrue(load(path, 24).single() is ErrorResult)
            assertEquals(DataSource.NETWORK, success(load(path, 24).single()).dataSource)
        }
        assertEquals(4, server.requestCount)
    }

    @Test
    fun webCleanupEvictsForumHttpCacheAndKeepsItUsable() {
        val settings = AndroidSettingsCacheManager(app, loader, httpCache)
        val request = okhttp3.Request.Builder().url(server.url("/public.png")).build()
        repeat(2) { respondImage("public, max-age=600") }
        fun fetch() = runBlocking(Dispatchers.IO) {
            client.newCall(request).execute().use { it.body.bytes() }
        }
        fetch()
        assertTrue(httpCache.size() > 0)
        runBlocking {
            val clear = async(Dispatchers.IO) { settings.clearWebCache() }
            withTimeout(5_000L) {
                while (!clear.isCompleted) {
                    shadowOf(Looper.getMainLooper()).idle()
                    delay(5)
                }
                assertTrue(clear.await() > 0L)
            }
        }
        assertEquals(0L, httpCache.size())
        fetch()
        assertEquals(2, server.requestCount)
        assertTrue(httpCache.size() > 0)
    }

    @Test
    fun wildcardVaryCannotBeReusedAsACompleteOriginal() {
        server.enqueue(MockResponse.Builder().addHeader("Content-Type", "image/png")
            .addHeader("Vary", "Origin, *").addHeader("Vary", "Accept-Encoding")
            .body(Buffer().write(png)).build())
        val path = "/vary.png"
        success(load(path, 24).single())
        loader.diskCache!!.openSnapshot(server.url(path).toString()).use { assertNull(it) }
    }

    @Test
    fun fullResponseWithCdnRangeAndWrongImageSubtypeDecodesAndCaches() {
        val path = "/275/20304/stodownload?bizid=1023"
        server.enqueue(MockResponse.Builder()
            .addHeader("Content-Type", "image/jpg")
            .addHeader("Content-Range", "bytes 0-${png.lastIndex}/${png.size}")
            .addHeader("Cache-Control", "max-age=2592000")
            .body(Buffer().write(png)).build())
        success(load(path, 96).single())
        loader.memoryCache?.clear()
        success(load(path, 48).single())
        assertEquals(1, server.requestCount)
    }

    @Test
    fun publicImagesUseOnlyCoilDiskAndRestrictedImagesAreNotStored() {
        for ((index, cache) in listOf("public, max-age=600", "private, max-age=300", "no-store").withIndex()) {
            respondImage(cache)
            val path = "/cache$index.png"
            success(load(path, 24).single())
            val snapshot = loader.diskCache!!.openSnapshot(server.url(path).toString())
            snapshot.use { assertEquals(index == 0, it != null) }
        }
        assertEquals(0, httpCache.writeSuccessCount())
    }
}
