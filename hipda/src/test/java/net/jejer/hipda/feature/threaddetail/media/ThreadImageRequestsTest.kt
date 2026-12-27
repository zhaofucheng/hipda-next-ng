package net.jejer.hipda.feature.threaddetail.media

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import coil3.request.Disposable
import coil3.request.ImageResult
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class ThreadImageRequestsTest {
    @Test
    fun prefetch_filtersByFloorDeduplicatesAndHonorsThumbnailOnlyPolicy() = runTest {
        fun item(index: Int, thumb: String?, pid: String = "next") = ThreadGalleryItem(
            url = "https://img.example.invalid/$index.jpg", floorPostId = pid,
            floorNumber = 2, author = "tester", thumbnailUrl = thumb,
        )
        val thumb = "https://img.example.invalid/preview.jpg"
        val items = listOf(
            item(0, null, "visible"), item(1, thumb), item(2, thumb), item(3, null),
            item(4, "file:///ignored"), item(5, null), item(6, null),
        ).groupBy { it.floorPostId }
        assertEquals(setOf(thumb), prefetchImageUrls(listOf("next"), items, allowFull = { false }))
        assertEquals(
            listOf(thumb, "https://img.example.invalid/3.jpg", "https://img.example.invalid/4.jpg", "https://img.example.invalid/5.jpg"),
            prefetchImageUrls(listOf("next"), items, allowFull = { true }).toList(),
        )
    }

    @Test
    fun scrolling_keepsInFlightOriginalAndWarmsOnlyNewThumbnailsOutsideVisibleRows() = runTest {
        val requests = ThreadImageRequests()
        val active = "https://img.example.invalid/active"
        val next = "https://img.example.invalid/next"
        val thumb = "https://img.example.invalid/thumb"
        val visible = "https://img.example.invalid/visible"
        val pending = Pending()
        requests.updatePrefetch(setOf(active), { pending })
        val items = listOf(active, next, thumb, visible).map { url ->
            ThreadGalleryItem(url, "p", 2, "author", thumbnailUrl = url.takeIf { it == thumb || it == visible })
        }
        val urls = prefetchImageUrls(listOf("p"), mapOf("p" to items), allowFull = requests::isPrefetching)
        val launched = mutableListOf<String>()
        requests.updatePrefetch(urls, { launched += it; Pending() }, visibleUrls = setOf(visible))
        assertEquals(listOf(thumb), launched)
        assertFalse(pending.isDisposed)
        requests.cancelPrefetch()
    }

    @Test
    fun prefetch_windowChangePageExitAndForegroundCancellationHaveOneOwner() = runTest {
        val requests = ThreadImageRequests()
        val jobs = mutableMapOf<String, Pending>()
        fun enqueue(url: String): Pending = Pending().also { check(jobs.put(url, it) == null) }
        requests.updatePrefetch(setOf("a", "b"), ::enqueue)
        requests.updatePrefetch(setOf("b", "c"), ::enqueue)
        assertTrue(jobs.getValue("a").isDisposed)
        val foreground = launch(start = CoroutineStart.UNDISPATCHED) { requests.takePrefetch("b") }
        requests.cancelPrefetch()
        assertTrue(jobs.getValue("c").isDisposed)
        assertFalse(jobs.getValue("b").isDisposed)
        foreground.cancelAndJoin()
        assertTrue(jobs.getValue("b").isDisposed)
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test
    fun ratioCache_persistsBoundedValuesAndPrefersFreshMeasurementsOverColdStartSnapshot() = runTest {
        val prefs = ApplicationProvider.getApplicationContext<Context>().getSharedPreferences("test_ratios", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        val url = "https://img.example.invalid/example.jpg?token=private"
        val cache = ImageAspectRatioCache(maxEntries = 2)
        val writer = launch { cache.persist(prefs) }
        cache.put(url, 400, 800)
        advanceUntilIdle()
        writer.cancelAndJoin()
        assertEquals(1, prefs.all.size)
        assertFalse(prefs.all.keys.single().contains("private"))
        val restored = ImageAspectRatioCache(maxEntries = 2)
        restored.restore(prefs.all)
        assertEquals(0.5f, restored.resolveInitialAspectRatio(url), 0.001f)
        restored.put(url, 900, 600)
        restored.restore(prefs.all)
        assertEquals(1.5f, restored.resolveInitialAspectRatio(url), 0.001f)
    }

    private class Pending : Disposable {
        override val job = CompletableDeferred<ImageResult>()
        override val isDisposed get() = job.isCancelled
        override fun dispose() { job.cancel() }
    }
}
