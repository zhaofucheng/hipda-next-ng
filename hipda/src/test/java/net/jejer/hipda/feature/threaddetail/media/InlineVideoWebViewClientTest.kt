package net.jejer.hipda.feature.threaddetail.media

import android.app.Application
import android.content.ActivityNotFoundException
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import android.webkit.ValueCallback
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.widget.FrameLayout
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class InlineVideoWebViewClientTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private val opened = mutableListOf<String>()
    private var rendererGone = 0
    private lateinit var player: InlineVideoFullscreen
    private lateinit var client: InlineVideoWebViewClient
    private val webView get() = player.webView
    private val bili = "https://www.bilibili.com/video/BV1xx411c7mD?p=2&t=30"
    private val direct = "https://cdn.example.org/test.mp4?a=1&b=2"
    private val mediaChecks = mutableListOf<ValueCallback<String>>()

    private fun createPlayer(url: String): String {
        val video = requireNotNull(VideoLinkParser.parse(url))
        val host = FrameLayout(context)
        val view = object : WebView(context) {
            override fun evaluateJavascript(script: String, resultCallback: ValueCallback<String>?) {
                mediaChecks += requireNotNull(resultCallback)
            }
        }
        host.addView(view)
        player = InlineVideoFullscreen(host, view, video.directVideoUrl != null)
        client = InlineVideoWebViewClient(video, player, { opened.add(it) }, { rendererGone++ })
        return video.embedUrl ?: DIRECT_VIDEO_BASE
    }

    @After
    fun release() {
        if (::player.isInitialized) player.release()
    }

    @Test
    fun youtubeUsesActualPackageForRefererOnlyOnItsEmbedAndKeepsTheTimestamp() {
        val calls = mutableListOf<Pair<String, Map<String, String>>>()
        val playerView = object : WebView(context) {
            override fun loadUrl(url: String) { calls += url to emptyMap() }
            override fun loadUrl(url: String, additionalHttpHeaders: Map<String, String>) {
                calls += url to additionalHttpHeaders
            }
        }
        try {
            playerView.loadEmbed(requireNotNull(VideoLinkParser.parse("https://youtu.be/abcdefghijk?t=42")))
            playerView.loadEmbed(requireNotNull(VideoLinkParser.parse(bili)))
            playerView.loadEmbed(requireNotNull(VideoLinkParser.parse(direct)))
            assertEquals(2, calls.size)
            assertEquals("https://www.youtube-nocookie.com/embed/abcdefghijk?autoplay=1&playsinline=1&start=42", calls.first().first)
            assertEquals(mapOf("Referer" to "https://${context.packageName}/"), calls.first().second)
            assertEquals(mapOf("Referer" to "https://www.bilibili.com/"), calls.last().second)
        } finally {
            playerView.destroy()
        }
    }

    @Test
    fun failedPanelReleasesVolumeKeysAndLateFailureDoesNotAffectAnotherVideo() {
        val controller = ActiveInlineVideoController()
        controller.play("one")
        controller.markFailed("one")
        assertFalse(controller.hasActiveVideo)
        assertEquals("one", controller.activeKey)
        controller.play("two")
        controller.markFailed("one")
        controller.stop("one")
        assertTrue(controller.hasActiveVideo)
        controller.stop("two")
        assertFalse(controller.hasActiveVideo)
        assertNull(controller.activeKey)
    }

    @Test
    fun mainFrameHttpFailureWinsOverLatePageFinishedAndSubresourceErrorsDoNotFail() {
        val embed = createPlayer(bili)
        val response = WebResourceResponse("text/html", "utf-8", 404, "Not Found", emptyMap(), null)
        val subframe = request("https://cdn.example.org/logo.png", main = false)
        client.onReceivedHttpError(webView, subframe, response)
        client.onReceivedError(webView, subframe, null)
        player.onReceivedTitle(webView, DIRECT_VIDEO_FAILED)
        assertEquals(VideoLoadState.Loading, player.loadState)
        client.onReceivedHttpError(webView, request(embed), response)
        client.onPageFinished(webView, embed)
        assertEquals(VideoLoadState.Failed, player.loadState)
    }

    @Test
    fun mainFrameNetworkFailureCanArriveAfterPageFinished() {
        val embed = createPlayer(bili)
        client.onPageFinished(webView, embed)
        mediaChecks.single().onReceiveValue("1")
        assertEquals(VideoLoadState.Ready, player.loadState)
        client.onReceivedError(webView, request(embed), null)
        assertEquals(VideoLoadState.Failed, player.loadState)
    }

    @Test
    fun bilibiliPlayerPage_allowsMbplayerRedirectWithReorderedOrExtraParamsAndAidToBvid() {
        createPlayer("https://www.bilibili.com/video/av59285781/")
        val bv59285781 = VideoLinkParser.avToBv(59285781L)
        assertTrue(
            client.isPlayerPageForTest(
                "https://www.bilibili.com/blackboard/webplayer/mbplayer.html?autoplay=true&bvid=$bv59285781&danmaku=0&spm_id=1",
            ),
        )
        assertTrue(
            client.isPlayerPageForTest(
                "https://player.bilibili.com/player.html?aid=59285781&from=inline",
            ),
        )
        assertFalse(
            client.isPlayerPageForTest(
                "https://www.bilibili.com/blackboard/webplayer/mbplayer.html?bvid=BV1xx411c7mD",
            ),
        )
        assertFalse(
            client.isPlayerPageForTest(
                "https://www.bilibili.com/video/av59285781/",
            ),
        )
    }

    @Test
    fun directPageWaitsForMediaEventsAndCannotNavigateInPlace() {
        val base = createPlayer(direct)
        client.onPageStarted(webView, base, null)
        client.onPageFinished(webView, base)
        assertEquals(VideoLoadState.Loading, player.loadState)
        player.onReceivedTitle(webView, DIRECT_VIDEO_READY)
        assertEquals(VideoLoadState.Ready, player.loadState)
        assertTrue(client.shouldOverrideUrlLoading(webView, request(direct)))
        assertTrue(opened.isEmpty())
        player.onReceivedTitle(webView, DIRECT_VIDEO_FAILED)
        player.onReceivedTitle(webView, DIRECT_VIDEO_READY)
        assertEquals(VideoLoadState.Failed, player.loadState)

        val html = directVideoHtml(direct + "\"<test>")
        assertTrue(html.contains("onerror=\"document.title='$DIRECT_VIDEO_FAILED'\""))
        assertTrue(html.contains("oncanplay=\"document.title='$DIRECT_VIDEO_READY'\""))
        assertTrue(html.contains("a=1&amp;b=2&quot;&lt;test&gt;"))
    }

    @Test
    fun onlyCurrentHttpsPlayerPageStaysInlineAndOnlySafeMainFrameClicksOpenOutside() {
        val embed = createPlayer(bili)
        client.onPageFinished(webView, embed)
        mediaChecks.single().onReceiveValue("1")
        assertFalse(client.shouldOverrideUrlLoading(webView, request(embed)))
        assertFalse(client.shouldOverrideUrlLoading(webView, request("$embed#player")))
        for (url in listOf(
            "https://player.bilibili.com.evil.example/player.html",
            "https://player.bilibili.com:8443/player.html",
            "http://player.bilibili.com/player.html",
            "https://player.bilibili.com/other",
            "https://www.youtube-nocookie.com/embed/dQw4w9WgXcQ",
            "https://www.bilibili.com/",
        )) {
            assertTrue(client.shouldOverrideUrlLoading(webView, request(url)))
        }
        for (url in listOf("javascript:alert(1)", "intent://app", "file:///a", "https://user@example.org/")) {
            assertTrue(client.shouldOverrideUrlLoading(webView, request(url, gesture = true)))
        }
        val outside = "https://www.bilibili.com/video/av42?t=8"
        assertFalse(client.shouldOverrideUrlLoading(webView, request(outside, main = false, gesture = true)))
        assertTrue(client.shouldOverrideUrlLoading(webView, request(outside, gesture = true, redirect = true)))
        assertTrue(opened.isEmpty())
        assertTrue(client.shouldOverrideUrlLoading(webView, request(outside, gesture = true)))
        assertEquals(listOf(outside), opened)
        assertEquals(VideoLoadState.Ready, player.loadState)
    }

    @Test
    fun redirectedLoadingPageFailsWithoutLaunchingAnotherApp() {
        createPlayer(bili)
        assertTrue(client.shouldOverrideUrlLoading(webView, request("https://example.org/", redirect = true)))
        assertEquals(VideoLoadState.Failed, player.loadState)
        assertTrue(opened.isEmpty())
    }

    @Test
    fun unexpectedPageStartIsStoppedEvenIfNavigationCallbackWasSkipped() {
        createPlayer("https://www.acfun.cn/v/ac41234567")
        client.onPageStarted(webView, "https://www.acfun.cn/", null)
        assertEquals(VideoLoadState.Failed, player.loadState)
        assertTrue(opened.isEmpty())
    }

    @Test
    fun rendererGoneReleasesOnceAndIgnoresStaleCallbacks() {
        val embed = createPlayer("https://youtu.be/dQw4w9WgXcQ")
        assertTrue(client.onRenderProcessGone(webView, null))
        assertTrue(client.onRenderProcessGone(webView, null))
        assertTrue(player.isReleased)
        assertNull(webView.parent)
        assertEquals(1, rendererGone)
        client.onPageFinished(webView, embed)
        assertTrue(client.shouldOverrideUrlLoading(webView, request(bili, gesture = true)))
        assertTrue(opened.isEmpty())
        assertEquals(VideoLoadState.Loading, player.loadState)
    }

    @Test
    fun bilibiliShortLinkChecksOnlyTheCodeThenReusesTheInlinePlayer() = runBlocking {
        val short = requireNotNull(VideoLinkParser.parse("https://b23.tv/abc?p=2&t=30&share_token=private"))
        val requests = mutableListOf<String>()
        var location = "https://www.bilibili.com/video/BV1xx411c7mD/?p=4&share_token=discard"
        val http = OkHttpClient.Builder().followRedirects(false).addInterceptor { chain ->
            val request = chain.request()
            requests += request.url.toString()
            assertNull(request.header("Cookie"))
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(302).message("Found")
                .header("Location", location).body("".toResponseBody()).build()
        }.build()
        assertEquals(emptyList<String>(), requests)
        val resolved = requireNotNull(BilibiliShortLink.resolve(short, http))
        assertEquals(listOf("https://b23.tv/abc"), requests)
        assertEquals("https://player.bilibili.com/player.html?bvid=BV1xx411c7mD&danmaku=0&danmakuClosed=true&autoplay=true&p=4&t=30", resolved.embedUrl)
        val url = createPlayer(resolved.originalUrl)
        assertEquals(resolved.embedUrl, url)
        assertFalse(client.shouldOverrideUrlLoading(webView, request(url)))
        client.onPageFinished(webView, url)
        assertEquals(VideoLoadState.Loading, player.loadState)
        mediaChecks.single().onReceiveValue("1")
        assertEquals(VideoLoadState.Ready, player.loadState)
        for (unsupported in listOf("https://b23.tv/next", "https://bilibili.com.evil.org/video/BV1xx411c7mD",
            "http://www.bilibili.com/video/BV1xx411c7mD", "https://live.bilibili.com/456", "https://m.bilibili.com/read/cv12")) {
            location = unsupported
            assertNull(BilibiliShortLink.resolve(short, http))
        }
        assertEquals(List(6) { "https://b23.tv/abc" }, requests)
    }

    @Test
    fun bilibiliMobileHandoffKeepsTheSameVideoAndIgnoresStalePlayerCallbacks() {
        val embed = createPlayer("https://www.bilibili.com/video/BV18E2nzCEqM?p=1")
        val mobile = "https://www.bilibili.com/blackboard/webplayer/mbplayer.html?" + embed.substringAfter('?')
        client.onPageFinished(webView, embed)
        assertFalse(client.shouldOverrideUrlLoading(webView, request(mobile)))
        assertFalse(client.shouldOverrideUrlLoading(webView, request(mobile, redirect = true)))
        client.onPageStarted(webView, mobile, null)
        mediaChecks.single().onReceiveValue("1")
        assertEquals(VideoLoadState.Loading, player.loadState)
        for (other in listOf(
            mobile.replace("BV18E2nzCEqM", "BV1xx411c7mD"),
            mobile.replace("www.bilibili.com", "www.bilibili.com.example.org"),
            mobile.replace(".com/", ".com:8443/"),
            mobile.replace("https:", "http:"),
            mobile.replace("mbplayer.html", "other.html"),
            "$mobile&p=2",
        )) assertTrue(client.shouldOverrideUrlLoading(webView, request(other)))
        client.onPageFinished(webView, mobile)
        assertEquals(2, mediaChecks.size)
        mediaChecks.last().onReceiveValue("1")
        assertEquals(VideoLoadState.Ready, player.loadState)
        assertTrue(opened.isEmpty())
    }

    @Test
    fun releasedBilibiliPlayerIgnoresPendingMediaResultAndLaterPageEvents() {
        val embed = createPlayer(bili)
        client.onPageFinished(webView, embed)
        player.release()
        mediaChecks.single().onReceiveValue("1")
        client.onPageFinished(webView, embed)
        assertEquals(1, mediaChecks.size)
        assertEquals(VideoLoadState.Loading, player.loadState)
    }

    @Test
    fun bilibiliErrorClipShowsFailureInsteadOfReportingPlayback() {
        val embed = createPlayer(bili)
        client.onPageFinished(webView, embed)
        mediaChecks.single().onReceiveValue("-1")
        assertEquals(VideoLoadState.Failed, player.loadState)
        assertTrue(opened.isEmpty())
    }

    @Test
    fun shortLinkTargetsBilibiliAndFallsBackToOriginalOnlyIfLaunchFails() {
        val video = requireNotNull(VideoLinkParser.parse("https://b23.tv/abc?p=2&t=30"))
        var launched: Intent? = null
        var installed = true
        val launcher = object : ContextWrapper(context) {
            override fun startActivity(intent: Intent) {
                launched = intent
                if (!installed) throw ActivityNotFoundException()
            }
        }
        openVideoLink(launcher, video) { opened.add(it) }
        assertEquals(Intent.ACTION_VIEW, launched?.action)
        assertEquals("tv.danmaku.bili", launched?.getPackage())
        assertEquals(video.originalUrl, launched?.dataString)
        assertTrue(opened.isEmpty())
        installed = false
        openVideoLink(launcher, video) { opened.add(it) }
        assertEquals(listOf(video.originalUrl), opened)
    }

    private fun request(
        url: String,
        main: Boolean = true,
        gesture: Boolean = false,
        redirect: Boolean = false,
    ) = object : WebResourceRequest {
        override fun getUrl(): Uri = Uri.parse(url)
        override fun isForMainFrame(): Boolean = main
        override fun isRedirect(): Boolean = redirect
        override fun hasGesture(): Boolean = gesture
        override fun getMethod(): String = "GET"
        override fun getRequestHeaders(): MutableMap<String, String> = mutableMapOf()
    }
}
