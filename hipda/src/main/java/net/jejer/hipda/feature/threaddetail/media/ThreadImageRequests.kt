package net.jejer.hipda.feature.threaddetail.media

import android.content.Context
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import coil3.Image
import coil3.memory.MemoryCache
import coil3.request.Disposable
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.size.Precision
import coil3.size.Scale
import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import net.jejer.hipda.data.settings.PostImageQuality
import net.jejer.hipda.data.threaddetail.ThreadDetailFloorItem
import net.jejer.hipda.feature.common.currentHiImageLoader
import net.jejer.hipda.feature.imageviewer.LocalImageViewerVisible
import net.jejer.hipda.feature.threaddetail.PostMaxContentWidth

private const val MAX_PREFETCH_IMAGES = 4
private const val MAX_POST_IMAGE_DECODE_HEIGHT_PX = 4096

private fun postImageHeight(widthPx: Int) = (widthPx / ImageAspectRatioCache.MIN_ASPECT_RATIO).roundToInt()
    .coerceIn(1, MAX_POST_IMAGE_DECODE_HEIGHT_PX)

// FIT 受先到边界的一侧限制，长图达到高度上限后无需再按宽度放大解码。
internal fun Image.coversPostImage(widthPx: Int): Boolean =
    width >= widthPx || height >= postImageHeight(widthPx)

internal fun postImageRequest(context: Context, url: String, widthPx: Int): ImageRequest {
    return ImageRequest.Builder(context)
        .data(url)
        .size(widthPx, postImageHeight(widthPx))
        .scale(Scale.FIT)
        .precision(Precision.INEXACT)
        .build()
}

/** 在详情窗格的主线程协调请求。相同 URL 和显示宽度共享在途解码，最后一张图片退出时取消。 */
internal class ThreadImageRequests(private val scope: CoroutineScope? = null) {
    private class Active(val result: Deferred<SuccessResult?>) {
        var users = 0
        var claimed = false
    }

    val hdSlots = Semaphore(4)
    private val active = mutableMapOf<Pair<String, Int>, Active>()
    private val pending = mutableMapOf<String, Disposable>()
    private var prefetchWidthPx = 0

    suspend fun load(url: String, widthPx: Int, execute: suspend () -> SuccessResult?): SuccessResult? {
        suspend fun loadOnce(): SuccessResult? = try {
            takePrefetch(url, widthPx) ?: execute()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }

        if (scope == null) return loadOnce()
        val key = url to widthPx
        val call = active.getOrPut(key) { Active(scope.async { loadOnce() }) }
        call.users++
        try {
            val result = call.result.await() ?: return null
            // 动图等不可共享的 Drawable 需要各自的播放实例。
            if (!result.image.shareable && call.claimed) return loadOnce()
            call.claimed = true
            return result
        } finally {
            if (--call.users == 0) {
                active.remove(key)
                call.result.cancel()
            }
        }
    }

    fun updatePrefetch(
        urls: Set<String>,
        enqueue: (String) -> Disposable,
        widthPx: Int = prefetchWidthPx,
        visibleUrls: Set<String> = emptySet(),
    ) {
        if (prefetchWidthPx != widthPx) {
            cancelPrefetch()
            prefetchWidthPx = widthPx
        }
        // 刚进视口的楼层可能仍在等首次测宽，保留已有请求供接手，不为它新开预取。
        for (url in pending.keys.toList()) {
            if (url !in urls && url !in visibleUrls) pending.remove(url)?.dispose()
        }
        for (url in urls) {
            if (pending.size >= MAX_PREFETCH_IMAGES) break
            if ((url to widthPx) !in active) pending.getOrPut(url) { enqueue(url) }
        }
    }

    suspend fun takePrefetch(url: String, widthPx: Int = prefetchWidthPx): SuccessResult? {
        val request = pending.remove(url) ?: return null
        return try {
            if (widthPx > prefetchWidthPx) null else request.job.await() as? SuccessResult
        } catch (e: CancellationException) {
            currentCoroutineContext().ensureActive()
            null
        } finally {
            request.dispose()
        }
    }

    fun cancelPrefetch() {
        pending.values.forEach { it.dispose() }
        pending.clear()
    }
}

internal val LocalThreadImageRequests = staticCompositionLocalOf<ThreadImageRequests?> { null }

internal fun prefetchImageUrls(
    floorIds: List<String>,
    imagesByFloor: Map<String, List<ThreadGalleryItem>>,
    allowFull: Boolean,
    cached: (String) -> Boolean = { false },
): Set<String> = buildSet {
    for (id in floorIds) {
        for (item in imagesByFloor[id].orEmpty()) {
            val url = sanitizeImageUrl(item.thumbnailUrl) ?: if (allowFull) sanitizeImageUrl(item.url) else null
            if (url == null || cached(url) || (allowFull && url != item.url && cached(item.url))) continue
            add(url)
            if (size == MAX_PREFETCH_IMAGES) return@buildSet
        }
    }
}

@Composable
internal fun rememberThreadImageRequests(
    tid: String,
    listState: LazyListState,
    floors: List<ThreadDetailFloorItem>,
    gallery: List<ThreadGalleryItem>,
): ThreadImageRequests {
    val context = LocalContext.current
    val density = LocalDensity.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val quality = LocalPostImageQuality.current
    val viewerVisible = LocalImageViewerVisible.current
    val scope = rememberCoroutineScope()
    val loader = if (gallery.isEmpty()) null else currentHiImageLoader()
    val requests = remember(tid, quality, loader) { ThreadImageRequests(scope) }
    if (loader == null || quality == PostImageQuality.CLICK_TO_LOAD || viewerVisible) return requests
    LaunchedEffect(requests, listState, floors, gallery, loader, lifecycle, density) {
        val indices = floors.mapIndexed { index, item -> item.postId to index }.toMap()
        val imagesByFloor = gallery.groupBy { it.floorPostId }
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            try {
                snapshotFlow {
                    val layout = listState.layoutInfo
                    val width = with(density) {
                        minOf(layout.viewportSize.width, PostMaxContentWidth.roundToPx()) - 2 * 16.dp.roundToPx()
                    }
                    val visible = layout.visibleItemsInfo.filter { (it.key as? String)?.startsWith("floor:") == true }
                    val last = visible.lastOrNull()
                    val index = last?.let { indices[it.key.toString().removePrefix("floor:")] }
                    if (last == null || index == null || width <= 0) {
                        return@snapshotFlow Triple(width, emptyList<String>(), emptyList<String>())
                    }
                    // 下一批楼层还没有实测高度。用当前楼层均高估算约 1.5 屏，扣掉末楼尚未滚出的部分。
                    val meanHeight = visible.sumOf { it.size }.coerceAtLeast(1) / visible.size.toFloat()
                    val ahead = layout.viewportSize.height * 1.5f - (last.offset + last.size - layout.viewportEndOffset).coerceAtLeast(0)
                    val count = ceil(ahead / meanHeight).toInt().coerceIn(0, 12)
                    val end = minOf(index + 1 + count, floors.size)
                    Triple(
                        width,
                        visible.map { it.key.toString().removePrefix("floor:") },
                        floors.subList(index + 1, end).map { it.postId },
                    )
                }.collect { (width, visible, ahead) ->
                    if (ahead.none { it in imagesByFloor } && visible.none { it in imagesByFloor }) {
                        requests.cancelPrefetch()
                        return@collect
                    }
                    val metered = ImageLoadingPolicy.isMeteredNetwork(context)
                    if (ImageLoadingPolicy.resolveForNetwork(context, metered) != ImageLoadMode.AutoLoad) {
                        requests.cancelPrefetch()
                        return@collect
                    }
                    val allowFull = quality != PostImageQuality.THUMB_ONLY && !metered
                    val urls = prefetchImageUrls(ahead, imagesByFloor, allowFull) { url ->
                        loader.memoryCache?.get(MemoryCache.Key(url))?.image?.coversPostImage(width) == true
                    }
                    val visibleUrls = buildSet {
                        for (id in visible) for (image in imagesByFloor[id].orEmpty()) {
                            add(image.thumbnailUrl ?: if (allowFull) image.url else continue)
                        }
                    }
                    requests.updatePrefetch(
                        urls = urls,
                        enqueue = { loader.enqueue(postImageRequest(context, it, width)) },
                        widthPx = width,
                        visibleUrls = visibleUrls,
                    )
                }
            } finally {
                requests.cancelPrefetch()
            }
        }
    }
    return requests
}
