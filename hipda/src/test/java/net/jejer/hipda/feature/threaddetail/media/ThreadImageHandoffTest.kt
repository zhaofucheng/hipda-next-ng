package net.jejer.hipda.feature.threaddetail.media

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import coil3.asImage
import coil3.decode.DataSource
import coil3.request.Disposable
import coil3.request.ImageResult
import coil3.request.SuccessResult
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class ThreadImageHandoffTest {
    private val url = "https://img.example.invalid/photo.jpg"
    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Test
    fun visibleBeforeMeasurement_keepsPrefetchAndDoesNotRequeueItDuringHandoff() = runTest {
        val requests = ThreadImageRequests(this)
        val pending = Pending()
        requests.updatePrefetch(setOf(url), { pending }, widthPx = 640)
        requests.updatePrefetch(emptySet(), { error("unexpected enqueue") }, 640, visibleUrls = setOf(url))
        val foreground = async { requests.load(url, 640) { error("duplicate execute") } }
        runCurrent()
        requests.updatePrefetch(setOf(url), { error("duplicate enqueue") }, widthPx = 640)
        val result = success(640)
        assertTrue(pending.job.complete(result))
        assertSame(result, foreground.await())
    }

    @Test
    fun widerPane_doesNotWaitForNarrowPrefetchOrUseItAsFinalImage() = runTest {
        val requests = ThreadImageRequests(this)
        val pending = Pending()
        requests.updatePrefetch(setOf(url), { pending }, widthPx = 320)
        val wide = success(960)
        val result = async { requests.load(url, 960) { wide } }
        runCurrent()
        assertTrue(pending.isDisposed)
        assertSame(wide, result.await())
    }

    @Test
    fun duplicateVisibleUrl_explicitCancellationStopsOnlyTheLastUser() = runTest {
        val requests = ThreadImageRequests(this)
        var starts = 0
        var cancellations = 0
        suspend fun load() = requests.load(url, 640, keepOnDetach = { false }) {
            starts++
            try { awaitCancellation() } finally { cancellations++ }
        }
        val first = launch { load() }
        val second = launch { load() }
        runCurrent()
        assertEquals(1, starts)
        first.cancelAndJoin()
        runCurrent()
        assertEquals(0, cancellations)
        second.cancelAndJoin()
        runCurrent()
        assertEquals(1, cancellations)
        val retry = success(640)
        assertSame(retry, requests.load(url, 640) { retry })
    }

    @Test
    fun detachedLoad_holdsItsSlotUntilFinishedAndCanBeRejoinedWithoutQueuing() = runTest {
        val requests = ThreadImageRequests(this)
        val slots = Semaphore(1)
        val gate = CompletableDeferred<SuccessResult>()
        val first = launch { requests.load(url, 640, slots = slots) { gate.await() } }
        runCurrent()
        first.cancelAndJoin()
        assertTrue(requests.isLoading(url, 640))
        assertEquals(0, slots.availablePermits)
        val queued = launch { requests.load("other", 640, slots = slots) { error("stale request") } }
        val again = async { requests.load(url, 640, slots = slots) { error("duplicate") } }
        runCurrent()
        queued.cancelAndJoin()
        val expected = success(640)
        gate.complete(expected)
        assertSame(expected, again.await())
        assertFalse(requests.isLoading(url, 640))
        assertEquals(1, slots.availablePermits)
        assertNull(requests.load(url, 640, joinOnly = true) { error("unauthorized retry") })
    }

    @Test
    fun cacheOnlyLookupDoesNotConsumePrefetchOrBlockAnExplicitDownload() = runTest {
        val requests = ThreadImageRequests(this)
        val pending = Pending()
        requests.updatePrefetch(setOf(url), { pending }, widthPx = 640)
        val lookup = CompletableDeferred<SuccessResult?>()
        val local = async { requests.load(url, 640, cacheOnly = true) { lookup.await() } }
        runCurrent()
        val explicit = async { requests.load(url, 640) { error("Expected prefetch handoff") } }
        runCurrent()
        val downloaded = success(640)
        pending.job.complete(downloaded)
        lookup.complete(null)
        assertNull(local.await())
        assertSame(downloaded, explicit.await())
    }

    @Test
    fun prefetch_skipsReadyFullImageOnlyWhenFullResolutionIsAllowed() = runTest {
        val thumb = "https://img.example.invalid/thumb.jpg"
        val gallery = mapOf("p" to listOf(ThreadGalleryItem(url, "p", 1, "a", thumbnailUrl = thumb)))
        val image = createSyntheticBitmap(800, 600).asImage()
        suspend fun urls(allowFull: Boolean, preferFull: Boolean = allowFull) = prefetchImageUrls(
            listOf("p"), gallery, allowFull = { allowFull }, skipThumbnail = { preferFull && it == url },
        )
        assertTrue(urls(allowFull = true).isEmpty())
        assertTrue(urls(allowFull = false, preferFull = true).isEmpty())
        assertEquals(setOf(thumb), urls(allowFull = false))
        assertTrue(image.coversPostImage(640))
        assertFalse(image.coversPostImage(960))
        assertFalse(createSyntheticBitmap(256, 1024).asImage().coversPostImage(1400))
        assertTrue(createSyntheticBitmap(256, 4096).asImage().coversPostImage(1400))
    }

    private fun success(width: Int) = SuccessResult(
        createSyntheticBitmap(width, width * 3 / 4).asImage(), postImageRequest(context, url, width), DataSource.NETWORK,
    )

    private class Pending : Disposable {
        override val job = CompletableDeferred<ImageResult>()
        override val isDisposed get() = job.isCancelled
        override fun dispose() = job.cancel()
    }
}
