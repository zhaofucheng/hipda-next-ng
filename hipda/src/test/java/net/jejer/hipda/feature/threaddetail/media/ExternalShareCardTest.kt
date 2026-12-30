package net.jejer.hipda.feature.threaddetail.media

import android.app.Application
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import net.jejer.hipda.parser.threaddetail.InlineSpan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class ExternalShareCardTest {
    @Test
    fun recognizesOnlySpecificShareRoutesAndPreservesParameters() {
        val cases = mapOf(
            "https://item.jd.com/10001234.html?utm_source=app" to ExternalSharePlatform.JD,
            "https://item.m.jd.com/product/10001234.html" to ExternalSharePlatform.JD,
            "https://3.cn/-abC123" to ExternalSharePlatform.JD,
            "https://u.jd.com/aB_123" to ExternalSharePlatform.JD,
            "https://post.smzdm.com/p/179114/" to ExternalSharePlatform.SMZDM,
            "https://post.m.smzdm.com/p/a5pzr743/" to ExternalSharePlatform.SMZDM,
            "https://post.smzdm.com/talk/p/a0x6dp6w/" to ExternalSharePlatform.SMZDM,
            "https://wiki.smzdm.com/p/e5r6r6o/" to ExternalSharePlatform.SMZDM,
            "https://test.smzdm.com/p/12208/" to ExternalSharePlatform.SMZDM,
            "https://yangkeduo.com/goods.html?goods_id=123" to ExternalSharePlatform.PINDUODUO,
            "https://mobile.yangkeduo.com/goods2.html?ps=aBc_12&from=app" to ExternalSharePlatform.PINDUODUO,
            "https://pinduoduo.com/goods.html?from=app&goods_id=456" to ExternalSharePlatform.PINDUODUO,
            "https://p.pinduoduo.com/abCD_123" to ExternalSharePlatform.PINDUODUO,
            "https://weibo.com/12345/Abc9Yz" to ExternalSharePlatform.WEIBO,
            "https://m.weibo.cn/status/Abc9Yz?from=page" to ExternalSharePlatform.WEIBO,
            "https://m.weibo.cn/detail/123456" to ExternalSharePlatform.WEIBO,
            "https://zhihu.com/question/100" to ExternalSharePlatform.ZHIHU,
            "https://www.zhihu.com/question/100/answer/200?utm_id=abc" to ExternalSharePlatform.ZHIHU,
            "https://zhuanlan.zhihu.com/p/300" to ExternalSharePlatform.ZHIHU,
            "https://www.xiaohongshu.com/notes/ab123?xsec_token=x%2By==" to ExternalSharePlatform.XIAOHONGSHU,
        )
        for ((url, platform) in cases) {
            val share = ExternalShareParser.parseText("看看($url)，后文。").single()
            assertEquals(url, platform, share.platform)
            assertEquals(url, share.targetUrl)
            assertNull(share.appDeepLink)
        }
    }

    @Test
    fun ignoresHomepagesSimilarHostsAndMissingOrUnrelatedPaths() {
        val urls = listOf(
            "https://item.jd.com/", "https://u.jd.com/?from=app", "https://3.cn/",
            "https://item.jd.com/help", "https://item.jd.com/123.html.extra",
            "https://item.jd.com.example.org/123.html", "https://notitem.jd.com/123.html",
            "https://item.jd.com@other.com/123.html", "https://user@item.jd.com/123.html",
            "https://smzdm.com/", "https://www.smzdm.com/p/", "https://m.smzdm.com/p/help/",
            "https://www.smzdm.com/p/123/extra", "https://www.smzdm.com/p/123.html",
            "https://www.smzdm.com:8181/p/123/", "https://item.jd.com:8181/123.html",
            "https://smzdm.com.evil.test/p/123/", "https://other.com@www.smzdm.com/p/123/",
            "https://go.smzdm.com/123/", "https://post.smzdm.com/settings/", "https://search.smzdm.com/?s=x",
            "smzdm://youhui/123", "https://www.smzdm.com/p/123%2F456/",
            "https://mobile.yangkeduo.com/", "https://pinduoduo.com/?goods_id=123",
            "https://notyangkeduo.com/goods.html?goods_id=123",
            "https://yangkeduo.com/help?goods_id=123", "https://yangkeduo.com/goods.html?goods_id=",
            "https://pinduoduo.com/goods.html?goods_id=abc", "https://p.pinduoduo.com/",
            "https://weibo.com/", "https://weibo.com/u/123", "https://weibo.com/123",
            "https://m.weibo.cn/status/", "https://m.weibo.cn.example.org/detail/123",
            "https://www.zhihu.com/", "https://www.zhihu.com/question/", "https://zhihu.com/people/123",
            "https://notzhihu.com/question/123", "https://zhuanlan.zhihu.com/p/abc",
            "https://www.xiaohongshu.com/notes/", "https://notxiaohongshu.com/notes/123",
            "https://item.taobao.com/", "https://goofish.com/?from=app", "https://hongguo.com/",
        )
        for (url in urls) assertTrue(url, ExternalShareParser.parseText(url).isEmpty())
    }

    @Test
    fun smzdmDealUsesPackageBoundDeepLinkAndPreservesOriginalOnDenial() {
        val app = ApplicationProvider.getApplicationContext<Context>()
        val attempts = mutableListOf<Intent>()
        var denied = false
        val context = object : ContextWrapper(app) {
            override fun startActivity(intent: Intent) {
                attempts += intent
                if (denied) throw SecurityException()
            }
        }
        val url = "https://www.smzdm.com/p/123456789/?zdm_ss=Android_1&from=share#comments"
        val share = ExternalShareParser.extractFromSpans(listOf(
            InlineSpan.Link("【什么值得买】 今日好价", url),
        )).single()
        assertEquals(ExternalSharePlatform.SMZDM, share.platform)
        assertEquals("今日好价", share.title)
        assertEquals(url, share.targetUrl)
        for (link in listOf(url, "http://m.smzdm.com/p/123456789", "https://smzdm.com/p/123456789/")) {
            assertEquals("smzdm://youhui/123456789", ExternalShareParser.parseText("($link)。").single().appDeepLink)
        }
        assertEquals(ExternalShareLaunchOutcome.OPENED_DIRECT, launchExternalShare(context, share) { error("已直达") })
        assertEquals("com.smzdm.client.android", attempts.single().`package`)
        assertEquals("smzdm://youhui/123456789", attempts.single().dataString)
        denied = true
        val web = mutableListOf<String>()
        assertEquals(ExternalShareLaunchOutcome.FALLBACK_WEB, launchExternalShare(context, share) { web += it })
        assertEquals(listOf(url), web)
        assertEquals(2, attempts.size)
    }

    @Test
    fun plainTextAndSpansKeepBalancedQueryAndDeduplicateCanonicalUrls() {
        val url = "https://www.zhihu.com/question/123?ref=a,b;c&tag=foo(bar)"
        val upper = url.replace("www.zhihu.com", "WWW.ZHIHU.COM")
        val raw = "【知乎】 实测   记录 $upper。"
        val share = ExternalShareParser.parseText(raw).single()
        assertEquals(url, share.targetUrl)
        assertEquals("实测 记录", share.title)
        assertEquals(raw, share.shareText)
        val spans = listOf(
            InlineSpan.Plain("($upper)."),
            InlineSpan.Link("回答", url),
            InlineSpan.LineBreak,
            InlineSpan.Link("商品", "https://item.jd.com/123.html"),
        )
        val shares = ExternalShareParser.extractFromSpans(spans, excludedUrls = setOf("https://item.jd.com/123.html"))
        assertEquals(url, shares.single().targetUrl)
    }

    @Test
    fun explicitHrefKeepsTrailingPunctuationAndIgnoresLabelAndAdjacentText() {
        val url = "https://www.zhihu.com/question/123?ref=ok!"
        val shares = ExternalShareParser.extractFromSpans(listOf(
            InlineSpan.Link("https://item.jd.com/123.html", url),
            InlineSpan.Plain("abc"),
        ))
        assertEquals(url, shares.single().targetUrl)
        assertEquals(ExternalSharePlatform.ZHIHU, shares.single().platform)
    }

    @Test
    fun legacySharedShortLinksAndTaobaoItemStillUseTheirOriginalActions() {
        val text = "【闲鱼】https://m.tb.cn/h.gXYZ123?tk=ab12「九成新手机」打开闲鱼App"
        val idleFish = ExternalShareParser.parseText(text).single()
        assertEquals(ExternalSharePlatform.XIANYU, idleFish.platform)
        assertEquals("九成新手机", idleFish.title)
        assertEquals("https://m.tb.cn/h.gXYZ123?tk=ab12", idleFish.targetUrl)
        val taobao = ExternalShareParser.parseText("https://item.taobao.com/item.htm?id=12345678").single()
        assertEquals("taobao://item.taobao.com/item.htm?id=12345678", taobao.appDeepLink)
        assertEquals(
            ExternalSharePlatform.HONGGUO,
            ExternalShareParser.parseText("【红果短剧】\nhttps://v.douyin.com/Abcd/").single().platform,
        )
    }

    @Test
    fun directLaunchTargetsThePackageAndFallsBackToWebWithoutCopying() {
        val app = ApplicationProvider.getApplicationContext<Context>()
        val clipboard = checkNotNull(app.getSystemService(ClipboardManager::class.java))
        clipboard.setPrimaryClip(ClipData.newPlainText("原标签", "原内容"))
        val attempts = mutableListOf<Intent>()
        val context = object : ContextWrapper(app) {
            override fun startActivity(intent: Intent) {
                attempts.add(intent)
                throw ActivityNotFoundException()
            }
        }
        for ((url, pkg) in listOf(
            "https://item.jd.com/123.html" to "com.jingdong.app.mall",
            "https://post.smzdm.com/talk/p/a0x6dp6w/" to "com.smzdm.client.android",
            "https://yangkeduo.com/goods.html?goods_id=123" to "com.xunmeng.pinduoduo",
            "https://m.weibo.cn/detail/123" to "com.sina.weibo",
            "https://zhihu.com/question/123" to "com.zhihu.android",
        )) {
            attempts.clear()
            val web = mutableListOf<String>()
            val share = ExternalShareParser.parseText(url).single()
            val outcome = launchExternalShare(context, share) { web.add(it) }
            assertEquals(ExternalShareLaunchOutcome.FALLBACK_WEB, outcome)
            assertEquals(listOf(url), web)
            assertEquals(Intent.ACTION_VIEW, attempts.single().action)
            assertEquals(pkg, attempts.single().`package`)
            assertEquals(url, attempts.single().dataString)
            assertEquals("原内容", clipboard.primaryClip?.getItemAt(0)?.text.toString())
        }
    }

    @Test
    fun pureCodeKeepsClipboardLabelAndDoesNotReportSuccessWhenCopyFails() {
        val app = ApplicationProvider.getApplicationContext<Context>()
        val clipboard = checkNotNull(app.getSystemService(ClipboardManager::class.java))
        val text = "【闲鱼】7.0￥AbCd1234EfG￥ 打开闲鱼"
        val share = ExternalShareParser.parseText(text).single()
        val outcome = launchExternalShare(app, share) { error("纯口令没有网页") }
        assertEquals(ExternalShareLaunchOutcome.COPIED_ONLY, outcome)
        assertEquals("闲鱼", clipboard.primaryClip?.description?.label.toString())
        assertEquals(text, clipboard.primaryClip?.getItemAt(0)?.text.toString())
        val failed = launchExternalShare(app, share.copy(shareText = "")) { error("纯口令没有网页") }
        assertEquals(ExternalShareLaunchOutcome.COPY_FAILED, failed)
    }
}
