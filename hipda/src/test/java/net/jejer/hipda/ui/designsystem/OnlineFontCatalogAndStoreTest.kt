package net.jejer.hipda.ui.designsystem

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import java.io.ByteArrayInputStream
import net.jejer.hipda.data.network.HttpClientModule
import net.jejer.hipda.data.network.TransportInterceptor
import okhttp3.CookieJar
import okhttp3.Request
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class OnlineFontCatalogAndStoreTest {

    @Test
    fun curatedFonts_areAllUnder15MbAndHaveFallbackMirrors() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertEquals(6, OnlineFontManager.CuratedFonts.size)
        for (item in OnlineFontManager.CuratedFonts) {
            assertTrue("Font ${item.fontId} must be <= 15MB", item.sizeBytes <= 15L * 1024L * 1024L)
            assertTrue("Font ${item.fontId} must have >= 2 mirrors", item.downloadUrls.size >= 2)
            assertTrue(item.downloadUrls.first().startsWith("https://cdn.jsdelivr.net/"))
            val assetPath = item.specimenAssetPath
            assertTrue("Font ${item.fontId} must have specimenAssetPath", !assetPath.isNullOrBlank())
            context.assets.open(assetPath!!).use { stream ->
                assertTrue("Specimen asset $assetPath must be non-empty", stream.readBytes().size > 100)
            }
        }
    }

    @Test
    fun buildStorageMirrors_switchesAwayFromJsDelivrAbove19Mb() {
        val smallMirrors = OnlineFontManager.buildStorageMirrors("packages/zqfs/fonts/ZhuqueFangsong-Regular.ttf", 4_817_412L)
        assertTrue(smallMirrors.first().contains("cdn.jsdelivr.net"))
        assertTrue(smallMirrors.any { it.contains("raw.githubusercontent.com") })

        val largeMirrors = OnlineFontManager.buildStorageMirrors("packages/lxgwwenkai/fonts/LXGWWenKai-Regular.ttf", 24_744_500L)
        assertTrue(largeMirrors.none { it.contains("jsdelivr.net") })
        assertTrue(largeMirrors.first().startsWith("https://raw.githubusercontent.com/"))
    }

    @Test
    fun parseRemoteCatalog_joinsNamesAndPicksRegularWeight() {
        val indexJson = """
            {
              "zqfs": {"name": "朱雀仿宋"},
              "demo": {"name": "测试楷体"}
            }
        """.trimIndent()
        val treeJson = """
            {
              "tree": [
                {"path": "packages/zqfs/fonts/ZhuqueFangsong-Regular.ttf", "size": 4817412},
                {"path": "packages/demo/fonts/Demo-Bold.ttf", "size": 1000000},
                {"path": "packages/demo/fonts/Demo-Regular.ttf", "size": 1200000},
                {"path": "packages/demo/dist/result.css", "size": 500}
              ]
            }
        """.trimIndent()
        val items = OnlineFontManager.parseRemoteCatalog(indexJson, treeJson)
        assertEquals(2, items.size)
        val zqfs = items.first { it.fontId == "online_zqfs.ttf" }
        assertEquals("朱雀仿宋", zqfs.displayName)
        assertEquals(FontCategory.SONG, zqfs.category)

        val demo = items.first { it.fontId == "online_demo.ttf" }
        assertEquals("测试楷体", demo.displayName)
        assertEquals(FontCategory.KAI, demo.category)
        assertTrue(demo.downloadUrls.first().contains("Demo-Regular.ttf"))
    }

    @Test
    fun installValidatedFontStream_rejectsInvalidMagicHeader() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val htmlBytes = "<!DOCTYPE html><html>Forbidden</html>".toByteArray()
        val result = HiLocalFontStore.installValidatedFontStream(
            context = context,
            input = ByteArrayInputStream(htmlBytes),
            baseName = "bad_font",
            ext = "ttf",
            fixedFileName = "online_bad_test.ttf",
        )
        assertEquals(CustomFontImportResult.InvalidFormat, result)
    }

    @Test
    fun onlineFontHttpClient_usesNoCookiesAndStripsCookieHeader() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val client = HttpClientModule.provideOnlineFontOkHttpClient(TransportInterceptor.create(context))
        assertEquals(CookieJar.NO_COOKIES, client.cookieJar)

        MockWebServer().use { server ->
            server.enqueue(MockResponse.Builder().code(200).body("ok").build())
            server.start()
            val req = Request.Builder()
                .url(server.url("/font.ttf"))
                .header("Cookie", "cdb_auth=SECRET; cdb_sid=XYZ")
                .build()
            client.newCall(req).execute().use { resp ->
                assertEquals(200, resp.code)
            }
            val recorded = server.takeRequest()
            assertNull("OnlineFontHttpClient must never send Cookie header", recorded.headers["Cookie"])
        }
    }
}
