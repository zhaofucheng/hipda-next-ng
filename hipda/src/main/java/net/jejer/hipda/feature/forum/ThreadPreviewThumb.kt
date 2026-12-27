package net.jejer.hipda.feature.forum

import android.content.Context
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.compose.asPainter
import coil3.memory.MemoryCache
import coil3.request.ImageRequest
import coil3.size.Dimension
import coil3.size.Precision
import coil3.size.Scale
import net.jejer.hipda.data.threaddetail.DigestThumbImage
import net.jejer.hipda.data.threaddetail.ThreadPreviewDigest
import net.jejer.hipda.data.threaddetail.MAX_DIGEST_THUMBS
import net.jejer.hipda.feature.common.currentHiImageLoader
import net.jejer.hipda.feature.common.previewThumbMemoryKey
import net.jejer.hipda.feature.threaddetail.media.ImageLoadMode
import net.jejer.hipda.feature.threaddetail.media.ImageLoadingPolicy
import net.jejer.hipda.feature.threaddetail.media.LocalPostImageQuality
import net.jejer.hipda.ui.designsystem.HiEInkTokens
import net.jejer.hipda.ui.designsystem.HiShapeTokens
import net.jejer.hipda.ui.designsystem.HiTheme

private const val PREVIEW_THUMB_DECODE_PX = 240

internal fun previewThumbRequest(context: Context, url: String) = ImageRequest.Builder(context)
    .data(url)
    .memoryCacheKey(previewThumbMemoryKey(url))
    .diskCacheKey(url)
    .size(Dimension.Pixels(PREVIEW_THUMB_DECODE_PX), Dimension.Pixels(PREVIEW_THUMB_DECODE_PX))
    .scale(Scale.FIT)
    .precision(Precision.INEXACT)
    .build()

/** 摘要展开时由可见行加载。仅为最靠近屏幕中心的三个候选帖预热，每帖至多一张真缩略图。 */
internal fun warmThumbnail(index: Int, digest: ThreadPreviewDigest?, expanded: Boolean, metered: Boolean): DigestThumbImage? {
    if (expanded || metered || index !in 0..2) return null
    return digest?.thumbImages?.firstOrNull { it.hasThumbnail && it.thumbUrl != it.viewerUrl }
}

@Composable
internal fun rememberPreviewImages(images: List<DigestThumbImage>): List<DigestThumbImage> {
    val context = LocalContext.current
    val quality = LocalPostImageQuality.current
    return remember(context, quality, images) {
        if (images.isEmpty() || ImageLoadingPolicy.resolveForContext(context, quality) == ImageLoadMode.ClickToLoad) {
            emptyList()
        } else {
            autoPreviewImages(images, allowFull = ImageLoadingPolicy.shouldLoadHighRes(context, quality))
        }
    }
}

/** 省流时既不拿原图代替缺失的缩略图，也不在缩略图出错时偷偷请求原图。 */
internal fun autoPreviewImages(images: List<DigestThumbImage>, allowFull: Boolean): List<DigestThumbImage> {
    if (allowFull) return images.take(MAX_DIGEST_THUMBS)
    return images.asSequence().filter { it.hasThumbnail }.take(MAX_DIGEST_THUMBS)
        .map { it.copy(fallbackUrl = null) }.toList()
}

private val BrokenImagePlaceholderIcon: ImageVector by lazy {
    ImageVector.Builder("ThreadPreview.BrokenImage", 24.dp, 24.dp, 24f, 24f).apply {
        path(fill = SolidColor(Color.Black)) {
            moveTo(21f, 5f); verticalLineTo(19f)
            curveTo(21f, 20.1f, 20.1f, 21f, 19f, 21f); horizontalLineTo(5f)
            curveTo(3.9f, 21f, 3f, 20.1f, 3f, 19f); verticalLineTo(5f)
            curveTo(3f, 3.9f, 3.9f, 3f, 5f, 3f); horizontalLineTo(19f)
            curveTo(20.1f, 3f, 21f, 3.9f, 21f, 5f); close()
            moveTo(19f, 5f); horizontalLineTo(5f); verticalLineTo(19f); horizontalLineTo(19f); verticalLineTo(5f); close()
            moveTo(14.14f, 11.86f); lineTo(11.14f, 15.73f); lineTo(9f, 13.14f)
            lineTo(6f, 17f); horizontalLineTo(18f); lineTo(14.14f, 11.86f); close()
        }
    }.build()
}

/**
 * 列表展开摘要与长按速览共用的缩略图组件：
 * - 固定 `240px`、`Precision.INEXACT`、`Scale.FIT` 与统一 `memoryCacheKey` / `diskCacheKey`，让两处复用同一份 Coil 缓存；
 * - 缩略图加载失败时仅在当前网络和用户设置允许时回退原图一次。
 */
@Composable
internal fun ThreadPreviewThumb(
    image: DigestThumbImage,
    modifier: Modifier = Modifier,
    contentDescription: String? = null,
    onClick: (() -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    val eInkMode = HiTheme.state.eInkMode
    val context = LocalContext.current
    val imageLoader = currentHiImageLoader()
    val quality = LocalPostImageQuality.current

    var activeUrl by remember(image.thumbUrl, image.fallbackUrl) { mutableStateOf(image.thumbUrl) }
    var failed by remember(image.thumbUrl, image.fallbackUrl) { mutableStateOf(false) }

    // 正文按 URL 缓存，预览用独立的小图键。只复用同址缩略图，避免列表持有正文大图。
    val readerThumb = remember(context, imageLoader, image.thumbUrl, image.hasThumbnail) {
        if (!image.hasThumbnail) null else imageLoader.memoryCache?.get(MemoryCache.Key(image.thumbUrl))
            ?.image?.takeIf { it.shareable }?.asPainter(context)
    }

    Box(
        modifier = modifier
            .clip(HiShapeTokens.Small)
            .background(if (eInkMode) HiEInkTokens.PaperWhite else cs.surfaceContainer)
            .then(
                if (onClick != null) Modifier.clickable(role = Role.Image, onClick = onClick) else Modifier,
            ),
        contentAlignment = Alignment.Center,
    ) {
        if (readerThumb != null) {
            Image(readerThumb, contentDescription, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        } else if (failed) {
            Icon(
                imageVector = BrokenImagePlaceholderIcon,
                contentDescription = contentDescription,
                tint = if (eInkMode) HiEInkTokens.InkSecondary else cs.onSurfaceVariant.copy(alpha = 0.45f),
                modifier = Modifier.size(18.dp),
            )
        } else {
            AsyncImage(
                model = remember(context, activeUrl) { previewThumbRequest(context, activeUrl) },
                contentDescription = contentDescription,
                imageLoader = imageLoader,
                contentScale = ContentScale.Crop,
                onError = {
                    val fallback = image.fallbackUrl
                    if (activeUrl == image.thumbUrl && fallback != null && fallback != activeUrl &&
                        ImageLoadingPolicy.resolveForContext(context, quality) == ImageLoadMode.AutoLoad &&
                        ImageLoadingPolicy.shouldLoadHighRes(context, quality)
                    ) {
                        activeUrl = fallback
                    } else {
                        failed = true
                    }
                },
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}
