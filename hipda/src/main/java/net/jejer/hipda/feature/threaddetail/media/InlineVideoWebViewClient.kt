package net.jejer.hipda.feature.threaddetail.media

import android.graphics.Bitmap
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import net.jejer.hipda.feature.common.SafeLinkPolicy
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

internal enum class VideoLoadState { Loading, Ready, Failed }

internal const val DIRECT_VIDEO_BASE = "https://localhost/"
internal const val DIRECT_VIDEO_READY = "hipda-video-ready"
internal const val DIRECT_VIDEO_FAILED = "hipda-video-failed"

internal fun directVideoHtml(url: String): String {
    val escaped = url.replace("&", "&amp;").replace("\"", "&quot;").replace("<", "&lt;").replace(">", "&gt;")
    return """
        <!DOCTYPE html><html><head><meta name="viewport" content="width=device-width,initial-scale=1">
        <meta name="referrer" content="no-referrer">
        <style>html,body{margin:0;padding:0;background:#000;height:100%}
        video{width:100%;height:100%;background:#000}</style></head>
        <body><video controls autoplay playsinline oncanplay="document.title='$DIRECT_VIDEO_READY'"
        onerror="document.title='$DIRECT_VIDEO_FAILED'" src="$escaped"></video></body></html>
    """.trimIndent()
}

/** 白名单来自本次解析生成的播放器 URL，不能切换平台、协议、端口或跳到同域的普通页面。 */
internal class InlineVideoWebViewClient(
    video: ParsedVideoLink,
    private val player: InlineVideoFullscreen,
    private val onOpenUrl: (String) -> Unit,
    private val onRendererGone: () -> Unit,
) : WebViewClient() {
    private val embed = video.embedUrl?.toHttpUrlOrNull()
    private val bilibili = video.platform == VideoPlatform.BILIBILI
    private val expectedBvid: String? = embed?.queryParameter("bvid")?.takeIf { it.isNotBlank() }
    private val expectedAid: String? = embed?.queryParameter("aid")?.takeIf { it.isNotBlank() }
        ?: if (bilibili) VideoLinkParser.extractBilibiliAid(video.originalUrl) else null
    private var mediaCheckId = 0

    internal fun isPlayerPageForTest(safeUrl: String): Boolean = isPlayerPage(safeUrl)

    private fun isPlayerPage(safeUrl: String): Boolean {
        val expected = embed ?: return false
        val url = safeUrl.toHttpUrlOrNull() ?: return false
        if (!url.isHttps || url.port != expected.port) return false
        val original = url.host == expected.host && url.encodedPath == expected.encodedPath
        if (!bilibili) return original
        // 官方外链页可能转到 mbplayer.html 并重排参数、追加跟踪参数或将 aid 转为 bvid。
        val mobile = url.host == "www.bilibili.com" && url.encodedPath == "/blackboard/webplayer/mbplayer.html"
        if (!original && !mobile) return false
        val targetBvid = url.queryParameter("bvid")
        val targetAid = url.queryParameter("aid")
        if (expectedBvid == null && expectedAid == null) return url.encodedQuery == expected.encodedQuery
        val bvidMatch = expectedBvid != null && targetBvid != null && targetBvid.equals(expectedBvid, ignoreCase = true)
        val aidMatch = expectedAid != null && targetAid != null && targetAid == expectedAid
        if (!bvidMatch && !aidMatch) return false
        val expectedPart = expected.queryParameter("p") ?: expected.queryParameter("page")
        val targetParts = (url.queryParameterValues("p") + url.queryParameterValues("page")).filterNotNull()
        if (expectedPart != null && targetParts.any { it != expectedPart }) return false
        return true
    }

    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
        if (player.isReleased || player.loadState == VideoLoadState.Failed) return true
        val safe = SafeLinkPolicy.sanitizeHttpUrl(request.url?.toString())
        // 子帧不会接管播放器，也不能借子帧启动外部界面。
        if (!request.isForMainFrame) return safe == null
        if (safe != null && isPlayerPage(safe)) return false
        if (safe != null && request.hasGesture() && !request.isRedirect) {
            player.exitFullscreen()
            onOpenUrl(safe)
        } else if (request.isRedirect && player.loadState == VideoLoadState.Loading) {
            player.markFailed()
        }
        return true
    }

    override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
        if (player.isReleased) return
        mediaCheckId++
        // POST 等主帧导航可能跳过 shouldOverrideUrlLoading。此处只终止越界页面，不触发外开。
        if (embed == null && url == DIRECT_VIDEO_BASE) return
        if (SafeLinkPolicy.sanitizeHttpUrl(url)?.let(::isPlayerPage) != true) {
            view.stopLoading()
            player.markFailed()
        }
    }

    override fun onPageFinished(view: WebView, url: String?) {
        // 直链文档加载完毕不代表媒体可播放，等待 video 的 canplay/error 事件。
        if (embed == null || SafeLinkPolicy.sanitizeHttpUrl(url)?.let(::isPlayerPage) != true) return
        if (bilibili) checkBilibiliMedia(view, ++mediaCheckId) else player.markReady()
    }

    private fun isCurrentCheck(id: Int) =
        id == mediaCheckId && !player.isReleased && player.loadState == VideoLoadState.Loading

    // 外链页加载完成时可能还没创建 video。只在已有的加载超时范围内检查，离开页面即停止。
    private fun checkBilibiliMedia(view: WebView, id: Int) {
        if (!isCurrentCheck(id)) return
        view.evaluateJavascript(BILIBILI_MEDIA_STATE) { result ->
            if (!isCurrentCheck(id)) return@evaluateJavascript
            when (result) {
                "1" -> player.markReady()
                "-1" -> player.markFailed()
                else -> view.postDelayed({ checkBilibiliMedia(view, id) }, 500L)
            }
        }
    }

    override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError?) {
        if (request.isForMainFrame) player.markFailed()
    }

    override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, errorResponse: WebResourceResponse) {
        if (request.isForMainFrame && errorResponse.statusCode >= 400) player.markFailed()
    }

    override fun onRenderProcessGone(view: WebView?, detail: RenderProcessGoneDetail?): Boolean {
        if (!player.isReleased) {
            player.release()
            onRendererGone()
        }
        return true
    }
}

// B 站接口拒绝访问时会播放 error.mp4，它也能触发 canplay。只读取媒体状态，不向网页暴露原生接口。
private const val BILIBILI_MEDIA_STATE = """
    (function () {
        var video = document.querySelector('video');
        if (!video) return 0;
        if (video.error || video.currentSrc.split('?')[0].endsWith('/bfs/static/player/media/error.mp4')) return -1;
        return video.readyState >= 2 ? 1 : 0;
    })()
"""
