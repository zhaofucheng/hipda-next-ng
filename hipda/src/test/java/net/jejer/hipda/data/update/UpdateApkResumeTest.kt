package net.jejer.hipda.data.update

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttp
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class UpdateApkResumeTest {
    private lateinit var directory: File
    private lateinit var server: MockWebServer
    private lateinit var client: OkHttpClient
    private var now = 1_800_000_000_000L
    private val tag = "\"strong\""
    private val content = "abcdefghij"
    private val manifest = UpdateManifest(TEST_NEXT_VC, "1.8.1", TEST_APK_URL, sha256Hex(content.toByteArray()), content.length.toLong(), "")

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        OkHttp.initialize(context)
        directory = updatesDirFor(context).apply { deleteRecursively(); mkdirs() }
        server = MockWebServer().apply { start() }
        client = createForwardingClient(server)
    }

    @After
    fun tearDown() {
        closeClient(client)
        server.close()
        directory.deleteRecursively()
    }

    private fun downloads() = ApkDownloads(directory) { now }

    private fun interrupted(etag: String = tag) = MockResponse.Builder()
        .addHeader("ETag", etag)
        .chunkedBody(content.take(4), 4)
        .build()

    private fun remainder(etag: String = tag, range: String = "bytes 4-9/10", bytes: String = content.drop(4)) = MockResponse.Builder()
        .code(206)
        .addHeader("ETag", etag)
        .addHeader("Content-Range", range)
        .body(bytes)
        .build()

    private suspend fun retainPrefix() {
        server.enqueue(interrupted())
        repeat(2) { server.enqueue(jsonResponse("busy", 503)) }
        val progress = mutableListOf<UpdateState.Downloading>()
        try {
            downloads().download(client, manifest) { progress += it }
            fail("Expected retry budget to be exhausted")
        } catch (e: UpdateHttpException) {
            assertEquals(503, e.code)
        }
        assertEquals(listOf(1, 2), progress.map { it.retry }.filter { it > 0 })
        assertEquals("abcd", directory.listFiles().orEmpty().single { it.name.endsWith(".part") }.readText())
        repeat(3) { server.takeRequest() }
    }

    @Test
    fun reconnect_refreshesSignedRedirect_sendsRangeOnlyToSameFinalResource_andRehashesWholeFile() = runBlocking {
        val url = "https://release-assets.githubusercontent.com/file/app.apk?token="
        server.enqueue(redirectResponse(url + "one"))
        server.enqueue(interrupted())
        server.enqueue(redirectResponse(url + "two"))
        server.enqueue(remainder())
        val progress = mutableListOf<UpdateState.Downloading>()
        val apk = downloads().download(client, manifest) { progress += it }
        assertEquals(content, apk.readText())
        assertEquals(listOf(apk), directory.listFiles().orEmpty().toList())
        assertTrue(progress.any { it.retry == 1 && it.downloadedBytes == 4L })
        assertTrue(progress.last().resumed)
        assertEquals(10L, progress.last().downloadedBytes)
        repeat(3) {
            val request = server.takeRequest()
            assertEquals("identity", request.headers["Accept-Encoding"])
            assertNull(request.headers["If-Range"])
            assertNull(request.headers["Range"])
        }
        val resume = server.takeRequest()
        assertEquals("two", resume.url.queryParameter("token"))
        assertEquals("bytes=4-", resume.headers["Range"])
        assertEquals(tag, resume.headers["If-Range"])
        assertEquals("identity", resume.headers["Accept-Encoding"])
    }

    @Test
    fun changedRedirectTarget_neverReceivesOtherResourcesValidator() = runBlocking {
        server.enqueue(redirectResponse("https://release-assets.githubusercontent.com/old/app.apk"))
        server.enqueue(interrupted())
        server.enqueue(redirectResponse("https://objects.githubusercontent.com/new/app.apk"))
        server.enqueue(MockResponse.Builder().body(content).build())
        val apk = downloads().download(client, manifest) {}
        assertEquals(content, apk.readText())
        repeat(4) {
            val request = server.takeRequest()
            assertNull(request.headers["Range"])
            assertNull(request.headers["If-Range"])
        }
    }

    @Test
    fun interruptedDownload_reopensAcrossRestart_beforeExpiry() = runBlocking {
        retainPrefix()
        now += 24 * 60 * 60_000L - 1
        val next = downloads()
        next.prune()
        next.prune(manifest.copy(notes = "changed release notes"))
        server.enqueue(remainder())
        val file = next.download(client, manifest) {}
        assertEquals(content, file.readText())
        assertEquals("bytes=4-", server.takeRequest().headers["Range"])
        assertEquals(4, server.requestCount)
    }

    @Test
    fun expiryVersionAndHashChanges_removePartAndMetadata() = runBlocking {
        retainPrefix()
        now += 23 * 60 * 60_000L
        repeat(3) { server.enqueue(jsonResponse("busy", 503)) }
        try {
            downloads().download(client, manifest) {}
            fail("Expected another outage")
        } catch (_: UpdateHttpException) {
            repeat(3) { assertEquals("bytes=4-", server.takeRequest().headers["Range"]) }
        }
        // 重试没有写入新字节，断点有效期仍从第一轮中断算起。
        now += 60 * 60_000L
        downloads().prune()
        assertTrue(directory.listFiles().orEmpty().isEmpty())
        retainPrefix()
        downloads().prune(manifest.copy(versionCode = TEST_NEXT_VC_2))
        assertTrue(directory.listFiles().orEmpty().isEmpty())
        retainPrefix()
        downloads().prune(manifest.copy(sha256 = "0".repeat(64)))
        assertTrue(directory.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun serverIgnoresRange_usesFull200Once_andWeakTagNeverEnablesResume() = runBlocking {
        for (etag in listOf(tag, "W/$tag")) {
            server.enqueue(interrupted(etag))
            server.enqueue(MockResponse.Builder().body(content).build())
            val progress = mutableListOf<UpdateState.Downloading>()
            val file = downloads().download(client, manifest) { progress += it }
            assertEquals(content, file.readText())
            assertFalse(progress.last().resumed)
            assertNull(server.takeRequest().headers["Range"])
            assertEquals(if (etag == tag) "bytes=4-" else null, server.takeRequest().headers["Range"])
            file.delete()
        }
    }

    @Test
    fun invalidRangeOrTagAnd416_clearPrefixBeforeBoundedFullRetry() = runBlocking {
        for (invalid in listOf(
            remainder(etag = "\"other\""), remainder(range = "bytes 3-9/10"),
            remainder(range = "bytes 4-9/11"), remainder(bytes = "short"), MockResponse.Builder().code(416).build(),
        )) {
            server.enqueue(interrupted())
            server.enqueue(invalid)
            server.enqueue(MockResponse.Builder().body(content).build())
            val file = downloads().download(client, manifest) {}
            assertEquals(content, file.readText())
            assertNull(server.takeRequest().headers["Range"])
            assertEquals("bytes=4-", server.takeRequest().headers["Range"])
            assertNull(server.takeRequest().headers["Range"])
            file.delete()
        }
    }

    @Test
    fun corruptPrefix_failsWholeFileHashWithoutRetry_orResidualFiles() = runBlocking {
        retainPrefix()
        val file = directory.listFiles().orEmpty().single { it.name.endsWith(".part") }
        file.writeText("zzzz")
        file.setLastModified(now)
        server.enqueue(remainder())
        try {
            downloads().download(client, manifest) {}
            fail("Expected full file verification to reject the modified prefix")
        } catch (_: UpdateVerificationException) {
            assertTrue(directory.listFiles().orEmpty().isEmpty())
            assertEquals(4, server.requestCount)
        }
    }

    @Test
    fun cancelDuringRetry_deletesPrefixAndStopsNetwork() = runBlocking {
        server.enqueue(interrupted())
        val retry = CompletableDeferred<Unit>()
        val task = launch(Dispatchers.IO) {
            downloads().download(client, manifest) { if (it.retry == 1) retry.complete(Unit) }
        }
        withTimeout(5_000) { retry.await() }
        task.cancelAndJoin()
        assertEquals(1, server.requestCount)
        assertTrue(directory.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun unavailableStorage_doesNotRetryOrStartNetwork() = runBlocking {
        val invalid = File(directory, "file").apply { writeText("occupied") }
        try {
            ApkDownloads(invalid) { now }.download(client, manifest) {}
            fail("Expected storage error")
        } catch (e: UpdateStorageException) {
            assertTrue(e.cause is IOException)
            assertEquals(0, server.requestCount)
        }
    }
}
