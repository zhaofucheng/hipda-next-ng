package net.jejer.hipda.ui.designsystem

import android.app.Application
import android.os.Looper
import androidx.compose.ui.text.font.FontFamily
import androidx.test.core.app.ApplicationProvider
import java.io.File
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.Call
import okhttp3.OkHttp
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.asResponseBody
import okio.Buffer
import okio.ForwardingSource
import okio.buffer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, sdk = [34])
class OnlineFontDownloadRestartTest {
    private val context = ApplicationProvider.getApplicationContext<Application>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val first = OnlineFontManager.CuratedFonts.first()
    private val second = OnlineFontManager.CuratedFonts.last()
    private val started = AtomicInteger()
    private val reads = List(2) { CountDownLatch(1) }
    private val releases = List(2) { CountDownLatch(1) }
    private val calls = arrayOfNulls<Call>(2)
    private lateinit var client: OkHttpClient
    private lateinit var manager: OnlineFontManager

    @Before
    fun setUp() {
        OkHttp.initialize(context)
        // 仅返回内置字样。故意在流中保留已取消的读操作，直到新任务也写入了首块。
        client = OkHttpClient.Builder().addInterceptor { chain ->
            val index = started.getAndIncrement()
            if (index >= 2) throw IOException("unexpected mirror retry")
            calls[index] = chain.call()
            val data = specimenBytes(if (index == 0) first else second)
            val source = object : ForwardingSource(Buffer().write(data)) {
                private var blocks = 0
                override fun read(sink: Buffer, byteCount: Long): Long {
                    if (++blocks == 2) {
                        reads[index].countDown()
                        if (!releases[index].await(10, TimeUnit.SECONDS)) throw IOException("read timed out")
                    }
                    return super.read(sink, minOf(1024L, byteCount))
                }
            }
            Response.Builder()
                .request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(source.buffer().asResponseBody(contentLength = data.size.toLong()))
                .build()
        }.build()
        manager = OnlineFontManager(client, System::currentTimeMillis, scope)
    }

    @After
    fun tearDown() {
        scope.cancel()
        releases.forEach { it.countDown() }
        client.dispatcher.executorService.shutdownNow()
        client.dispatcher.executorService.awaitTermination(5, TimeUnit.SECONDS)
        HiLocalFontStore.deleteCustomFont(context, first.fontId)
        HiLocalFontStore.deleteCustomFont(context, second.fontId)
    }

    @Test
    fun cancelledReadCannotPublishOrCleanUpTheRestart() {
        val id = first.fontId
        val selected = mutableListOf<String>()
        manager.startDownload(context, first) { selected += "old" }
        assertTrue(reads[0].await(5, TimeUnit.SECONDS))
        manager.cancelDownload(id)
        assertTrue(calls[0]!!.isCanceled())
        assertNull(manager.downloadStates.value[id])

        var cachedOnSelect: FontFamily? = null
        manager.startDownload(context, first) {
            cachedOnSelect = HiLocalFontStore.peekCachedFontFamily(context, it)
            selected += it
        }
        assertTrue(reads[1].await(5, TimeUnit.SECONDS))
        val progress = manager.downloadStates.value[id] as FontDownloadState.Downloading
        assertTrue(progress.progress > 0f)
        assertEquals(2, partCount())
        releases[0].countDown()
        await { partCount() == 1 }
        assertEquals(progress, manager.downloadStates.value[id])
        assertFalse(File(HiLocalFontStore.fontsDir(context), id).exists())
        assertTrue(selected.isEmpty())

        manager.startDownload(context, first) { selected += "duplicate" }
        releases[1].countDown()
        await { manager.downloadStates.value.isEmpty() && client.dispatcher.runningCallsCount() == 0 }
        assertEquals(listOf(id), selected)
        assertNotNull(cachedOnSelect)
        assertSame(cachedOnSelect, HiLocalFontStore.resolveFontFamily(context, id))
        assertArrayEquals(specimenBytes(second), File(HiLocalFontStore.fontsDir(context), id).readBytes())
        assertEquals(0, partCount())
        assertEquals(2, started.get())
    }

    @Test
    fun laterDownloadWinsSelectionEvenWhenEarlierDownloadFinishesLast() {
        val selected = mutableListOf<String>()
        manager.startDownload(context, first) { selected += it }
        assertTrue(reads[0].await(5, TimeUnit.SECONDS))
        manager.startDownload(context, second) { selected += it }
        assertTrue(reads[1].await(5, TimeUnit.SECONDS))
        releases[1].countDown()
        await { selected.isNotEmpty() }
        releases[0].countDown()
        await { manager.downloadStates.value.isEmpty() }
        assertEquals(listOf(second.fontId), selected)
        assertNotNull(HiLocalFontStore.peekCachedFontFamily(context, first.fontId))
        assertNotNull(HiLocalFontStore.peekCachedFontFamily(context, second.fontId))
    }

    @Test
    fun explicitSelectionKeepsPendingDownloadFromSwitchingFonts() {
        val selected = mutableListOf<String>()
        manager.startDownload(context, first) { selected += it }
        assertTrue(reads[0].await(5, TimeUnit.SECONDS))
        manager.clearPendingSelection()
        releases[0].countDown()
        await { manager.downloadStates.value.isEmpty() }
        assertTrue(selected.isEmpty())
        assertNotNull(HiLocalFontStore.peekCachedFontFamily(context, first.fontId))
    }

    private fun specimenBytes(item: OnlineFontItem) =
        context.assets.open(requireNotNull(item.specimenAssetPath)).use { it.readBytes() }

    private fun partCount() = HiLocalFontStore.fontsDir(context).listFiles().orEmpty().count { it.extension == "part" }

    private fun await(condition: () -> Boolean) = runBlocking {
        withTimeout(5_000) {
            while (!condition()) {
                shadowOf(Looper.getMainLooper()).idle()
                delay(10)
            }
        }
    }
}
