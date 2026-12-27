package net.jejer.hipda.feature.threaddetail.media

import android.content.Context
import android.net.ConnectivityManager
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import net.jejer.hipda.data.settings.PostImageQuality
import net.jejer.hipda.feature.common.SafeLinkPolicy
import net.jejer.hipda.parser.threaddetail.ContentBlock

/**
 * 帖子图片 URL 严格 scheme 白名单（闭合 `R-E2a R2-S1` + 界面卡安全条款）。
 *
 * 仅放行经 `OkHttp HttpUrl` 校验且含非空 host 的 `http` / `https` 地址；
 * 拒绝 `file:`、`content:`、`javascript:`、`intent:`、`data:`、`mailto:`、无 scheme、协议相对路径、
 * 前后空白及任意 ISO 控制字符。
 */
fun sanitizeImageUrl(rawUrl: String?): String? = SafeLinkPolicy.sanitizeHttpUrl(rawUrl)

/** 已校验的地址。看图优先原图，高清模式下 [fallbackUrl] 是与原图不同的缩略图。 */
@Immutable
data class ResolvedImageUrls(
    val displayUrl: String,
    val viewerUrl: String,
    val fallbackUrl: String? = null,
)

/** 全局帖内图片清晰度策略（默认全网渐进高清，由 `NextAppRoot` 下发，保持 `PostImageBlock` 5 参签名不变）。 */
val LocalPostImageQuality = staticCompositionLocalOf { PostImageQuality.HIGH_PROGRESSIVE }

/** 解析并校验 [ContentBlock.Image] 的显示地址、看图原图地址与兜底/预览地址；均不合法时返回 `null`。 */
fun resolveImageUrls(
    image: ContentBlock.Image,
    preferHighRes: Boolean = true,
): ResolvedImageUrls? {
    val safeThumb = sanitizeImageUrl(image.thumbUrl)
    val safeFull = sanitizeImageUrl(image.fullUrl)
    val viewer = safeFull ?: safeThumb ?: return null
    val display = if (preferHighRes) viewer else safeThumb ?: viewer
    val fallback = (if (preferHighRes) safeThumb else safeFull)?.takeIf { it != display }
    return ResolvedImageUrls(displayUrl = display, viewerUrl = viewer, fallbackUrl = fallback)
}

/** 帖子图片加载策略。 */
enum class ImageLoadMode {
    AutoLoad,
    ClickToLoad,
}

/** 自动流量节省判定：仅当系统“流量节省程序”开启且当前为计费网络时切点击加载，其余默认自动加载。 */
object ImageLoadingPolicy {
    fun resolveLoadMode(isMetered: Boolean, isDataSaverEnabled: Boolean): ImageLoadMode =
        if (isMetered && isDataSaverEnabled) ImageLoadMode.ClickToLoad else ImageLoadMode.AutoLoad

    fun isMeteredNetwork(context: Context): Boolean {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return false
        return runCatching { cm.isActiveNetworkMetered }.getOrDefault(false)
    }

    fun shouldLoadHighRes(context: Context, quality: PostImageQuality): Boolean = when (quality) {
        PostImageQuality.HIGH_PROGRESSIVE -> true
        PostImageQuality.WIFI_ONLY_HIGH -> !isMeteredNetwork(context)
        PostImageQuality.THUMB_ONLY -> false
        PostImageQuality.CLICK_TO_LOAD -> false
    }

    fun resolveForContext(
        context: Context,
        quality: PostImageQuality = PostImageQuality.HIGH_PROGRESSIVE,
    ): ImageLoadMode {
        if (quality == PostImageQuality.CLICK_TO_LOAD) return ImageLoadMode.ClickToLoad
        return resolveForNetwork(context, isMeteredNetwork(context))
    }

    internal fun resolveForNetwork(context: Context, isMetered: Boolean): ImageLoadMode {
        if (!isMetered) return ImageLoadMode.AutoLoad
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return ImageLoadMode.AutoLoad
        val dataSaver = runCatching {
            cm.restrictBackgroundStatus == ConnectivityManager.RESTRICT_BACKGROUND_STATUS_ENABLED
        }.getOrDefault(false)
        return resolveLoadMode(isMetered = isMetered, isDataSaverEnabled = dataSaver)
    }
}
