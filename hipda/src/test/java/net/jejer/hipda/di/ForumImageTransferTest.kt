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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import net.jejer.hipda.data.network.HttpClientModule
import net.jejer.hipda.data.network.InMemorySiteCookieStore
import net.jejer.hipda.feature.common.hasCachedOriginal
import net.jejer.hipda.feature.settings.AndroidSettingsCacheManager
import net.jejer.hipda.feature.threaddetail.media.postImageRequest
import okhttp3.Cache
import okhttp3.OkHttp
import okhttp3.OkHttpClient
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

    @Before
    fun start() {
        OkHttp.initialize(app)
        server.start()
        httpCache = Cache(File(app.cacheDir, "http-test"), 1_048_576)
        client = OkHttpClient.Builder().cache(httpCache)
            .addNetworkInterceptor(HttpClientModule.publicMediaCachePolicy).build()
        loader = ImageLoaderModule.provideImageLoader(app, client, InMemorySiteCookieStore())
        png = ByteArrayOutputStream().use { bytes ->
            Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, bytes)
            bytes.toByteArray()
        }
    }

    @After
    fun stop() {
        loader.shutdown()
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

    private fun execute(requests: List<ImageRequest>): List<ImageResult> = runBlocking {
        val jobs = requests.map { request -> async(Dispatchers.IO) { loader.execute(request) } }
        withTimeout(10_000L) {
            while (jobs.any { !it.isCompleted }) {
                shadowOf(Looper.getMainLooper()).idle()
                delay(5)
            }
            jobs.map { it.await() }
        }
    }

    private fun success(result: ImageResult): SuccessResult {
        if (result is ErrorResult) throw AssertionError("Image request failed", result.throwable)
        return result as SuccessResult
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
