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

    private fun isPlayerPage(safeUrl: String): Boolean {
        val expected = embed ?: return false
        val url = safeUrl.toHttpUrlOrNull() ?: return false
        return url.isHttps && url.host == expected.host && url.port == expected.port &&
            url.encodedPath == expected.encodedPath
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
        // POST 等主帧导航可能跳过 shouldOverrideUrlLoading。此处只终止越界页面，不触发外开。
        if (embed == null && url == DIRECT_VIDEO_BASE) return
        if (SafeLinkPolicy.sanitizeHttpUrl(url)?.let(::isPlayerPage) != true) {
            view.stopLoading()
            player.markFailed()
        }
    }

    override fun onPageFinished(view: WebView, url: String?) {
        // 直链文档加载完毕不代表媒体可播放，等待 video 的 canplay/error 事件。
        if (embed != null && SafeLinkPolicy.sanitizeHttpUrl(url)?.let(::isPlayerPage) == true) {
            player.markReady()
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
