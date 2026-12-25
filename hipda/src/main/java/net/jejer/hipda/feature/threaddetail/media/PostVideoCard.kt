package net.jejer.hipda.feature.threaddetail.media

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import androidx.core.net.toUri
import android.webkit.RenderProcessGoneDetail
import android.view.View
import android.view.ViewGroup
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import java.util.Locale
import net.jejer.hipda.R
import net.jejer.hipda.data.settings.PostImageQuality
import net.jejer.hipda.feature.common.SafeLinkPolicy
import net.jejer.hipda.feature.common.currentHiImageLoader
import net.jejer.hipda.ui.designsystem.HiEInkTokens
import net.jejer.hipda.ui.designsystem.HiShapeTokens
import net.jejer.hipda.ui.designsystem.HiTheme
import net.jejer.hipda.ui.designsystem.findComponentActivity
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

enum class VideoPlatform(
    val brandName: String,
    val brandColor: Color,
) {
    BILIBILI("哔哩哔哩", Color(0xFFFB7299)),
    YOUTUBE("YouTube", Color(0xFFFF0033)),
    ACFUN("AcFun", Color(0xFFFD4C5D)),
    DIRECT("视频直链", Color(0xFF0288D1)),
}

@Immutable
data class ParsedVideoLink(
    val platform: VideoPlatform,
    val originalUrl: String,
    val videoIdOrLabel: String,
    val embedUrl: String?,
    val directVideoUrl: String?,
    val coverUrl: String?,
    val appDeepLink: String?,
) {
    val supportsInlinePlay: Boolean
        get() = embedUrl != null || directVideoUrl != null
}

val LocalVideoCardEnabled = staticCompositionLocalOf { true }

/** 单一活跃视频实例协调器：保证全页同一时刻最多挂载 1 个播放器，且播放中暂停音量键翻页。 */
@Stable
class ActiveInlineVideoController {
    var activeKey by mutableStateOf<String?>(null)
        private set

    val hasActiveVideo: Boolean
        get() = activeKey != null

    fun play(key: String) {
        activeKey = key
    }

    fun stop(key: String) {
        if (activeKey == key) activeKey = null
    }

    fun stopAll() {
        activeKey = null
    }
}

val LocalActiveInlineVideoController = staticCompositionLocalOf { ActiveInlineVideoController() }

/**
 * 帖子正文视频链接解析器：
 * - 支持 B 站（`BV`/`av`/`b23.tv`）、YouTube（`watch`/`youtu.be`/`shorts`）、AcFun、直链视频（`.mp4`/`.m3u8`/`.webm`/`.mov`）原地播放；
 * - 抖音与小红书已统一交由 [ExternalShareParser] / [PostExternalShareCard] 解析展示。
 */
object VideoLinkParser {

    private val BILI_BV_REGEX = Regex("""(?i)\b(BV[0-9A-Za-z]{10})\b""")
    private val BILI_AV_REGEX = Regex("""(?i)/video/av(\d+)""")
    private val YT_ID_REGEX = Regex("""^[A-Za-z0-9_-]{11}$""")
    private val ACFUN_AC_REGEX = Regex("""(?i)/v/ac(\d+)""")
    private val DIRECT_EXTS = setOf("mp4", "m3u8", "webm", "mov")

    fun parse(rawUrl: String?): ParsedVideoLink? {
        val safeUrl = SafeLinkPolicy.sanitizeHttpUrl(rawUrl) ?: return null
        val httpUrl = safeUrl.toHttpUrlOrNull() ?: return null
        val host = httpUrl.host.lowercase(Locale.ROOT)
        val path = httpUrl.encodedPath

        // 1. Bilibili
        if (host == "bilibili.com" || host.endsWith(".bilibili.com")) {
            BILI_BV_REGEX.find(path)?.groupValues?.getOrNull(1)?.let { bvid ->
                return ParsedVideoLink(
                    platform = VideoPlatform.BILIBILI,
                    originalUrl = safeUrl,
                    videoIdOrLabel = bvid,
                    embedUrl = "https://player.bilibili.com/player.html?bvid=$bvid&high_quality=1&danmaku=0&autoplay=1",
                    directVideoUrl = null,
                    coverUrl = null,
                    appDeepLink = "bilibili://video/$bvid",
                )
            }
            BILI_AV_REGEX.find(path)?.groupValues?.getOrNull(1)?.let { aid ->
                return ParsedVideoLink(
                    platform = VideoPlatform.BILIBILI,
                    originalUrl = safeUrl,
                    videoIdOrLabel = "av$aid",
                    embedUrl = "https://player.bilibili.com/player.html?aid=$aid&high_quality=1&danmaku=0&autoplay=1",
                    directVideoUrl = null,
                    coverUrl = null,
                    appDeepLink = "bilibili://video/$aid",
                )
            }
        }
        if (host == "b23.tv" && path.length > 1) {
            val code = path.trim('/').substringBefore('/')
            if (code.isNotEmpty()) {
                return ParsedVideoLink(
                    platform = VideoPlatform.BILIBILI,
                    originalUrl = safeUrl,
                    videoIdOrLabel = "b23.tv/$code",
                    embedUrl = null,
                    directVideoUrl = null,
                    coverUrl = null,
                    appDeepLink = null,
                )
            }
        }

        // 2. YouTube
        if (host == "youtu.be") {
            val vid = path.trim('/').substringBefore('/').takeIf { YT_ID_REGEX.matches(it) }
            if (vid != null) return buildYouTubeLink(safeUrl, vid)
        }
        if (host == "youtube.com" || host.endsWith(".youtube.com")) {
            val queryVid = httpUrl.queryParameter("v")?.takeIf { YT_ID_REGEX.matches(it) }
            val pathVid = when {
                path.startsWith("/shorts/") -> path.removePrefix("/shorts/").substringBefore('/')
                path.startsWith("/embed/") -> path.removePrefix("/embed/").substringBefore('/')
                else -> null
            }?.takeIf { YT_ID_REGEX.matches(it) }
            val vid = queryVid ?: pathVid
            if (vid != null) return buildYouTubeLink(safeUrl, vid)
        }

        // 3. AcFun
        if (host == "acfun.cn" || host.endsWith(".acfun.cn")) {
            ACFUN_AC_REGEX.find(path)?.groupValues?.getOrNull(1)?.let { acid ->
                return ParsedVideoLink(
                    platform = VideoPlatform.ACFUN,
                    originalUrl = safeUrl,
                    videoIdOrLabel = "ac$acid",
                    embedUrl = "https://www.acfun.cn/player/ac$acid",
                    directVideoUrl = null,
                    coverUrl = null,
                    appDeepLink = null,
                )
            }
        }

        // 4. Direct video file
        val ext = path.substringAfterLast('.', "").lowercase(Locale.ROOT)
        if (ext in DIRECT_EXTS) {
            val fileName = path.substringAfterLast('/').ifBlank { safeUrl }
            return ParsedVideoLink(
                platform = VideoPlatform.DIRECT,
                originalUrl = safeUrl,
                videoIdOrLabel = fileName,
                embedUrl = null,
                directVideoUrl = safeUrl,
                coverUrl = null,
                appDeepLink = null,
            )
        }

        return null
    }

    private fun buildYouTubeLink(safeUrl: String, vid: String) = ParsedVideoLink(
        platform = VideoPlatform.YOUTUBE,
        originalUrl = safeUrl,
        videoIdOrLabel = vid,
        embedUrl = "https://www.youtube-nocookie.com/embed/$vid?autoplay=1&playsinline=1",
        directVideoUrl = null,
        coverUrl = "https://i.ytimg.com/vi/$vid/hqdefault.jpg",
        appDeepLink = "vnd.youtube:$vid",
    )
}

/**
 * 帖子内高颜值紧凑视频媒体卡片（拒绝未播放时撑开突兀大黑块）：
 * - 未播放态：`64dp` 高精致横向媒体条（无 WebView 实例，0 额外内存）；
 * - 播放态：平滑展开 `16:9` 原地播放器，支持一键横竖屏全屏与收起销毁；
 * - 抖音/小红书/短链：优先唤起对应客户端直达视频，未安装则回退应用内网页浏览。
 */
@Composable
fun PostVideoCard(
    video: ParsedVideoLink,
    slotKey: String,
    customLabel: String?,
    onFallbackOpenUrl: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val themeState = HiTheme.state
    val eInkMode = themeState.eInkMode
    val context = LocalContext.current
    val controller = LocalActiveInlineVideoController.current
    val isPlaying = video.supportsInlinePlay && controller.activeKey == slotKey
    var isFullscreen by remember(slotKey) { mutableStateOf(false) }

    DisposableEffect(slotKey) {
        onDispose {
            controller.stop(slotKey)
        }
    }

    val displayTitle = remember(customLabel, video) {
        val trimmed = customLabel?.trim().orEmpty()
        if (trimmed.isNotEmpty() && !trimmed.startsWith("http://", true) && !trimmed.startsWith("https://", true)) {
            trimmed
        } else {
            "${video.platform.brandName} · ${video.videoIdOrLabel}"
        }
    }

    val openNativeOrWeb: () -> Unit = {
        val openedApp = tryLaunchNativeVideoApp(context, video)
        if (!openedApp) {
            onFallbackOpenUrl(video.originalUrl)
        }
    }

    if (!isPlaying) {
        val imageQuality = LocalPostImageQuality.current
        val coverUrl = video.coverUrl?.takeIf { !eInkMode && imageQuality != PostImageQuality.CLICK_TO_LOAD }
        val border = if (eInkMode) {
            BorderStroke(1.dp, HiEInkTokens.WireframeBorder)
        } else {
            BorderStroke(0.5.dp, cs.outlineVariant.copy(alpha = 0.5f))
        }
        Surface(
            onClick = {
                if (video.supportsInlinePlay) {
                    controller.play(slotKey)
                } else {
                    openNativeOrWeb()
                }
            },
            shape = HiShapeTokens.Medium,
            color = if (eInkMode) HiEInkTokens.PaperWhite else cs.surfaceContainerLow,
            border = border,
            modifier = modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(64.dp)
                    .padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(HiShapeTokens.Small)
                        .background(
                            if (eInkMode) HiEInkTokens.PaperWhite
                            else video.platform.brandColor.copy(alpha = if (themeState.darkTheme) 0.24f else 0.14f),
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    if (coverUrl != null) {
                        AsyncImage(
                            model = remember(context, coverUrl) {
                                ImageRequest.Builder(context).data(coverUrl).size(160).build()
                            },
                            contentDescription = null,
                            imageLoader = currentHiImageLoader(),
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                        Box(
                            modifier = Modifier
                                .size(22.dp)
                                .clip(CircleShape)
                                .background(Color.Black.copy(alpha = 0.55f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(Icons.Rounded.PlayArrow, null, tint = Color.White, modifier = Modifier.size(16.dp))
                        }
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.PlayArrow,
                            contentDescription = null,
                            tint = if (eInkMode) HiEInkTokens.InkBlack else video.platform.brandColor,
                            modifier = Modifier.size(24.dp),
                        )
                    }
                }

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = displayTitle,
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Medium),
                        color = cs.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "${video.platform.brandName} · ${video.videoIdOrLabel}",
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                Surface(
                    shape = HiShapeTokens.Full,
                    color = if (eInkMode) HiEInkTokens.PaperWhite else cs.primary.copy(alpha = 0.12f),
                    border = if (eInkMode) BorderStroke(0.75.dp, HiEInkTokens.InkBlack) else null,
                ) {
                    Text(
                        text = stringResource(
                            if (video.supportsInlinePlay) R.string.thread_video_play_inline
                            else R.string.thread_video_open_external,
                        ),
                        style = MaterialTheme.typography.labelMedium,
                        color = cs.primary,
                        maxLines = 1,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                    )
                }
            }
        }
        return
    }

    // 原地播放展开态（16:9 圆角窗口 + 顶部工具条 + 单例 WebView 复用支持横竖屏全屏不断播）
    val sharedWebView = rememberSharedInlineVideoWebView(
        video = video,
        onRequestToggleFullscreen = { isFullscreen = !isFullscreen },
        onRendererGone = {
            isFullscreen = false
            controller.stop(slotKey)
        },
    )
    val playerCardBorder = if (eInkMode) BorderStroke(1.dp, HiEInkTokens.WireframeBorder) else null
    Surface(
        shape = HiShapeTokens.Medium,
        color = Color.Black,
        border = playerCardBorder,
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(cs.surfaceContainerHigh)
                    .padding(start = 12.dp, end = 4.dp, top = 2.dp, bottom = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = displayTitle,
                    style = MaterialTheme.typography.labelMedium,
                    color = cs.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = stringResource(R.string.thread_video_open_external),
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.primary,
                    modifier = Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .clickable(role = Role.Button, onClick = openNativeOrWeb)
                        .padding(horizontal = 6.dp, vertical = 6.dp),
                )
                IconButton(
                    onClick = { isFullscreen = true },
                    modifier = Modifier.size(36.dp),
                ) {
                    Icon(
                        imageVector = VideoFullscreenVectorIcon,
                        contentDescription = stringResource(R.string.thread_video_fullscreen),
                        tint = cs.onSurface,
                        modifier = Modifier.size(18.dp),
                    )
                }
                IconButton(
                    onClick = {
                        isFullscreen = false
                        controller.stop(slotKey)
                    },
                    modifier = Modifier.size(36.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = stringResource(R.string.thread_video_close),
                        tint = cs.onSurface,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }

            if (!isFullscreen) {
                SharedVideoWebViewHost(
                    webView = sharedWebView,
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(16f / 9f),
                )
            }
        }
    }

    if (isFullscreen) {
        val activity = context.findComponentActivity()
        DisposableEffect(activity) {
            val prevOrientation = activity?.requestedOrientation
            activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            onDispose {
                if (prevOrientation != null && !activity.isChangingConfigurations) {
                    activity.requestedOrientation = prevOrientation
                }
            }
        }
        Dialog(
            onDismissRequest = { isFullscreen = false },
            properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black),
            ) {
                SharedVideoWebViewHost(
                    webView = sharedWebView,
                    modifier = Modifier.fillMaxSize(),
                )
                IconButton(
                    onClick = { isFullscreen = false },
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(16.dp)
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.55f)),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = stringResource(R.string.thread_detail_action_close),
                        tint = Color.White,
                    )
                }
            }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun rememberSharedInlineVideoWebView(
    video: ParsedVideoLink,
    onRequestToggleFullscreen: () -> Unit,
    onRendererGone: () -> Unit,
): WebView {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val latestOnToggleFullscreen = androidx.compose.runtime.rememberUpdatedState(onRequestToggleFullscreen)
    val latestOnRendererGone = androidx.compose.runtime.rememberUpdatedState(onRendererGone)

    val webView = remember(context, video.originalUrl, video.directVideoUrl, video.embedUrl) {
        WebView(context).apply {
            setBackgroundColor(android.graphics.Color.BLACK)
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                mediaPlaybackRequiresUserGesture = false
                allowFileAccess = false
                allowContentAccess = false
                mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            }
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                    val url = request.url?.toString().orEmpty()
                    return SafeLinkPolicy.sanitizeHttpUrl(url) == null
                }

                override fun onRenderProcessGone(view: WebView?, detail: RenderProcessGoneDetail?): Boolean {
                    latestOnRendererGone.value()
                    return true
                }
            }
            webChromeClient = object : WebChromeClient() {
                override fun onShowCustomView(view: View?, callback: CustomViewCallback?) {
                    callback?.onCustomViewHidden()
                    latestOnToggleFullscreen.value()
                }
            }
            val direct = video.directVideoUrl
            val embed = video.embedUrl
            when {
                direct != null -> {
                    val escaped = escapeHtmlAttr(direct)
                    val html = """
                        <!DOCTYPE html><html><head><meta name="viewport" content="width=device-width,initial-scale=1">
                        <style>html,body{margin:0;padding:0;background:#000;height:100%;display:flex;align-items:center;justify-content:center;}
                        video{width:100%;height:100%;max-height:100%;background:#000;}</style></head>
                        <body><video controls autoplay playsinline src="$escaped"></video></body></html>
                    """.trimIndent()
                    loadDataWithBaseURL("https://localhost/", html, "text/html", "UTF-8", null)
                }
                embed != null -> loadUrl(embed)
            }
        }
    }

    DisposableEffect(lifecycleOwner, webView) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> runCatching { webView.onPause() }
                Lifecycle.Event.ON_RESUME -> runCatching { webView.onResume() }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    DisposableEffect(webView) {
        onDispose {
            runCatching {
                webView.stopLoading()
                webView.loadUrl("about:blank")
                (webView.parent as? ViewGroup)?.removeView(webView)
                webView.destroy()
            }
        }
    }

    return webView
}

@Composable
private fun SharedVideoWebViewHost(
    webView: WebView,
    modifier: Modifier = Modifier,
) {
    AndroidView(
        modifier = modifier,
        factory = {
            (webView.parent as? ViewGroup)?.removeView(webView)
            webView
        },
        onRelease = { view ->
            (view.parent as? ViewGroup)?.removeView(view)
        },
    )
}

private fun tryLaunchNativeVideoApp(context: Context, video: ParsedVideoLink): Boolean {
    video.appDeepLink?.let { deep ->
        val intent = Intent(Intent.ACTION_VIEW, deep.toUri()).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        if (runCatching { context.startActivity(intent); true }.getOrDefault(false)) {
            return true
        }
    }
    return false
}

private fun escapeHtmlAttr(raw: String): String = raw
    .replace("&", "&amp;")
    .replace("\"", "&quot;")
    .replace("<", "&lt;")
    .replace(">", "&gt;")

private val VideoFullscreenVectorIcon: ImageVector by lazy {
    ImageVector.Builder("PostVideo.Fullscreen", 24.dp, 24.dp, 24f, 24f).apply {
        path(stroke = SolidColor(Color.Black), strokeLineWidth = 2f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
            moveTo(4f, 9f); verticalLineTo(4f); horizontalLineTo(9f)
            moveTo(15f, 4f); horizontalLineTo(20f); verticalLineTo(9f)
            moveTo(20f, 15f); verticalLineTo(20f); horizontalLineTo(15f)
            moveTo(9f, 20f); horizontalLineTo(4f); verticalLineTo(15f)
        }
    }.build()
}
