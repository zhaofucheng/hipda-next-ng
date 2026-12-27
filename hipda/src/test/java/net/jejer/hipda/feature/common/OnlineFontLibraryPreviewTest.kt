package net.jejer.hipda.feature.common

import android.app.Application
import android.content.ContextWrapper
import android.content.res.AssetManager
import android.graphics.BitmapFactory
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontFamily
import androidx.test.core.app.ApplicationProvider
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import net.jejer.hipda.data.settings.AppSettings
import net.jejer.hipda.ui.designsystem.CustomFontImportResult
import net.jejer.hipda.ui.designsystem.HiLocalFontStore
import net.jejer.hipda.ui.designsystem.HiTheme
import net.jejer.hipda.ui.designsystem.OnlineFontItem
import net.jejer.hipda.ui.designsystem.OnlineFontManager
import okhttp3.OkHttp
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, sdk = [34], qualifiers = "w360dp-h880dp-xhdpi")
class OnlineFontLibraryPreviewTest {
    @get:Rule val compose = createComposeRule()
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val requests = AtomicInteger()
    private val cache = File(app.cacheDir, "online_fonts_catalog_v1.json")
    private val curated = OnlineFontManager.CuratedFonts.first { it.fontId == "online_dymh.otf" }
    private val extra = OnlineFontManager.BuiltInSeedCatalog.first { !it.isCurated }
    private lateinit var manager: OnlineFontManager
    private var selected by mutableStateOf(AppSettings.READING_FONT_SYSTEM_DEFAULT)

    @Before
    fun setUp() {
        OkHttp.initialize(app)
        val client = OkHttpClient.Builder().addInterceptor {
            requests.incrementAndGet()
            throw IOException("unexpected network request")
        }.build()
        manager = OnlineFontManager(client, { 100L }, scope)
        val stale = curated.copy(sampleText = "醒目粗黑", specimenAssetPath = "missing.otf")
        val alias = OnlineFontManager.CuratedFonts[1].copy(fontId = "online_lxgwneozhisong.ttf")
        val items = Json.encodeToString(listOf(stale, extra, extra, alias))
        cache.writeText("""{"cachedAtMs":90,"items":$items}""")
    }

    @After
    fun tearDown() {
        scope.cancel()
        cache.delete()
        HiLocalFontStore.deleteCustomFont(app, curated.fontId)
    }

    @Test
    fun freshCacheUsesCurrentBundledSamplesAndUniqueRowIds() {
        val items = runBlocking { manager.loadFullCatalog(app) }
        assertEquals(OnlineFontManager.CuratedFonts + extra, items)
        assertEquals("美好黑体", items.single { it.fontId == curated.fontId }.sampleText)
        assertEquals(0, requests.get())
    }

    @Test
    fun previewSwitchesFromBundledToInstalledAndBackWithoutChangingTheme() {
        val specimen = HiLocalFontStore.resolveSpecimenFontFamily(app, curated.specimenAssetPath)
        assertNotNull(specimen)
        showLibrary(curated)
        awaitText(curated.sampleText)
        assertSame(specimen, sampleFamily())

        val result = HiLocalFontStore.installValidatedFontStream(
            context = app,
            input = app.assets.open(requireNotNull(curated.specimenAssetPath)),
            baseName = "test",
            ext = "otf",
            fixedFileName = curated.fontId,
        )
        assertTrue(result is CustomFontImportResult.Success)
        val installed = HiLocalFontStore.peekCachedFontFamily(app, curated.fontId)
        assertNotNull(installed)
        awaitText("已下载 · 点击启用")
        awaitText(curated.sampleText)
        assertSame(installed, sampleFamily())
        compose.onNodeWithText(curated.sampleText).performClick()
        awaitText("当前使用")
        compose.runOnIdle { assertEquals(curated.fontId, selected) }

        // Windows 不能删除被渲染器映射的文件。保留映射的旧文件，原路径放回相同字节，
        // 仍由正式删除逻辑移除目录中的字体并通知预览恢复。Android/Linux 可直接 unlink。
        val file = File(HiLocalFontStore.fontsDir(app), curated.fontId)
        if (File.separatorChar == '\\') {
            val mapped = File(app.cacheDir, "mapped.otf")
            java.nio.file.Files.move(file.toPath(), mapped.toPath())
            mapped.copyTo(file)
        }
        assertTrue(HiLocalFontStore.deleteCustomFont(app, curated.fontId))
        assertTrue(!file.exists())
        awaitText(OnlineFontManager.formatFileSizeMb(curated.sizeBytes))
        awaitText(curated.sampleText)
        assertSame(specimen, sampleFamily())
        assertNull(HiLocalFontStore.peekCachedFontFamily(app, curated.fontId))
        assertEquals(0, requests.get())
    }

    @Test
    fun invalidLocalFileCannotShowAsSelectedOrRenderTheThemeAsASample() {
        val dir = HiLocalFontStore.fontsDir(app).also { it.mkdirs() }
        File(dir, curated.fontId).writeBytes(byteArrayOf(0, 1, 0, 0))
        selected = curated.fontId
        showLibrary(curated)
        awaitText("字体文件损坏，请重新下载")
        compose.onNodeWithText("当前使用", useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithText(curated.sampleText, useUnmergedTree = true).assertDoesNotExist()
        assertNull(HiLocalFontStore.peekCachedFontFamily(app, curated.fontId))
        assertEquals(0, requests.get())
    }

    @Test
    fun itemWithoutBundledFontDoesNotPretendToPreviewTheTheme() {
        val other = extra.copy(fontId = "online_other.ttf", displayName = "测试字体")
        cache.writeText("""{"cachedAtMs":90,"items":${Json.encodeToString(listOf(other))}}""")
        showLibrary(other)
        awaitText("${OnlineFontManager.formatFileSizeMb(other.sizeBytes)} · 下载后预览")
        compose.onNodeWithText(extra.sampleText, useUnmergedTree = true).assertDoesNotExist()
        assertEquals(0, requests.get())
    }

    @Test
    fun commonExtendedFontDisplaysItsOwnSpecimenWithoutDownloading() {
        showLibrary(extra)
        compose.waitUntil(timeoutMillis = 5_000L) {
            compose.onAllNodesWithContentDescription(extra.sampleText, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithContentDescription(extra.sampleText, useUnmergedTree = true).assertExists()
        assertEquals(0, requests.get())
    }

    @Test
    fun everyBundledExtensionHasAnOfflineSampleAndNoOrphanedAssets() {
        cache.delete()
        val items = runBlocking { manager.loadFullCatalog(app) }.filterNot { it.isCurated }
        val assets = app.assets.list("font_samples").orEmpty().toSet()
        assertEquals(items.map { "${it.fontId}.png" }.toSet(), assets)
        for (name in assets) {
            val sample = app.assets.open("font_samples/$name").use { requireNotNull(BitmapFactory.decodeStream(it)) { name } }
            assertEquals(name, 296, sample.width)
            assertEquals(name, 94, sample.height)
            sample.recycle()
        }
    }

    @Test
    fun regularSpecimenDoesNotSwitchToSmallerMonoVariantOnRefresh() {
        val catalog = OnlineFontManager.parseRemoteCatalog(
            """{"cef":{"name":"CEF"}}""",
            """{"tree":[{"path":"packages/cef/fonts/CEFFontsCJKMono-Regular.ttf","size":3280000},
                {"path":"packages/cef/fonts/CEFFontsCJK-Regular.ttf","size":3810000}]}""",
        )
        assertTrue(catalog.single().downloadUrls.first().endsWith("/CEFFontsCJK-Regular.ttf"))
    }

    @Test
    fun failedRefreshRetainsSavedCatalogEvenAfterExpiration() {
        manager = OnlineFontManager(OkHttpClient.Builder().addInterceptor { throw IOException("offline") }.build(),
            { 90_000_000L }, scope)
        val items = runBlocking { manager.loadFullCatalog(app) }
        assertEquals(OnlineFontManager.CuratedFonts + extra, items)
        assertTrue(manager.catalogError.value.orEmpty().contains("上次保存"))
    }

    @Test
    fun missingBundledCatalogKeepsSeedFontsAndCanRetry() {
        cache.delete()
        val missing = object : ContextWrapper(app) {
            override fun getAssets(): AssetManager = throw IOException("missing catalog")
        }
        val fallback = runBlocking { manager.loadFullCatalog(missing) }
        assertEquals(OnlineFontManager.BuiltInSeedCatalog, fallback)
        assertTrue(requests.get() > 0)
        assertTrue(!manager.isLoadingCatalog.value)
        assertTrue(runBlocking { manager.loadFullCatalog(app) }.size > fallback.size)
    }

    @Test
    fun offlineFirstOpenHasUniqueDownloadableCatalog() {
        cache.delete()
        val items = runBlocking { manager.loadFullCatalog(app) }
        assertEquals(81, items.size)
        assertEquals(items.size, items.distinctBy { it.fontId }.size)
        assertEquals(items.size, items.distinctBy { it.downloadUrls.first() }.size)
        assertTrue(items.all { it.sizeBytes in 1..64L * 1024 * 1024 })
        assertTrue(manager.catalogError.value.orEmpty().contains("本地"))
    }

    @Test
    fun wenKaiVariantsShowTheirDistinctLatinGlyphsWhenSearchingOffline() {
        cache.delete()
        compose.setContent {
            HiTheme { OnlineFontLibrarySheet(selected, manager, onSelectFont = { selected = it }, onDismiss = {}) }
        }
        compose.onNode(hasSetTextAction()).performTextInput("文楷")
        compose.waitUntil(timeoutMillis = 5_000L) {
            compose.onAllNodesWithContentDescription("文楷 Aa", useUnmergedTree = true).fetchSemanticsNodes().size == 2
        }
        val glyphs = manager.catalogItems.value.filter { it.sampleText == "文楷 Aa" }.map { item ->
            app.assets.open("font_samples/${item.fontId}.png").use { requireNotNull(BitmapFactory.decodeStream(it)) }
        }
        assertEquals(2, glyphs.size)
        assertTrue(!glyphs.first().sameAs(glyphs.last()))
        glyphs.forEach { it.recycle() }
    }

    private fun showLibrary(item: OnlineFontItem) {
        compose.setContent {
            HiTheme(fontFamily = FontFamily.Serif) {
                OnlineFontLibrarySheet(selected, manager, onSelectFont = { selected = it }, onDismiss = {})
            }
        }
        compose.onNode(hasSetTextAction()).performTextInput(item.displayName)
    }

    private fun awaitText(text: String) {
        compose.waitUntil(timeoutMillis = 5_000L) {
            compose.onAllNodesWithText(text, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun sampleFamily(): FontFamily? {
        val layouts = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText(curated.sampleText, useUnmergedTree = true)
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        return layouts.single().layoutInput.style.fontFamily
    }
}
