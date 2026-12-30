package net.jejer.hipda.feature.threaddetail

import android.app.Application
import android.content.Context
import androidx.compose.ui.geometry.Offset
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.emptyPreferences
import androidx.test.core.app.ApplicationProvider
import java.io.File
import java.time.LocalDateTime
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import net.jejer.hipda.data.network.access.retryGet
import kotlin.time.Duration.Companion.seconds
import net.jejer.hipda.data.network.access.AccessPriority
import net.jejer.hipda.data.settings.AppSettings
import net.jejer.hipda.data.settings.DataStoreSettingsRepository
import net.jejer.hipda.data.settings.HapticFeedbackLevel
import net.jejer.hipda.data.settings.ReadingDividerStyle
import net.jejer.hipda.data.settings.PostImageQuality
import net.jejer.hipda.data.settings.ScreenOrientationMode
import net.jejer.hipda.data.settings.StartupSettingsSnapshotStore
import net.jejer.hipda.data.settings.ThreadListTime
import net.jejer.hipda.data.settings.ThreadLongPressAction
import net.jejer.hipda.data.settings.WarmSettingsRepository
import net.jejer.hipda.data.search.ForumLinkResolver
import net.jejer.hipda.data.search.ResolvedForumLink
import net.jejer.hipda.feature.forum.PrefetchCandidateLayout
import net.jejer.hipda.feature.forum.formatRelativePostTime
import net.jejer.hipda.feature.forum.selectCenterRadiatingPrefetchTids
import net.jejer.hipda.feature.imageviewer.computeDragDismissMetrics
import net.jejer.hipda.feature.imageviewer.isUpwardPokerFlickDismiss
import net.jejer.hipda.feature.imageviewer.shouldDismissOnRelease
import net.jejer.hipda.feature.threaddetail.body.extractBlockVideoCards
import net.jejer.hipda.feature.threaddetail.export.ThreadExporter
import net.jejer.hipda.feature.threaddetail.media.ExternalShareParser
import net.jejer.hipda.feature.threaddetail.media.ExternalSharePlatform
import net.jejer.hipda.feature.threaddetail.media.VideoLinkParser
import net.jejer.hipda.feature.threaddetail.media.VideoPlatform
import net.jejer.hipda.ui.shell.ShellNavigationMode
import net.jejer.hipda.ui.shell.ShellPaneLayoutMode
import net.jejer.hipda.ui.shell.calculateShellPaneLayout
import net.jejer.hipda.parser.threaddetail.ContentBlock
import net.jejer.hipda.parser.threaddetail.InlineSpan
import net.jejer.hipda.parser.threaddetail.PostFloor
import net.jejer.hipda.parser.threaddetail.TextFormat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * v1.5 核心功能单测套件：
 * 覆盖发帖硬件型号精准提取与去重、视频链接解析与紧凑卡片提取、Markdown/PrintHTML 导出防注入、
 * 帖内同行相对时间格式化、看图上滑 3D 扑克牌甩飞几何判定，以及 v1.5 新增设置项与 0ms 冷启动快照持久化。
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class V15FeaturesUnitTest {

    @get:Rule
    val tempFolder: TemporaryFolder = TemporaryFolder()

    @Test
    fun externalShareParser_extractsXhsXianyuTaobaoAndHandlesSharedShortDomains() {
        val xhsText = """李逍遥赵灵儿版“请叫我的名字” 仙剑奇侠传版本的如... https://xhslink.com/o/9hBJWYrSS19 戳进【小红书】阅读这篇分享笔记~"""
        val xhsShares = ExternalShareParser.parseText(xhsText)
        assertEquals(1, xhsShares.size)
        assertEquals(ExternalSharePlatform.XIAOHONGSHU, xhsShares[0].platform)
        assertEquals("https://xhslink.com/o/9hBJWYrSS19", xhsShares[0].targetUrl)
        assertTrue(xhsShares[0].title.contains("李逍遥赵灵儿"))
        assertFalse(xhsShares[0].title.contains("戳进"))

        val xianyuText = """【闲鱼】https://m.tb.cn/h.gXYZ123?tk=ab12「九成新 Mac mini M4」打开闲鱼App"""
        val xianyuShares = ExternalShareParser.parseText(xianyuText)
        assertEquals(1, xianyuShares.size)
        assertEquals(ExternalSharePlatform.XIANYU, xianyuShares[0].platform)
        assertEquals("九成新 Mac mini M4", xianyuShares[0].title)

        val taobaoItemText = """好价推荐 https://item.taobao.com/item.htm?id=765432198765"""
        val taobaoShares = ExternalShareParser.parseText(taobaoItemText)
        assertEquals(1, taobaoShares.size)
        assertEquals(ExternalSharePlatform.TAOBAO, taobaoShares[0].platform)
        assertEquals("taobao://item.taobao.com/item.htm?id=765432198765", taobaoShares[0].appDeepLink)

        val pureCode = """【闲鱼】7.0￥AbCd1234EfG￥ 打开闲鱼"""
        val pureCodeShares = ExternalShareParser.parseText(pureCode)
        assertEquals(1, pureCodeShares.size)
        assertEquals(ExternalSharePlatform.XIANYU, pureCodeShares[0].platform)
        assertNull(pureCodeShares[0].targetUrl)
        assertNotNull(pureCodeShares[0].tokenSnippet)

        val hongguoDirect = """这部短剧太好看了「逆袭之路」 https://www.hongguoduanju.com/detail/123456 戳进【红果免费短剧】免费看全集"""
        val hgShares = ExternalShareParser.parseText(hongguoDirect)
        assertEquals(1, hgShares.size)
        assertEquals(ExternalSharePlatform.HONGGUO, hgShares[0].platform)
        assertEquals("逆袭之路", hgShares[0].title)
        assertEquals("https://www.hongguoduanju.com/detail/123456", hgShares[0].targetUrl)

        val hongguoSharedDouyin = """我在红果短剧看了一部剧 https://v.douyin.com/iHgAbCd1/ 复制后打开红果APP"""
        val hgDyShares = ExternalShareParser.parseText(hongguoSharedDouyin)
        assertEquals(1, hgDyShares.size)
        assertEquals(ExternalSharePlatform.HONGGUO, hgDyShares[0].platform)

        val plainDouyin = """https://v.douyin.com/iPlainDy1/ 看看这个视频"""
        val dyShares = ExternalShareParser.parseText(plainDouyin)
        assertEquals(1, dyShares.size)
        assertEquals(ExternalSharePlatform.DOUYIN, dyShares[0].platform)

        val hongguoPureCode = """【红果短剧】9.9￥HgCode12345￥ 复制打开红果短剧"""
        val hgCodeShares = ExternalShareParser.parseText(hongguoPureCode)
        assertEquals(1, hgCodeShares.size)
        assertEquals(ExternalSharePlatform.HONGGUO, hgCodeShares[0].platform)
        assertNull(hgCodeShares[0].targetUrl)

        val hongguoMultiline = """
            复制此段文字，打开【红果免费短剧】看全集。
            https://v.douyin.com/iMultiHg1/
            反转不断太上头了
        """.trimIndent()
        val hgMultiShares = ExternalShareParser.parseText(hongguoMultiline)
        assertEquals(1, hgMultiShares.size)
        assertEquals(ExternalSharePlatform.HONGGUO, hgMultiShares[0].platform)
        assertEquals("https://v.douyin.com/iMultiHg1/", hgMultiShares[0].targetUrl)

        val hongguoChangdu = """【红果短剧】推荐短剧 https://changdunovel.com/t/AbCdEf/"""
        assertEquals(ExternalSharePlatform.HONGGUO, ExternalShareParser.parseText(hongguoChangdu).single().platform)

        val hongguoAppCn = """点击观看 https://m.hongguoapp.cn/s/987654"""
        assertEquals(ExternalSharePlatform.HONGGUO, ExternalShareParser.parseText(hongguoAppCn).single().platform)

        val hongguoSpecialCode = """【#@红果短剧：复制此段打开红果直达精彩剧情#】"""
        assertEquals(ExternalSharePlatform.HONGGUO, ExternalShareParser.parseText(hongguoSpecialCode).single().platform)

        val hongguoBareNovelQuickApp = "https://novelquickapp.com/s/iKfM4fWKZl8/"
        val bareHgShare = ExternalShareParser.parseText(hongguoBareNovelQuickApp).single()
        assertEquals(ExternalSharePlatform.HONGGUO, bareHgShare.platform)
        assertEquals("https://novelquickapp.com/s/iKfM4fWKZl8/", bareHgShare.targetUrl)

        // 反误判回归测试：普通讨论/帮助页/站点首页不得误判为口令或分享卡片
        assertTrue("novelquickapp.com 根路径不应误判", ExternalShareParser.parseText("https://novelquickapp.com/").isEmpty())
        assertTrue("普通型号讨论不应误判为淘口令", ExternalShareParser.parseText("刚在淘宝买了台 RTX4090Ti24G 真香").isEmpty())
        assertTrue("普通型号讨论不应误判为闲鱼口令", ExternalShareParser.parseText("闲鱼收了一部 iPhone16ProMax 国行").isEmpty())
        assertTrue("help.taobao.com 非商品页不应误判", ExternalShareParser.parseText("教程看这里 https://help.taobao.com/hc/123").isEmpty())
        assertTrue("douyin.com 首页不应误判", ExternalShareParser.parseText("主页 https://www.douyin.com/").isEmpty())
        assertTrue("无红果上下文的 changdunovel 不应误判", ExternalShareParser.parseText("看小说 https://changdunovel.com/t/AbCdEf/").isEmpty())
    }

    @Test
    fun forumLinkResolver_extractsThreadLinkFromMultilineShareText() {
        val shared = "分享好帖标题\nhttps://www.4d4y.com/forum/viewthread.php?tid=3478046&page=1"
        val resolved = ForumLinkResolver.resolveDirectInput(shared)
        assertEquals(ResolvedForumLink.Thread(tid = "3478046", page = 1), resolved)
    }

    @Test
    fun selectCenterRadiatingPrefetchTids_picksFiveClosestToViewportCenter() {
        val items = (1..12).map { idx ->
            PrefetchCandidateLayout(tid = "t$idx", centerY = idx * 100, isVisited = false)
        }
        val picked = selectCenterRadiatingPrefetchTids(items, viewportMidY = 500, maxItems = 5)
        assertEquals(listOf("t5", "t4", "t6", "t3", "t7"), picked)
        val pickedEight = selectCenterRadiatingPrefetchTids(items, viewportMidY = 600, maxItems = 8)
        assertEquals(listOf("t6", "t5", "t7", "t4", "t8", "t3", "t9", "t2"), pickedEight)
    }

    @Test
    fun foregroundGetRetriesUseSuspendingBackoffOnlyForReadRequests() = runTest {
        val get = okhttp3.Request.Builder().url("https://forum.example/thread").build()
        suspend fun countAttempts(request: okhttp3.Request, failure: java.io.IOException = java.io.IOException()): Int {
            var count = 0
            try {
                retryGet(request, 10.seconds, enabled = true) { count++; throw failure }
            } catch (_: java.io.IOException) { /* expected */ }
            return count
        }
        assertEquals(1, countAttempts(get.newBuilder().tag(AccessPriority::class.java, AccessPriority.BackgroundSilent).build()))
        assertEquals(1, countAttempts(get.newBuilder().post(okhttp3.FormBody.Builder().build()).build()))
        assertEquals(1, countAttempts(get, javax.net.ssl.SSLHandshakeException("rejected")))
        assertEquals(1, countAttempts(get, java.net.UnknownHostException("offline")))
        assertEquals(1, countAttempts(get, java.net.SocketTimeoutException("timeout")))
        assertEquals(2, countAttempts(get))
        assertEquals(300L, testScheduler.currentTime)
    }

    @Test
    fun calculateShellPaneLayout_landscapeCompactThreePaneEnabledOverridesShortHeightFallback() {
        val enabled = calculateShellPaneLayout(
            widthDp = 891f,
            heightDp = 411f,
            preferLandscapeCompactThreePane = true,
        )
        assertEquals(ShellPaneLayoutMode.CompactThreePane, enabled.layoutMode)
        assertEquals(ShellNavigationMode.SidebarCollapsed, enabled.navigationMode)
        assertEquals(64, enabled.sidebarWidthDp)
        assertTrue(enabled.rightPaneWidthDp > 0)

        val disabled = calculateShellPaneLayout(
            widthDp = 891f,
            heightDp = 411f,
            preferLandscapeCompactThreePane = false,
        )
        assertEquals(ShellPaneLayoutMode.CompactSinglePane, disabled.layoutMode)
    }

    @Test
    fun videoLinkParser_parsesInlineAndExternalVideoPlatforms_andRejectsDangerousSchemes() {
        val bili = VideoLinkParser.parse("https://www.bilibili.com/video/BV1xx411c7mD?p=1")
        assertNotNull(bili)
        assertEquals(VideoPlatform.BILIBILI, bili!!.platform)
        assertEquals("BV1xx411c7mD", bili.videoIdOrLabel)
        assertTrue(bili.supportsInlinePlay)

        val biliShort = VideoLinkParser.parse("https://b23.tv/abcDEF1")
        assertNotNull(biliShort)
        assertEquals(VideoPlatform.BILIBILI, biliShort!!.platform)
        assertFalse("短链解析前不直接交给 WebView", biliShort.supportsInlinePlay)
        assertEquals("abcDEF1", biliShort.shortCode)

        val yt = VideoLinkParser.parse("https://youtu.be/dQw4w9WgXcQ")
        assertNotNull(yt)
        assertEquals(VideoPlatform.YOUTUBE, yt!!.platform)
        assertEquals("dQw4w9WgXcQ", yt.videoIdOrLabel)
        assertTrue(yt.supportsInlinePlay)
        assertNotNull(yt.coverUrl)

        val acfun = VideoLinkParser.parse("https://www.acfun.cn/v/ac41234567")
        assertNotNull(acfun)
        assertEquals(VideoPlatform.ACFUN, acfun!!.platform)
        assertTrue(acfun.supportsInlinePlay)

        val direct = VideoLinkParser.parse("https://cdn.example.com/demo/clip.mp4?token=1")
        assertNotNull(direct)
        assertEquals(VideoPlatform.DIRECT, direct!!.platform)
        assertTrue(direct.supportsInlinePlay)

        // 抖音与小红书已统一交由 ExternalShareParser 处理，VideoLinkParser 不再重复解析
        assertNull(VideoLinkParser.parse("https://v.douyin.com/iY8abc1/"))
        assertNull(VideoLinkParser.parse("https://www.xiaohongshu.com/explore/66a1b2c3d4e5f6"))

        assertNull(VideoLinkParser.parse("javascript:alert(1)"))
        assertNull(VideoLinkParser.parse("file:///sdcard/test.mp4"))
        assertNull(VideoLinkParser.parse("https://www.4d4y.com/forum/viewthread.php?tid=100"))

        // 视频卡片始终保留原文链接，提取器仅收集去重后的合法视频入口
        val bareExtraction = extractBlockVideoCards(
            listOf(InlineSpan.Link("https://youtu.be/dQw4w9WgXcQ", "https://youtu.be/dQw4w9WgXcQ")),
        )
        assertEquals(1, bareExtraction.size)

        val mixedExtraction = extractBlockVideoCards(
            listOf(
                InlineSpan.Plain("推荐看这个："),
                InlineSpan.Link("https://youtu.be/dQw4w9WgXcQ", "https://youtu.be/dQw4w9WgXcQ"),
                InlineSpan.Link("重复", "https://YOUTU.BE/dQw4w9WgXcQ"),
                InlineSpan.Link("短链", "https://b23.tv/AM5byqj"),
                InlineSpan.Link("重复短链", "https://b23.tv/AM5byqj"),
            ),
        )
        assertEquals(listOf("https://youtu.be/dQw4w9WgXcQ", "https://b23.tv/AM5byqj"), mixedExtraction.keys.toList())
        assertEquals("短链", mixedExtraction.values.last().customLabel)
    }

    @Test
    fun threadExporter_formatsCleanMarkdownAndEscapesHtmlAgainstInjection() {
        val safeName = ThreadExporter.buildSafeExportFileName(
            tid = "3456789",
            title = "测试/标题: <特殊*字符>?|",
            extension = "md",
        )
        assertEquals("HiPDA-3456789-测试_标题_ _特殊_字符.md", safeName)

        val floors = listOf(
            PostFloor(
                postId = "101",
                floor = 1,
                page = 1,
                author = "tester<script>",
                uid = "99",
                avatarUrl = null,
                timePost = "2026-12-25 10:00",
                isWarned = false,
                postStatus = null,
                signature = null,
                poll = null,
                blocks = listOf(
                    ContentBlock.Quote(
                        authorAndTime = "alice 发表于 2026-12-25",
                        contentHtml = "",
                        contentText = "引用 <img src=x onerror=alert(1)>",
                        targetTid = null,
                        targetPid = "100",
                    ),
                    ContentBlock.Text(
                        listOf(
                            InlineSpan.Plain("正文 ", format = TextFormat(bold = true)),
                            InlineSpan.Link(label = "安全链接", url = "https://example.com/a?x=1&y=2"),
                            InlineSpan.Link(label = "危险链接", url = "javascript:alert(1)"),
                        ),
                    ),
                ),
            ),
        )

        val md = ThreadExporter.formatMarkdown("标题", "3456789", "https://www.4d4y.com", floors)
        assertTrue(md.contains("# 标题"))
        assertTrue(md.contains("### 1楼 · tester<script>"))
        assertTrue(md.contains("[安全链接](https://example.com/a?x=1&y=2)"))
        assertFalse("Markdown 不得输出 javascript: 链接", md.contains("javascript:alert"))

        val html = ThreadExporter.formatPrintHtml("<script>bad()</script>", "3456789", "https://www.4d4y.com", floors)
        assertFalse("Print HTML 必须转义 script 标签", html.contains("<script>"))
        assertFalse("Print HTML 必须转义注入 img 标签", html.contains("<img src=x"))
        assertTrue(html.contains("&lt;script&gt;bad()&lt;/script&gt;"))
    }

    @Test
    fun threadExporter_writeShareMarkdownFile_createsFileAndPrunesOldEntries() {
        val tempRoot = java.nio.file.Files.createTempDirectory("hipda_export_test").toFile()
        try {
            val exportDir = java.io.File(tempRoot, ThreadExporter.SHARE_EXPORT_DIR_NAME).apply { mkdirs() }
            val now = 1_000_000_000L
            repeat(6) { idx ->
                val f = java.io.File(exportDir, "old_$idx.md")
                f.writeText("old $idx", Charsets.UTF_8)
                f.setLastModified(now - (idx + 1) * 1000L)
            }
            val written = ThreadExporter.writeShareMarkdownFile(
                cacheDir = tempRoot,
                fileName = "HiPDA-100-demo.md",
                markdown = "# Demo",
                nowMs = now,
            )
            assertTrue(written.exists())
            assertEquals("# Demo", written.readText(Charsets.UTF_8))
            val remaining = exportDir.listFiles()?.filter { it.isFile }.orEmpty()
            assertTrue("Expected at most 5 retained share files, got ${remaining.size}", remaining.size <= 5)
            assertTrue(remaining.any { it.name == "HiPDA-100-demo.md" })
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun formatRelativePostTime_formatsRecentYesterdayDaysMonthsAndYears() {
        val now = LocalDateTime.of(2026, 12, 25, 14, 30, 0)
        assertEquals("刚刚", formatRelativePostTime("2026-12-25 14:30", now = now))
        assertEquals("15分钟前", formatRelativePostTime("2026-12-25 14:15", now = now))
        assertEquals("4小时前", formatRelativePostTime("2026-12-25 10:20", now = now))
        assertEquals("昨天 09:05", formatRelativePostTime("2026-12-24 9:05", now = now))
        assertEquals("前天 21:40", formatRelativePostTime("2026-12-23 21:40", now = now))
        assertEquals("10天前", formatRelativePostTime("2026-12-15 12:00", now = now))
        assertEquals("3个月前", formatRelativePostTime("2026-9-20 08:00", now = now))
        assertEquals("2年前", formatRelativePostTime("2024-11-01 08:00", now = now))
        assertEquals("未知时间", formatRelativePostTime("未知时间", now = now))
    }

    @Test
    fun imageViewerGeometry_supportsUpward3DPokerCardFlickAndRespectsReducedMotion() {
        val upward = computeDragDismissMetrics(
            dragOffset = Offset(x = 120f, y = -240f),
            maxDragPx = 240f,
            reducedMotion = false,
        )
        assertEquals(0.86f, upward.scale, 0.001f)
        assertEquals(0.3f, upward.scrimAlpha, 0.001f)
        assertEquals(12f, upward.rotationX, 0.001f)
        assertEquals(4.5f, upward.rotationZ, 0.001f)

        val upwardReduced = computeDragDismissMetrics(
            dragOffset = Offset(x = 120f, y = -240f),
            maxDragPx = 240f,
            reducedMotion = true,
        )
        assertEquals(0f, upwardReduced.rotationX, 0.001f)
        assertEquals(0f, upwardReduced.rotationZ, 0.001f)

        assertTrue(shouldDismissOnRelease(dragOffsetYPx = -150f, velocityYPxPerSec = 0f, dismissDistancePx = 120f, dismissVelocityPxPerSec = 800f))
        assertTrue(shouldDismissOnRelease(dragOffsetYPx = -30f, velocityYPxPerSec = -950f, dismissDistancePx = 120f, dismissVelocityPxPerSec = 800f))
        assertTrue(isUpwardPokerFlickDismiss(dragOffsetYPx = -150f, velocityYPxPerSec = -200f, dismissDistancePx = 120f, dismissVelocityPxPerSec = 800f))
        assertFalse(isUpwardPokerFlickDismiss(dragOffsetYPx = 150f, velocityYPxPerSec = 900f, dismissDistancePx = 120f, dismissVelocityPxPerSec = 800f))
    }

    @Test
    fun v15Settings_persistAcrossDataStoreAndZeroMsStartupSnapshot() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val snapshotStore = StartupSettingsSnapshotStore(context)
        val dsFile = File(tempFolder.newFolder(), "v15_settings.preferences_pb")
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        try {
            val dataStore = PreferenceDataStoreFactory.create(
                corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
                scope = scope,
                produceFile = { dsFile },
            )
            val dataStoreRepo = DataStoreSettingsRepository(dataStore)
            val warmRepo = WarmSettingsRepository(dataStoreRepo, snapshotStore, scope)

            warmRepo.setEInkModeEnabled(true)
            warmRepo.setShowAvatars(false)
            assertTrue(dataStoreRepo.settings.first().showTodayInThreadList)
            warmRepo.setThreadListTime(ThreadListTime.CREATED)
            warmRepo.setShowTodayInThreadList(false)
            warmRepo.setLandscapeCompactThreePane(false)
            warmRepo.setScreenOrientation(ScreenOrientationMode.LANDSCAPE)
            warmRepo.setFloatingPagingEnabled(true)
            warmRepo.setFloatingControls(85, 65, 34)
            warmRepo.setReadingDividerStyle(ReadingDividerStyle.STRONG)
            warmRepo.setVolumeKeyPagingEnabled(true)
            warmRepo.setThreadLongPressAction(ThreadLongPressAction.LAST_PAGE)
            warmRepo.setHapticFeedbackLevel(HapticFeedbackLevel.LIGHT)
            warmRepo.setOpenLinksInApp(false)
            warmRepo.setVideoCardEnabled(false)
            warmRepo.setPostImageQuality(PostImageQuality.CLICK_TO_LOAD)

            val saved = dataStoreRepo.settings.first { it.postImageQuality == PostImageQuality.CLICK_TO_LOAD }
            assertTrue(saved.eInkModeEnabled)
            assertFalse(saved.showAvatars)
            assertEquals(ThreadListTime.CREATED, saved.threadListTime)
            assertFalse(saved.showTodayInThreadList)
            assertFalse(saved.landscapeCompactThreePane)
            assertEquals(ScreenOrientationMode.LANDSCAPE, saved.screenOrientation)
            assertTrue(saved.floatingPagingEnabled)
            assertEquals(85, saved.floatingControlScalePercent)
            assertEquals(65, saved.floatingControlTransparencyPercent)
            assertEquals(34, saved.threadToolbarGapDp)
            assertEquals(ReadingDividerStyle.STRONG, saved.readingDividerStyle)
            assertTrue(saved.volumeKeyPagingEnabled)
            assertEquals(ThreadLongPressAction.LAST_PAGE, saved.threadLongPressAction)
            assertEquals(HapticFeedbackLevel.LIGHT, saved.hapticFeedbackLevel)
            assertFalse(saved.openLinksInApp)
            assertFalse(saved.videoCardEnabled)
            assertEquals(PostImageQuality.CLICK_TO_LOAD, saved.postImageQuality)

            // 验证 0ms 冷启动快照同步落盘，新实例直接从磁盘 SharedPreferences 读取即可还原完整状态
            val coldStartImmediate = StartupSettingsSnapshotStore(context).read()
            assertEquals(saved.eInkModeEnabled, coldStartImmediate.eInkModeEnabled)
            assertEquals(saved.showAvatars, coldStartImmediate.showAvatars)
            assertEquals(saved.threadListTime, coldStartImmediate.threadListTime)
            assertFalse(coldStartImmediate.showTodayInThreadList)
            assertEquals(saved.landscapeCompactThreePane, coldStartImmediate.landscapeCompactThreePane)
            assertEquals(saved.screenOrientation, coldStartImmediate.screenOrientation)
            assertEquals(saved.floatingPagingEnabled, coldStartImmediate.floatingPagingEnabled)
            assertEquals(85, coldStartImmediate.floatingControlScalePercent)
            assertEquals(65, coldStartImmediate.floatingControlTransparencyPercent)
            assertEquals(34, coldStartImmediate.threadToolbarGapDp)
            assertEquals(ReadingDividerStyle.STRONG, coldStartImmediate.readingDividerStyle)
            assertEquals(saved.volumeKeyPagingEnabled, coldStartImmediate.volumeKeyPagingEnabled)
            assertEquals(saved.threadLongPressAction, coldStartImmediate.threadLongPressAction)
            assertEquals(saved.hapticFeedbackLevel, coldStartImmediate.hapticFeedbackLevel)
            assertEquals(saved.openLinksInApp, coldStartImmediate.openLinksInApp)
            assertEquals(saved.videoCardEnabled, coldStartImmediate.videoCardEnabled)
            assertEquals(saved.postImageQuality, coldStartImmediate.postImageQuality)
        } finally {
            scope.cancel()
            snapshotStore.write(AppSettings())
        }
    }

    @Test
    fun extractThreadGalleryItems_preservesThumbnailUrlUnderDefaultHighResMode() {
        val floor = PostFloor(
            postId = "5001",
            floor = 1,
            page = 1,
            uid = "1001",
            author = "Tester",
            avatarUrl = null,
            timePost = "2026-12-25 12:00",
            isWarned = false,
            postStatus = null,
            signature = null,
            poll = null,
            blocks = listOf(
                ContentBlock.Image(
                    fullUrl = "https://img02.4d4y.com/forum/attachments/day_1/photo.jpg",
                    thumbUrl = "https://img02.4d4y.com/forum/attachments/day_1/photo.thumb.jpg",
                    fileSizeBytes = 0L,
                ),
            ),
        )
        val items = net.jejer.hipda.feature.threaddetail.media.extractThreadGalleryItems(
            listOf(net.jejer.hipda.data.threaddetail.ThreadDetailFloorItem(floor = floor, isAuthorBlocked = false)),
        )
        assertEquals(1, items.size)
        assertEquals("https://img02.4d4y.com/forum/attachments/day_1/photo.jpg", items[0].url)
        assertEquals("https://img02.4d4y.com/forum/attachments/day_1/photo.thumb.jpg", items[0].thumbnailUrl)
    }
}
