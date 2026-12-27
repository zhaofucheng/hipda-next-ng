package net.jejer.hipda.feature.forum

import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import coil3.ImageLoader
import coil3.asImage
import coil3.memory.MemoryCache
import coil3.request.ErrorResult
import net.jejer.hipda.data.settings.PostImageQuality
import net.jejer.hipda.data.threaddetail.DigestThumbImage
import net.jejer.hipda.feature.common.LocalHiImageLoader
import net.jejer.hipda.feature.common.previewThumbMemoryKey
import net.jejer.hipda.feature.threaddetail.media.LocalPostImageQuality
import net.jejer.hipda.feature.threaddetail.media.OfflineTestImageLoader
import net.jejer.hipda.feature.threaddetail.media.captureTestNetworkState
import net.jejer.hipda.feature.threaddetail.media.configureTestNetworkState
import net.jejer.hipda.feature.threaddetail.media.createSyntheticBitmap
import net.jejer.hipda.feature.threaddetail.media.restoreTestNetworkState
import net.jejer.hipda.ui.designsystem.HiColorPresets
import net.jejer.hipda.ui.designsystem.HiTheme
import net.jejer.hipda.ui.designsystem.HiThemeMode
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class ThreadPreviewThumbTest {
    @get:Rule val compose = createComposeRule()
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val saved = captureTestNetworkState(context)
    private val thumb = "https://img.example.invalid/thumb.jpg"
    private val full = "https://img.example.invalid/full.jpg"
    private val image = DigestThumbImage(thumb, full, full)

    @Before
    fun setUp() {
        configureTestNetworkState(context, false, ConnectivityManager.RESTRICT_BACKGROUND_STATUS_DISABLED)
    }

    @After
    fun tearDown() = restoreTestNetworkState(context, saved)

    @Test
    fun readerThumbnailInMemoryDisplaysWithoutAnotherRequest() {
        val cache = MemoryCache.Builder().maxSizeBytes(1_000_000).build()
        cache[MemoryCache.Key(thumb)] = MemoryCache.Value(createSyntheticBitmap().asImage())
        val requests = OfflineTestImageLoader.failure()
        val loader = object : ImageLoader by requests {
            override val memoryCache = cache
        }
        show(loader, PostImageQuality.THUMB_ONLY)
        compose.onNodeWithContentDescription("preview").assertIsDisplayed()
        assertEquals(emptyList<String>(), requests.requestedUrls)
    }

    @Test
    fun wifiOnlyDoesNotFallBackToOriginalAfterSwitchToMetered() {
        val loader = failAfterNetworkChange(ConnectivityManager.RESTRICT_BACKGROUND_STATUS_DISABLED)
        show(loader, PostImageQuality.WIFI_ONLY_HIGH)
        assertEquals(listOf(thumb), loader.requestedUrls)
    }

    @Test
    fun dataSaverPreventsOriginalFallbackAfterNetworkChange() {
        val loader = failAfterNetworkChange(ConnectivityManager.RESTRICT_BACKGROUND_STATUS_ENABLED)
        show(loader, PostImageQuality.HIGH_PROGRESSIVE)
        assertEquals(listOf(thumb), loader.requestedUrls)
    }

    @Test
    fun highQualityStillRetriesOnceWithSeparateMemoryKeysAndSharedDiskUrls() {
        val loader = OfflineTestImageLoader.failure()
        show(loader, PostImageQuality.HIGH_PROGRESSIVE)
        assertEquals(listOf(thumb, full), loader.requestedUrls)
        assertEquals(listOf(thumb, full), loader.requests.map { it.diskCacheKey })
        assertEquals(listOf(thumb, full).map(::previewThumbMemoryKey), loader.requests.map { it.memoryCacheKey })
    }

    private fun failAfterNetworkChange(status: Int) = OfflineTestImageLoader { request ->
        configureTestNetworkState(context, true, status)
        ErrorResult(image = null, request = request, throwable = IllegalStateException("offline"))
    }

    private fun show(loader: ImageLoader, quality: PostImageQuality) {
        compose.setContent {
            CompositionLocalProvider(LocalHiImageLoader provides loader, LocalPostImageQuality provides quality) {
                HiTheme(HiThemeMode.LIGHT, seed = HiColorPresets.Brand.toSeed()) {
                    rememberPreviewImages(listOf(image)).forEach {
                        ThreadPreviewThumb(it, Modifier.size(56.dp), contentDescription = "preview")
                    }
                }
            }
        }
        compose.waitForIdle()
    }
}
