package net.jejer.hipda.feature.threaddetail.media

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebSettings
import android.webkit.WebView
import android.widget.FrameLayout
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import net.jejer.hipda.R
import net.jejer.hipda.data.settings.PostImageQuality
import net.jejer.hipda.feature.common.SafeLinkPolicy
import net.jejer.hipda.feature.common.contentAccentOn
import net.jejer.hipda.feature.common.currentHiImageLoader
import net.jejer.hipda.ui.designsystem.HiEInkTokens
import net.jejer.hipda.ui.designsystem.HiShapeTokens
import net.jejer.hipda.ui.designsystem.HiTheme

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
    val embedUrl: String? = null,
    val directVideoUrl: String? = null,
    val coverUrl: String? = null,
    val appDeepLink: String? = null,
    val shortCode: String? = null,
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

    // 失败卡片仍可收起或复制链接，已不占用音量键。
    var hasActiveVideo by mutableStateOf(false)
        private set

    fun play(key: String) {
        activeKey = key
        hasActiveVideo = true
    }

    internal fun markFailed(key: String) {
        if (activeKey == key) hasActiveVideo = false
    }

    fun stop(key: String) {
        if (activeKey == key) stopAll()
    }

    fun stopAll() {
        activeKey = null
        hasActiveVideo = false
    }
}

val LocalActiveInlineVideoController = staticCompositionLocalOf { ActiveInlineVideoController() }

/**
 * 点击后才解析短链和创建播放器。番剧、直播和不支持内嵌的内容可从原链接打开。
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
    val canPlay = video.supportsInlinePlay || video.shortCode != null
    val expanded = canPlay && controller.activeKey == slotKey

    DisposableEffect(controller, slotKey) {
        onDispose {
            controller.stop(slotKey)
        }
    }

    val platformName = video.platform.brandName
    val title = remember(customLabel, platformName) {
        customLabel?.trim()?.takeUnless {
            it.isEmpty() || it == platformName || it.startsWith("http://", true) || it.startsWith("https://", true)
        }
    }
    val videoLabel = "$platformName · ${video.videoIdOrLabel}"

    val openNativeOrWeb: () -> Unit = {
        openVideoLink(context, video, onFallbackOpenUrl)
    }

    if (!expanded) {
        val imageQuality = LocalPostImageQuality.current
        val coverUrl = video.coverUrl?.takeIf { !eInkMode && imageQuality != PostImageQuality.CLICK_TO_LOAD }
        val border = if (eInkMode) {
            BorderStroke(1.dp, HiEInkTokens.WireframeBorder)
        } else {
            BorderStroke(0.5.dp, cs.outlineVariant.copy(alpha = 0.5f))
        }
        Surface(
            onClick = {
                if (canPlay) {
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
                    .heightIn(min = 64.dp)
                    .padding(horizontal = 10.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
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
                        text = title ?: platformName,
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Medium),
                        color = cs.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = if (title == null) video.videoIdOrLabel else videoLabel,
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                ShareCopyButton(video.originalUrl, video.platform.brandName)
                val actionBackground = if (eInkMode) HiEInkTokens.PaperWhite else cs.primary.copy(alpha = 0.12f)
                Surface(
                    shape = HiShapeTokens.Full,
                    color = actionBackground,
                    border = if (eInkMode) BorderStroke(0.75.dp, HiEInkTokens.InkBlack) else null,
                ) {
                    Text(
                        text = stringResource(
                            if (canPlay) R.string.thread_video_play_inline
                            else R.string.thread_video_open_external,
                        ),
                        style = MaterialTheme.typography.labelMedium,
                        color = cs.contentAccentOn(actionBackground, cs.surfaceContainerLow),
                        maxLines = 1,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                    )
                }
            }
        }
        return
    }

    var retryNonce by remember(video) { mutableIntStateOf(0) }
    // null 表示短链仍在解析。失败时保留原链接，避免把未知页面直接交给播放器。
    val target = if (video.shortCode == null) video else {
        var resolved by remember(video, retryNonce) { mutableStateOf<ParsedVideoLink?>(null) }
        LaunchedEffect(video, retryNonce) { resolved = BilibiliShortLink.resolve(video) ?: video }
        resolved
    }
    val player = target?.takeIf { it.supportsInlinePlay }?.let {
        key(it, retryNonce) {
            rememberInlineVideoPlayer(it, onFallbackOpenUrl) { controller.stop(slotKey) }
        }
    }
    val failed = target != null && (player == null || player.loadState == VideoLoadState.Failed)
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
                    text = title ?: videoLabel,
                    style = MaterialTheme.typography.labelMedium,
                    color = cs.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (!failed) {
                    ShareCopyButton(video.originalUrl, video.platform.brandName)
                    Text(
                        text = stringResource(R.string.thread_video_open_external),
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.contentAccentOn(cs.surfaceContainerHigh),
                        modifier = Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .clickable(role = Role.Button, onClick = openNativeOrWeb)
                            .padding(horizontal = 6.dp, vertical = 6.dp),
                    )
                    if (player != null) IconButton(
                        onClick = player::enterFullscreen,
                        modifier = Modifier.size(36.dp),
                    ) {
                        Icon(
                            imageVector = VideoFullscreenVectorIcon,
                            contentDescription = stringResource(R.string.thread_video_fullscreen),
                            tint = cs.onSurface,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
                IconButton(
                    onClick = { controller.stop(slotKey) },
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

            if (failed) {
                SideEffect { controller.markFailed(slotKey) }
                VideoFailurePanel(
                    video = video,
                    onRetry = if (target.supportsInlinePlay || video.shortCode != null) {
                        { retryNonce++ }
                    } else {
                        null
                    },
                    onOpen = {
                        val fallbackTarget = target.takeIf { it.originalUrl != video.originalUrl }
                        if (fallbackTarget != null) openVideoLink(context, fallbackTarget, onFallbackOpenUrl) else openNativeOrWeb()
                    },
                )
            } else {
                Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f), contentAlignment = Alignment.Center) {
                    if (player != null) key(player) {
                        AndroidView(factory = { player.inlineHost }, modifier = Modifier.fillMaxSize())
                    }
                    if (player == null || player.loadState == VideoLoadState.Loading) {
                        if (HiTheme.state.eInkMode) {
                            Text(stringResource(R.string.state_loading), style = MaterialTheme.typography.bodySmall, color = Color.White)
                        } else {
                            CircularProgressIndicator(modifier = Modifier.size(28.dp), color = Color.White)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun VideoFailurePanel(
    video: ParsedVideoLink,
    onRetry: (() -> Unit)?,
    onOpen: () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer)
            .heightIn(min = 120.dp).padding(12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            text = stringResource(R.string.thread_video_load_failed),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Center,
        )
        Row {
            if (onRetry != null) {
                TextButton(onClick = onRetry) { Text(stringResource(R.string.common_action_retry)) }
            }
            TextButton(onClick = onOpen) { Text(stringResource(R.string.thread_video_open_link)) }
            ShareCopyButton(video.originalUrl, video.platform.brandName, showText = true)
        }
    }
}

/** YouTube requires package Referer; Bilibili requires its own Referer so first cold playback succeeds. */
internal fun WebView.loadEmbed(video: ParsedVideoLink) {
    val url = video.embedUrl ?: return
    when (video.platform) {
        VideoPlatform.YOUTUBE -> loadUrl(url, mapOf("Referer" to "https://${context.packageName}/"))
        VideoPlatform.BILIBILI -> loadUrl(url, mapOf("Referer" to "https://www.bilibili.com/"))
        else -> loadUrl(url)
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun rememberInlineVideoPlayer(
    video: ParsedVideoLink,
    onOpenUrl: (String) -> Unit,
    onRendererGone: () -> Unit,
): InlineVideoFullscreen {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val latestOnRendererGone by rememberUpdatedState(onRendererGone)
    val latestOnOpenUrl by rememberUpdatedState(onOpenUrl)
    val player = remember(context, video) {
        val inlineHost = FrameLayout(context)
        val webView = WebView(context)
        val direct = video.directVideoUrl
        val fullscreen = InlineVideoFullscreen(inlineHost, webView, directVideo = direct != null)
        webView.apply {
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
            CookieManager.getInstance().apply {
                setAcceptCookie(true)
                setAcceptThirdPartyCookies(webView, true)
            }
            webViewClient = InlineVideoWebViewClient(
                video = video,
                player = fullscreen,
                onOpenUrl = { latestOnOpenUrl(it) },
                onRendererGone = { latestOnRendererGone() },
            )
            webChromeClient = fullscreen
            if (direct != null) {
                loadDataWithBaseURL(DIRECT_VIDEO_BASE, directVideoHtml(direct), "text/html", "UTF-8", null)
            } else {
                loadEmbed(video)
            }
        }
        inlineHost.addView(webView)
        fullscreen
    }

    DisposableEffect(player) {
        onDispose { player.release() }
    }
    if (player.loadState == VideoLoadState.Failed) return player
    // Do not leave an endless spinner when a WebView never delivers its terminal callback.
    if (player.loadState == VideoLoadState.Loading) LaunchedEffect(player) {
        kotlinx.coroutines.delay(20_000L)
        if (player.loadState == VideoLoadState.Loading) player.markFailed()
    }
    DisposableEffect(lifecycleOwner, player) {
        val observer = LifecycleEventObserver { _, event ->
            if (!player.isReleased) {
                when (event) {
                    Lifecycle.Event.ON_PAUSE -> player.webView.onPause()
                    Lifecycle.Event.ON_RESUME -> player.webView.onResume()
                    else -> Unit
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    return player
}

internal fun openVideoLink(context: Context, video: ParsedVideoLink, onFallbackOpenUrl: (String) -> Unit) {
    val original = SafeLinkPolicy.sanitizeHttpUrl(video.originalUrl) ?: return
    val targetPackage = when (video.platform) {
        VideoPlatform.BILIBILI -> "tv.danmaku.bili"
        VideoPlatform.YOUTUBE -> "com.google.android.youtube"
        else -> null
    }
    if (targetPackage != null) {
        val intent = Intent(Intent.ACTION_VIEW, (video.appDeepLink ?: original).toUri()).apply {
            setPackage(targetPackage)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        if (runCatching { context.startActivity(intent) }.isSuccess) return
    }
    onFallbackOpenUrl(original)
}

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
