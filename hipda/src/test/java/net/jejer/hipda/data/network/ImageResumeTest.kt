package net.jejer.hipda.data.network

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import java.io.IOException
import java.net.ProtocolException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttp
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.asResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** 以固定长度的内存响应精确控制中断点，真实网络与磁盘交接由 ForumImageTransferTest 验证。 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class ImageResumeTest {
    private val url = "https://images.example.invalid/full.jpg"
    private val original = ByteArray(128 * 1024) { (it % 251).toByte() }
    private val requests = mutableListOf<Request>()
    private var respond: Response.Builder.() -> Unit = {}
    private lateinit var client: OkHttpClient

    @Before
    fun setup() {
        OkHttp.initialize(ApplicationProvider.getApplicationContext())
        client = OkHttpClient.Builder()
            .addInterceptor(ManualRedirectInterceptor())
            .addInterceptor(ImageTransfers)
            .addInterceptor { chain ->
                val request = chain.request()
                requests += request
                val offset = request.header("Range")?.removePrefix("bytes=")?.removeSuffix("-")?.toInt()
                Response.Builder().request(request).protocol(Protocol.HTTP_1_1).message("test")
                    .code(if (offset == null) 200 else 206)
                    .header("ETag", TAG)
                    .body(original.copyOfRange(offset ?: 0, original.size).toResponseBody(JPEG))
                    .apply {
                        if (offset != null) header("Content-Range", "bytes $offset-${original.lastIndex}/${original.size}")
                    }.apply(respond).build()
            }.build()
    }

    @After
    fun cleanup() = ImageTransfers.clearPartialImages()

    private fun get(cookie: String? = null, change: Response.Builder.() -> Unit = {}): Response {
        respond = change
        val request = Request.Builder().url(url).apply { if (cookie != null) header("Cookie", cookie) }.build()
        return client.newCall(request).execute()
    }

    private fun interrupt(size: Long = CHUNK, cookie: String? = null, change: Response.Builder.() -> Unit = {}) {
        get(cookie, change).use { it.body.source().readByteArray(size) }
    }

    @Test
    fun completeCdnRangeIsNormalizedButPartialOrConflictingHeadersFail() {
        val bytes = ByteArray(4886)
        byteArrayOf(0x89.toByte(), 0x50, 0x4e, 0x47).copyInto(bytes)
        get {
            header("Content-Range", "bytes 0-4885/4886")
            header("Content-Length", "4886")
            body(bytes.toResponseBody("image/jpg".toMediaType()))
        }.use {
            assertNull(it.header("Content-Range"))
            assertArrayEquals(bytes, it.body.bytes())
            assertEquals("image/png", net.jejer.hipda.feature.imageviewer.detectImageMimeType("image/jpg", bytes, bytes.size, url))
        }
        for (range in listOf("bytes 0-4884/4886", "bytes 0-4885/*", "bytes 1-4886/4887")) {
            assertThrows(ProtocolException::class.java) {
                get { header("Content-Range", range).header("Content-Length", "4886").body(bytes.toResponseBody(JPEG)) }.close()
            }
        }
    }

    @Test
    fun twoInterruptionsAdvanceRangeAndProgressWithoutDoubleCountingReplayedBytes() {
        interrupt()
        interrupt(CHUNK * 2)
        get().use { response ->
            assertEquals(listOf(null, "bytes=8192-", "bytes=16384-"), requests.map { it.header("Range") })
            assertEquals("identity", requests.last().header("Accept-Encoding"))
            assertEquals(200, response.code)
            assertNull(response.header("Content-Range"))
            assertEquals(original.size.toString(), response.header("Content-Length"))
            fun progress() = runBlocking { ImageTransfers.observe(url).first() }
            assertEquals(ImageBytes(CHUNK * 2, original.size.toLong()), progress())
            assertArrayEquals(original, response.body.source().readByteArray())
            assertEquals(1f, progress()?.fraction)
        }
        get().close()
        assertNull(requests.last().header("Range"))
    }

    @Test
    fun changedEntityOrIgnoredRangeUsesFullResponseWithoutAnotherGet() {
        interrupt()
        val changed = ByteArray(96 * 1024) { 42 }
        get {
            code(200).removeHeader("Content-Range").header("ETag", "\"new\"").body(changed.toResponseBody(JPEG))
        }.use { assertArrayEquals(changed, it.body.bytes()) }
        assertEquals(2, requests.size)
        assertEquals(TAG, requests.last().header("If-Range"))
    }

    @Test
    fun invalidRangeOrWrongEntityFallsBackOnceWithoutSplicing() {
        val badResponses = listOf<Response.Builder.() -> Unit>(
            { code(416) },
            { code(200) }, // 状态码改为 200 却仍返回分段，不能当完整图片使用。
            { header("Content-Range", "bytes 0-131071/131072") },
            { header("Content-Range", "bytes 8192-131071/200000") },
            { header("ETag", "\"other\"") },
            { header("Content-Encoding", "gzip") },
            { header("Content-Encoding", "gzip").addHeader("Content-Encoding", "identity") },
            { header("Vary", "Origin, *").addHeader("Vary", "Accept-Encoding") },
            { header("Cache-Control", "public").addHeader("Cache-Control", "private") },
            { header("Set-Cookie", "session=changed") },
            { body(byteArrayOf(1, 2).toResponseBody(JPEG)) },
        )
        for (invalid in badResponses) {
            requests.clear()
            interrupt()
            get { if (requests.size == 2) invalid() }.use { assertArrayEquals(original, it.body.bytes()) }
            assertEquals(listOf(null, "bytes=8192-", null), requests.map { it.header("Range") })
            assertNull(requests.last().header("If-Range"))
        }
    }

    @Test
    fun cancellationDuringRangeResponsePreventsTheFallbackGet() {
        interrupt()
        val call = client.newCall(Request.Builder().url(url).build())
        respond = {
            call.cancel()
            code(416)
        }
        assertThrows(IOException::class.java) { call.execute().close() }
        assertEquals(listOf(null, "bytes=8192-"), requests.map { it.header("Range") })
    }

    @Test
    fun rangeErrorsDoNotRetryAuthenticationOrRateLimits() {
        for (status in listOf(401, 403, 429)) {
            requests.clear()
            interrupt()
            get { code(status).removeHeader("Content-Range") }.use { assertEquals(status, it.code) }
            assertEquals(listOf(null, "bytes=8192-"), requests.map { it.header("Range") })
            get().close()
            assertNull(requests.last().header("If-Range"))
        }
    }

    @Test
    fun unsolicitedPartialAndBrokenFallbackAreRejected() {
        assertThrows(ProtocolException::class.java) { get { code(206) }.close() }
        interrupt()
        assertThrows(ProtocolException::class.java) { get { code(206).removeHeader("ETag") }.close() }
        assertEquals(4, requests.size)
    }

    @Test
    fun truncatedImageWithoutAValidatorCannotBeCopiedAsACompleteOriginal() {
        val bytes = Buffer().write(original, 0, CHUNK.toInt())
        get { removeHeader("ETag").body(bytes.asResponseBody(JPEG, original.size.toLong())) }.use { response ->
            assertThrows(ProtocolException::class.java) { response.body.source().readAll(Buffer()) }
        }
    }

    @Test
    fun unsafeOrSmallResponsesDoNotLeaveFragments() {
        val excluded = listOf<Response.Builder.() -> Unit>(
            { header("Cache-Control", "public, PRIVATE") },
            { header("Cache-Control", "no-store") },
            { header("Set-Cookie", "id=test") },
            { header("Vary", "Origin, *").addHeader("Vary", "Accept-Encoding") },
            { header("ETag", "W/$TAG") },
            { removeHeader("ETag") },
            { header("Accept-Ranges", "none") },
            { header("Content-Encoding", "gzip") },
            { body(original.toResponseBody("text/html".toMediaType())) },
            { body(original.copyOf(16384).toResponseBody(JPEG)) },
        )
        for (change in excluded) {
            interrupt(change = change)
            get().close()
            assertNull(requests.last().header("Range"))
        }
    }

    @Test
    fun changesOfSessionAndRedirectTargetNeverReuseAnotherPrefix() {
        interrupt(cookie = "account=one")
        interrupt(cookie = "account=two")
        assertNull(requests.last().header("Range"))
        get(cookie = "account=two") {
            if (requests.last().url.toString() == url) code(302).header("Location", "https://other.invalid/new.jpg")
        }.use { assertArrayEquals(original, it.body.bytes()) }
        assertEquals(TAG, requests[2].header("If-Range"))
        assertNull(requests.last().header("Range"))
        assertNull(requests.last().header("If-Range"))
    }

    @Test
    fun observerUsesTheSameCanonicalUrlAsTheHttpCall() {
        get().use {
            val rawUrl = "https://IMAGES.example.invalid:443/full.jpg"
            assertEquals(ImageBytes(0L, original.size.toLong()), runBlocking { ImageTransfers.observe(rawUrl).first() })
        }
    }

    @Test
    fun clearingDuringRangeValidationRefetchesWithoutRestoringTheOldPrefix() {
        interrupt()
        interrupt { if (requests.size == 2) ImageTransfers.clearPartialImages() }
        get().close()
        assertEquals(listOf(null, "bytes=8192-", null, null), requests.map { it.header("Range") })
    }

    @Test
    fun clearingDuringRedirectPreventsLateFragmentsAtTheTarget() {
        val target = "https://other.invalid/new.jpg"
        interrupt {
            if (requests.size == 1) {
                ImageTransfers.clearPartialImages()
                code(302).header("Location", target)
            }
        }
        respond = {}
        client.newCall(Request.Builder().url(target).build()).execute().close()
        assertEquals(3, requests.size)
        assertNull(requests.last().header("Range"))
    }

    @Test
    fun clearingWhileWaitingForResponseHeadersPreventsLateFragments() {
        interrupt { ImageTransfers.clearPartialImages() }
        get().close()
        assertNull(requests.last().header("Range"))
        interrupt()
        get().close()
        assertEquals("bytes=8192-", requests.last().header("Range"))
    }

    @Test
    fun clearingDuringTransferPreventsLaterReadsFromRestoringFragments() {
        get().use {
            it.body.source().skip(CHUNK)
            ImageTransfers.clearPartialImages()
            it.body.source().skip(CHUNK)
        }
        get().close()
        assertNull(requests.last().header("Range"))
    }

    @Test
    fun fragmentsHonorGlobalBudgetAndExpiry() {
        var time = 0L
        val cache = ImageResumeCache(maxBytes = 2 * CHUNK, now = { time })
        val probe = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val (response, part, prefix) = cache.open(chain)
                if (part != null && prefix == null) {
                    val bytes = Buffer().write(original, 0, CHUNK.toInt())
                    cache.record(part, 0, bytes, CHUNK)
                }
                response
            }
            .addInterceptor(client.interceptors.last())
            .build()
        fun range(id: Int): String? {
            probe.newCall(Request.Builder().url("$url?id=$id").build()).execute().close()
            return requests.last().header("Range")
        }
        assertNull(range(1))
        assertNull(range(2))
        assertEquals("bytes=8192-", range(1))
        assertNull(range(3))
        assertEquals("bytes=8192-", range(1))
        assertNull(range(2))
        time += 5L * 60 * 1_000_000_000
        assertNull(range(1))
        assertNull(range(2))
    }

    private companion object {
        const val CHUNK = 8192L
        const val TAG = "\"v1\""
        val JPEG = "image/jpeg".toMediaType()
    }
}
