package net.jejer.hipda.feature.threaddetail.media

import android.content.Context
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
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
import coil3.request.CachePolicy
import coil3.request.Disposable
import coil3.request.ErrorResult
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.size.Precision
import coil3.size.Scale
import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import net.jejer.hipda.data.settings.PostImageQuality
import net.jejer.hipda.data.threaddetail.ThreadDetailFloorItem
import net.jejer.hipda.feature.common.currentHiImageLoader
import net.jejer.hipda.feature.common.hasCachedOriginal
import net.jejer.hipda.feature.imageviewer.LocalImageViewerVisible
import net.jejer.hipda.feature.threaddetail.PostMaxContentWidth

private const val MAX_PREFETCH_IMAGES = 4
private const val MAX_POST_IMAGE_DECODE_HEIGHT_PX = 4096

private fun postImageHeight(widthPx: Int) = (widthPx / ImageAspectRatioCache.MIN_ASPECT_RATIO).roundToInt()
    .coerceIn(1, MAX_POST_IMAGE_DECODE_HEIGHT_PX)

// FIT 受先到边界的一侧限制，长图达到高度上限后无需再按宽度放大解码。
internal fun Image.coversPostImage(widthPx: Int): Boolean =
    width >= widthPx || height >= postImageHeight(widthPx)

internal fun postImageRequest(context: Context, url: String, widthPx: Int, cacheOnly: Boolean = false): ImageRequest {
    return ImageRequest.Builder(context)
        .data(url)
        // 磁盘检查与解码之间可能被清理。缓存失效时绝不把本地读取升级为下载。
        .apply { if (cacheOnly) networkCachePolicy(CachePolicy.DISABLED) }
        .size(widthPx, postImageHeight(widthPx))
        .scale(Scale.FIT)
        .precision(Precision.INEXACT)
        .build()
}

/** 在详情窗格主线程协调请求。已开始的下载属于当前帖子，离屏只解除观察，完成后由 Coil 缓存。 */
internal class ThreadImageRequests(private val scope: CoroutineScope? = null) {
    private data class Key(val url: String, val widthPx: Int, val cacheOnly: Boolean)
    private class Active(val result: Deferred<SuccessResult?>) {
        var users = 0
        var claimed = false
    }

    val hdSlots = Semaphore(4)
    val thumbSlots = Semaphore(4)
    // 命中磁盘的图无需排在慢网下载后面。仍限制长楼层同时解码的数量。
    val diskSlots = Semaphore(4)
    private val active = mutableMapOf<Key, Active>()
    private val pending = mutableMapOf<String, Disposable>()
    private val permanentGoneUrls = mutableSetOf<String>()
    private var prefetchWidthPx = 0

    fun isPermanentGone(url: String?): Boolean = url != null && url in permanentGoneUrls

    fun clearPermanentGone(url: String?) {
        if (url != null) permanentGoneUrls.remove(url)
    }

    fun recordError(url: String, error: ErrorResult) {
        if (isPermanentImageError(error.throwable)) {
            permanentGoneUrls.add(url)
        }
    }

    private fun isPermanentImageError(throwable: Throwable): Boolean {
        if (throwable is coil3.network.HttpException) {
            val code = throwable.response.code
            return code == 404 || code == 410 || code == 403 || code == 400
        }
        val name = throwable.javaClass.simpleName
        val msg = throwable.message.orEmpty()
        return (name == "IllegalStateException" && msg.contains("Unable to decode", ignoreCase = true)) ||
            msg.contains("Unable to decode", ignoreCase = true) ||
            msg.contains("Failed to create image decoder", ignoreCase = true) ||
            throwable is java.net.UnknownHostException && msg.contains("hi-pda.com", ignoreCase = true)
    }

    suspend fun load(
        url: String,
        widthPx: Int,
        cacheOnly: Boolean = false,
        slots: Semaphore? = null,
        joinOnly: Boolean = false,
        canStart: () -> Boolean = { true },
        keepOnDetach: () -> Boolean = { true },
        execute: suspend () -> SuccessResult?,
    ): SuccessResult? {
        suspend fun loadOnce(): SuccessResult? = try {
            val prefetched = if (cacheOnly) null else takePrefetch(url, widthPx)
            prefetched ?: execute()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }

        suspend fun standalone(): SuccessResult? = if (canStart()) loadOnce() else null
        if (scope == null) {
            if (joinOnly) return null
            return if (slots == null) standalone() else slots.withPermit { standalone() }
        }

        val key = Key(url, widthPx, cacheOnly)
        // 加入在途请求不占名额。先等名额再登记新请求，离屏时仍在排队的任务随组件取消。
        var call = active[key]
        if (joinOnly && call == null) return null
        if (call == null) {
            slots?.acquire()
            var handedOff = false
            try {
                call = active[key]
                if (call == null) {
                    if (!canStart()) return null
                    lateinit var created: Active
                    created = Active(scope.async(start = CoroutineStart.LAZY) {
                        try {
                            loadOnce()
                        } finally {
                            active.remove(key, created)
                        }
                    })
                    active[key] = created
                    // 下载离屏后继续占用原名额，快速滑动不会累积无限后台任务。
                    if (slots != null) created.result.invokeOnCompletion { slots.release() }
                    handedOff = true
                    call = created
                }
            } finally {
                if (!handedOff) slots?.release()
            }
        }
        val result = await(key, call, keepOnDetach) ?: return null
        // 动图等不可共享的 Drawable 需要各自的播放实例。
        if (!result.image.shareable && call.claimed) return if (joinOnly) null else loadOnce()
        call.claimed = true
        return result
    }

    fun isLoading(url: String, widthPx: Int) = Key(url, widthPx, cacheOnly = false) in active

    private suspend fun await(key: Key, call: Active, keepOnDetach: () -> Boolean): SuccessResult? {
        call.users++
        try {
            return call.result.await()
        } finally {
            if (--call.users == 0 && (key.cacheOnly || !keepOnDetach())) {
                active.remove(key, call)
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
            if (url !in visibleUrls && Key(url, widthPx, cacheOnly = false) !in active) pending.getOrPut(url) { enqueue(url) }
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

    fun isPrefetching(url: String): Boolean = url in pending
}

internal val LocalThreadImageRequests = staticCompositionLocalOf<ThreadImageRequests?> { null }

internal suspend fun prefetchImageUrls(
    floorIds: List<String>,
    imagesByFloor: Map<String, List<ThreadGalleryItem>>,
    allowFull: (String) -> Boolean,
    skipThumbnail: suspend (String) -> Boolean = { false },
    cached: (String) -> Boolean = { false },
): Set<String> = buildSet {
    // 每次窗口变化最多检查四个候选，避免多图长楼层整批扫描磁盘。
    var candidates = 0
    for (id in floorIds) {
        for (item in imagesByFloor[id].orEmpty()) {
            val url = sanitizeImageUrl(item.thumbnailUrl) ?: if (allowFull(item.url)) sanitizeImageUrl(item.url) else null
            if (url == null || url in this || cached(url)) continue
            if (url == item.url || !skipThumbnail(item.url)) add(url)
            if (++candidates == MAX_PREFETCH_IMAGES) return@buildSet
        }
    }
}

private data class PrefetchWindow(
    val width: Int,
    val visible: List<String>,
    val ahead: List<String>,
    val scrolling: Boolean,
)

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
    val loader = if (gallery.isEmpty()) null else currentHiImageLoader()
    val requests = key(tid, quality, loader) {
        val scope = rememberCoroutineScope()
        remember { ThreadImageRequests(scope) }
    }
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
                        return@snapshotFlow PrefetchWindow(width, emptyList(), emptyList(), false)
                    }
                    // 下一批楼层还没有实测高度。用当前楼层均高估算约 1.5 屏，扣掉末楼尚未滚出的部分。
                    val meanHeight = visible.sumOf { it.size }.coerceAtLeast(1) / visible.size.toFloat()
                    val ahead = layout.viewportSize.height * 1.5f - (last.offset + last.size - layout.viewportEndOffset).coerceAtLeast(0)
                    val count = ceil(ahead / meanHeight).toInt().coerceIn(0, 12)
                    val end = minOf(index + 1 + count, floors.size)
                    PrefetchWindow(
                        width,
                        visible.map { it.key.toString().removePrefix("floor:") },
                        floors.subList(index + 1, end).map { it.postId },
                        listState.isScrollInProgress,
                    )
                }.collectLatest { (width, visible, ahead, scrolling) ->
                    if (ahead.none { it in imagesByFloor } && visible.none { it in imagesByFloor }) {
                        requests.cancelPrefetch()
                        return@collectLatest
                    }
                    val metered = ImageLoadingPolicy.isMeteredNetwork(context)
                    if (ImageLoadingPolicy.resolveForNetwork(context, metered) != ImageLoadMode.AutoLoad) {
                        requests.cancelPrefetch()
                        return@collectLatest
                    }
                    val allowFull = quality != PostImageQuality.THUMB_ONLY && !metered
                    val preferFull = allowFull || quality == PostImageQuality.HIGH_PROGRESSIVE
                    val urls = prefetchImageUrls(
                        ahead, imagesByFloor,
                        // 滚动时继续预热真缩略图。没有缩略图的附件仅保留已开始的预取。
                        allowFull = { allowFull && (!scrolling || requests.isPrefetching(it)) },
                        skipThumbnail = { preferFull && (requests.isLoading(it, width) || loader.hasCachedOriginal(it)) },
                        cached = { loader.memoryCache?.get(MemoryCache.Key(it))?.image?.coversPostImage(width) == true },
                    )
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
