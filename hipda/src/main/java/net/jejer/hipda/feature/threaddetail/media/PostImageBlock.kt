package net.jejer.hipda.feature.threaddetail.media

import androidx.compose.foundation.indication
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import coil3.DrawableImage
import coil3.Image as CoilImage
import coil3.compose.asPainter
import coil3.decode.DataSource
import coil3.memory.MemoryCache
import coil3.request.ErrorResult
import coil3.request.SuccessResult
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.launch
import net.jejer.hipda.R
import net.jejer.hipda.data.settings.PostImageQuality
import net.jejer.hipda.feature.common.ImageViewerLaunchArgs
import net.jejer.hipda.feature.common.LocalImageViewerBoundsRegistry
import net.jejer.hipda.feature.common.cachedImageSize
import net.jejer.hipda.feature.common.currentHiImageLoader
import net.jejer.hipda.feature.common.imageBytes
import net.jejer.hipda.feature.common.imageProgressLabel
import net.jejer.hipda.feature.common.imageViewerBoundsKey
import net.jejer.hipda.feature.common.previewThumbMemoryKey
import net.jejer.hipda.feature.imageviewer.ImageViewerSources
import net.jejer.hipda.feature.imageviewer.LocalImageFloorJump
import net.jejer.hipda.feature.imageviewer.LocalImageViewerSources
import net.jejer.hipda.feature.imageviewer.LocalImageViewerVisible
import net.jejer.hipda.parser.threaddetail.ContentBlock
import net.jejer.hipda.feature.common.LocalPostLinkDispatcher
import net.jejer.hipda.ui.designsystem.HiEInkTokens
import net.jejer.hipda.ui.designsystem.HiShapeTokens
import net.jejer.hipda.ui.designsystem.HiTheme
import net.jejer.hipda.ui.designsystem.LocalGifAutoplay
import net.jejer.hipda.ui.designsystem.feedback.hiPressScale
import net.jejer.hipda.ui.designsystem.hiTonalButtonBorder
import net.jejer.hipda.ui.designsystem.motion.HiMotion
import net.jejer.hipda.ui.designsystem.state.HiLoadingSpinner

private const val VIEWPORT_SETTLE_HD_UPGRADE_DELAY_MS = 180L

private sealed interface PostImageLoadState {
    data object TapToLoad : PostImageLoadState
    data class Loading(val userInitiated: Boolean) : PostImageLoadState
    data class Loaded(
        val image: CoilImage,
        val instant: Boolean,
        val memoryCacheKey: MemoryCache.Key?,
        val thumbnail: Boolean = false,
        val retryUpgrade: Boolean = false,
    ) : PostImageLoadState
    data class Failed(val canRetry: Boolean, val permanentGone: Boolean = false) : PostImageLoadState
}

/** 图片高度变化时的三分支滚动补偿策略（闭合 `R-BATCH5 B4-E2b`）。 */
internal enum class ImageHeightChangeBranch {
    /** 图片位于当前首可见楼层内且底缘已越过视口顶边：立即到位并同步补偿滚动偏移，保首楼距顶偏差 `≤ 1dp`。 */
    ABOVE_VIEWPORT_COMPENSATE,
    /** 图片所属楼层严格位于当前首可见楼层上方（或已滚出可见区）：立即到位，`LazyColumn` 已锚定首楼无需误滚。 */
    ABOVE_FIRST_VISIBLE_FLOOR_SNAP,
    /** 图片位于首楼未越顶区域或首楼下方：绝不误滚（`== 0dp`），容器高度以 `HiMotion.spatialFast()` 平滑过渡。 */
    IN_OR_BELOW_VIEWPORT_ANIMATE,
}

private enum class ImagePosition { Far, Nearby, Visible }

private class PostImageLayoutTracker {
    var coords: LayoutCoordinates? = null
        private set
    var position by mutableStateOf(ImagePosition.Far)
        private set

    private var hintOffsetPx by mutableIntStateOf(0)
    val hintPosition = Modifier.offset { IntOffset(0, hintOffsetPx) }

    fun update(current: LayoutCoordinates, listState: LazyListState, floorPostId: String, placeholder: Boolean) {
        coords = current
        val layout = listState.layoutInfo
        // 复用越顶补偿的坐标系。一个楼层可能有数十张图，只在跨过边界时通知加载协程。
        val bottom = computeImageBottomInViewport(current, listState, floorPostId)
        val height = (layout.viewportEndOffset - layout.afterContentPadding).coerceAtLeast(1)
        position = when {
            layout.viewportSize.height == 0 -> ImagePosition.Visible // 独立渲染，无 LazyColumn
            bottom == null -> ImagePosition.Far
            bottom > 0 && bottom - current.size.height < height -> ImagePosition.Visible
            bottom > -height && bottom - current.size.height < 2 * height -> ImagePosition.Nearby
            else -> ImagePosition.Far
        }
        // 长图中心可能在数屏之外。只在布局阶段移动提示，保留图片原有高度和点击区域。
        hintOffsetPx = if (placeholder && position == ImagePosition.Visible && bottom != null && current.size.height > height) {
            val top = bottom - current.size.height
            val clippedAbove = (-top).coerceAtLeast(0f)
            val clippedBelow = (bottom - height).coerceAtLeast(0f)
            ((clippedAbove - clippedBelow) / 2).roundToInt()
        } else 0
    }

    fun boundsInWindow(): Rect? {
        val current = coords?.takeIf { it.isAttached } ?: return null
        return Rect(current.positionInWindow(), Size(current.size.width.toFloat(), current.size.height.toFloat()))
    }
}

/**
 * 详情列表同帧单一滚动权威接口：统一仲裁向上插页锚定与首楼越顶图片高度变化补偿，
 * 保证同一未重测帧窗口内无论二者先后顺序如何，仅由单一权威合成最终 `(targetIndex, targetOffset)`。
 */
internal fun interface AboveViewportHeightCompensationAuthority {
    fun onAboveViewportImageHeightDelta(floorPostId: String, deltaPx: Int)
}

internal val LocalAboveViewportHeightCompensationAuthority =
    staticCompositionLocalOf<AboveViewportHeightCompensationAuthority?> { null }

internal fun classifyHeightChangeBranch(
    floorPostId: String,
    listState: LazyListState,
    imageBottomInViewportPx: Float?,
): ImageHeightChangeBranch {
    val visibleItems = listState.layoutInfo.visibleItemsInfo
    if (visibleItems.isEmpty()) return ImageHeightChangeBranch.IN_OR_BELOW_VIEWPORT_ANIMATE
    val floorItem = visibleItems.firstOrNull { it.key == "floor:$floorPostId" }
        ?: return ImageHeightChangeBranch.ABOVE_FIRST_VISIBLE_FLOOR_SNAP
    // 严格从同一帧已布局的 layoutInfo.visibleItemsInfo 快照判定首可见项，
    // 避免与向上插页同帧提前改写的未重测 listState.firstVisibleItemIndex 跨代比较导致误分类。
    val firstVisibleItem = visibleItems.firstOrNull { it.offset + it.size > 0 } ?: visibleItems.first()
    return when {
        floorItem.index < firstVisibleItem.index -> ImageHeightChangeBranch.ABOVE_FIRST_VISIBLE_FLOOR_SNAP
        floorItem.index == firstVisibleItem.index && imageBottomInViewportPx != null && imageBottomInViewportPx <= 0.5f ->
            ImageHeightChangeBranch.ABOVE_VIEWPORT_COMPENSATE
        else -> ImageHeightChangeBranch.IN_OR_BELOW_VIEWPORT_ANIMATE
    }
}

internal fun computeImageBottomInViewport(
    imageCoords: LayoutCoordinates,
    listState: LazyListState,
    floorPostId: String,
): Float? {
    if (!imageCoords.isAttached) return null
    val layoutInfo = listState.layoutInfo
    val floorItem = layoutInfo.visibleItemsInfo.firstOrNull { it.key == "floor:$floorPostId" } ?: return null
    val viewportSize = layoutInfo.viewportSize
    val beforePadding = layoutInfo.beforeContentPadding.toFloat()
    val expectedItemTop = beforePadding + floorItem.offset

    var fallbackViewportParent: LayoutCoordinates? = null
    var child: LayoutCoordinates = imageCoords
    var parent: LayoutCoordinates? = imageCoords.parentLayoutCoordinates
    while (parent != null) {
        if (parent.size == viewportSize) {
            if (abs(parent.localPositionOf(child, Offset.Zero).y - expectedItemTop) <= 2f) {
                return parent.localPositionOf(imageCoords, Offset.Zero).y + imageCoords.size.height - beforePadding
            }
            if (fallbackViewportParent == null) fallbackViewportParent = parent
        }
        child = parent
        parent = parent.parentLayoutCoordinates
    }
    val baseY = fallbackViewportParent?.localPositionOf(imageCoords, Offset.Zero)?.y ?: imageCoords.positionInRoot().y
    return baseY + imageCoords.size.height - beforePadding
}

/**
 * 帖子正文图片块（严守 `E2a` 锁定的 5 参签名）：
 * - `http`/`https` 双层白名单守卫（渲染加载与看图出口）；
 * - 按 `ImageAspectRatioCache` → 解码真实尺寸 → `4:3` 占位并按容器像素尺寸解码；
 * - `HiMotion.effectsDefault()` 淡入与三分支无跳动滚动补偿；
 * - 系统流量节省+计费网络自动切点击加载、可取消加载中进度圈与原地失败重试。
 */
@OptIn(ExperimentalCoroutinesApi::class)
@Composable
fun PostImageBlock(
    image: ContentBlock.Image,
    floorPostId: String,
    listState: LazyListState,
    onOpenImageViewer: (ImageViewerLaunchArgs) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val imageQuality = LocalPostImageQuality.current
    val preferHighRes = remember(context, imageQuality) {
        ImageLoadingPolicy.shouldLoadHighRes(context, imageQuality) ||
            imageQuality == PostImageQuality.CLICK_TO_LOAD
    }
    val resolvedUrls = remember(image.thumbUrl, image.fullUrl, preferHighRes) {
        resolveImageUrls(image, preferHighRes = preferHighRes)
    }
    val displayUrl = resolvedUrls?.displayUrl
    val verifiedViewerUrl = resolvedUrls?.viewerUrl
    val fallbackUrl = resolvedUrls?.fallbackUrl

    val imageLoader = if (displayUrl != null) currentHiImageLoader() else null
    val requests = LocalThreadImageRequests.current ?: remember { ThreadImageRequests() }
    val viewerVisible by rememberUpdatedState(LocalImageViewerVisible.current)
    val boundsRegistry = LocalImageViewerBoundsRegistry.current
    val scrollAuthority by rememberUpdatedState(LocalAboveViewportHeightCompensationAuthority.current)
    val threadGallery = LocalThreadImageGallery.current
    val latestThreadGallery by rememberUpdatedState(threadGallery)
    val reducedMotion by rememberUpdatedState(HiTheme.isReducedMotion)

    val actualThumb = remember(image.thumbUrl) { sanitizeImageUrl(image.thumbUrl) }
    val initialMode = remember(context, displayUrl, imageQuality, actualThumb) {
        if (displayUrl == null || (!preferHighRes && actualThumb == null)) {
            ImageLoadMode.ClickToLoad
        } else ImageLoadingPolicy.resolveForContext(context, imageQuality)
    }
    val initialRatio = remember(displayUrl, fallbackUrl) {
        if (displayUrl == null) ImageAspectRatioCache.DEFAULT_ASPECT_RATIO
        else ImageAspectRatioCache.Default.resolveInitialAspectRatio(displayUrl, fallbackUrl)
    }
    val aspectRatioAnim = remember(displayUrl) { Animatable(initialRatio) }
    val layoutTracker = remember(displayUrl) { PostImageLayoutTracker() }
    var containerWidthPx by remember(displayUrl) { mutableIntStateOf(0) }
    fun cached(key: String, thumbnail: Boolean = key == actualThumb): PostImageLoadState.Loaded? {
        val memoryKey = MemoryCache.Key(key)
        val decoded = imageLoader?.memoryCache?.get(memoryKey)?.image?.takeIf { it.shareable } ?: return null
        return PostImageLoadState.Loaded(decoded, instant = true, memoryCacheKey = memoryKey, thumbnail = thumbnail)
    }

    // 0 只恢复本地图片，正数允许按策略加载，负数表示已取消或失败。
    var loadToken by remember(displayUrl, initialMode, imageLoader) {
        mutableIntStateOf(if (initialMode == ImageLoadMode.AutoLoad) 1 else 0)
    }
    var loadState by remember(displayUrl, initialMode, imageLoader, actualThumb) {
        mutableStateOf<PostImageLoadState>(
            if (displayUrl == null) PostImageLoadState.Failed(canRetry = false, permanentGone = true)
            else cached(displayUrl) ?: PostImageLoadState.Loading(userInitiated = false),
        )
    }

    // 缩略图和原图可能并行。优先显示目标图，原图失败时仍可看到缩略图的下载进度。
    val loadingTarget = remember(displayUrl, loadToken) { mutableStateOf(false) }
    val loadingFallback = remember(fallbackUrl, loadToken) { mutableStateOf(false) }

    // 首次布局可能在协程启动前完成。使用本次组合的测量值，避免零宽和测宽后重复发起请求。
    val widthPx = containerWidthPx
    // 看图页横滑也可能缓存本楼的其他原图。返回时只刷新等待点按的本地读取，不打断在途下载。
    val pauseRestore = loadToken == 0 && viewerVisible && (loadState as? PostImageLoadState.Loaded)?.thumbnail != false
    LaunchedEffect(displayUrl, fallbackUrl, preferHighRes, loadToken, imageLoader, widthPx, requests, initialMode, imageQuality, pauseRestore) {
        if (displayUrl == null || imageLoader == null || loadToken < 0 || widthPx <= 0 || pauseRestore) return@LaunchedEffect

        val restoreOnly = loadToken == 0
        val manual = initialMode == ImageLoadMode.ClickToLoad ||
            (loadState as? PostImageLoadState.Loading)?.userInitiated == true
        var requiresTap = false
        var thumbnailObsolete = false
        suspend fun executeLoad(
            targetUrl: String,
            upgrade: Boolean = false,
            cacheOnly: Boolean = false,
            joinOnly: Boolean = false,
        ): PostImageLoadState.Loaded? {
            val original = preferHighRes && targetUrl == displayUrl
            val slots = when {
                cacheOnly -> requests.diskSlots
                manual -> null
                original -> requests.hdSlots
                else -> requests.thumbSlots
            }
            var deferred = false
            var inFlight = false
            var missedWindow = false

            fun canLoad(): Boolean {
                if (manual && !cacheOnly) return true
                if (inFlight) return true
                if (viewerVisible || layoutTracker.position == ImagePosition.Far) return false
                return !original || (layoutTracker.position == ImagePosition.Visible && (!upgrade || !listState.isScrollInProgress))
            }

            suspend fun fetch(): PostImageLoadState.Loaded? {
                val loading = when {
                    cacheOnly -> null
                    targetUrl == displayUrl -> loadingTarget
                    else -> loadingFallback
                }
                loading?.value = true
                val result = try {
                    requests.load(
                        targetUrl, widthPx, cacheOnly = cacheOnly, slots = slots, joinOnly = joinOnly,
                        canStart = {
                            // 轮到本图时可能已经滚远或换网。只允许真正发出的请求留在帖子中。
                            missedWindow = !canLoad()
                            if (missedWindow) return@load false
                            if (!cacheOnly && !manual) {
                                val metered = ImageLoadingPolicy.isMeteredNetwork(context)
                                requiresTap = ImageLoadingPolicy.resolveForNetwork(context, metered) == ImageLoadMode.ClickToLoad ||
                                    (original && imageQuality == PostImageQuality.WIFI_ONLY_HIGH && metered)
                            }
                            inFlight = !requiresTap
                            inFlight
                        },
                        keepOnDetach = { loadToken >= 0 && (targetUrl != actualThumb || !thumbnailObsolete) },
                    ) {
                        when (val exec = imageLoader.execute(postImageRequest(context, targetUrl, widthPx, cacheOnly))) {
                            is SuccessResult -> {
                                requests.clearPermanentGone(targetUrl)
                                exec
                            }
                            is ErrorResult -> {
                                if (!cacheOnly) requests.recordError(targetUrl, exec)
                                null
                            }
                        }
                    } ?: return null
                } finally {
                    inFlight = false
                    loading?.value = false
                }
                return PostImageLoadState.Loaded(
                    image = result.image,
                    memoryCacheKey = result.memoryCacheKey,
                    thumbnail = targetUrl == actualThumb,
                    instant = upgrade || result.dataSource == DataSource.DISK || result.dataSource == DataSource.MEMORY_CACHE,
                )
            }
            if (manual && !cacheOnly) return fetch()
            return snapshotFlow { canLoad() }.transformLatest { ready ->
                if (!ready) {
                    deferred = true
                    return@transformLatest
                }
                if (upgrade && deferred) delay(VIEWPORT_SETTLE_HD_UPGRADE_DELAY_MS)
                missedWindow = false
                val loaded = fetch()
                // 同一帧内视口先于滚动通知变化时，归还名额并继续等下一次可见。
                if (!missedWindow) emit(loaded)
            }.first()
        }

        suspend fun commitLoaded(
            loadedState: PostImageLoadState.Loaded,
            targetUrl: String,
            isProgressiveUpgrade: Boolean = false,
        ) {
            val decoded = loadedState.image
            val cachedRatio = ImageAspectRatioCache.Default.put(targetUrl, decoded.width, decoded.height)
            val deltaPx = cachedRatio?.let { (widthPx / it) - (widthPx / aspectRatioAnim.value) } ?: 0f
            if (cachedRatio == null || abs(deltaPx) < (if (isProgressiveUpgrade) 2f else 1f)) {
                loadState = loadedState
                return
            }
            val bottomInViewport = layoutTracker.coords?.let { computeImageBottomInViewport(it, listState, floorPostId) }
            when (classifyHeightChangeBranch(floorPostId, listState, bottomInViewport)) {
                ImageHeightChangeBranch.ABOVE_VIEWPORT_COMPENSATE -> {
                    aspectRatioAnim.snapTo(cachedRatio)
                    val deltaInt = deltaPx.roundToInt()
                    val authority = scrollAuthority
                    if (authority != null) {
                        authority.onAboveViewportImageHeightDelta(floorPostId, deltaInt)
                    } else {
                        val targetOffset = (listState.firstVisibleItemScrollOffset + deltaInt).coerceAtLeast(0)
                        listState.requestScrollToItem(listState.firstVisibleItemIndex, targetOffset)
                    }
                    loadState = loadedState
                }
                ImageHeightChangeBranch.ABOVE_FIRST_VISIBLE_FLOOR_SNAP -> {
                    aspectRatioAnim.snapTo(cachedRatio)
                    loadState = loadedState
                }
                ImageHeightChangeBranch.IN_OR_BELOW_VIEWPORT_ANIMATE -> {
                    loadState = loadedState
                    if (reducedMotion || isProgressiveUpgrade) {
                        aspectRatioAnim.snapTo(cachedRatio)
                    } else {
                        aspectRatioAnim.animateTo(targetValue = cachedRatio, animationSpec = HiMotion.spatialFast())
                    }
                }
            }
        }

        val full = cached(displayUrl)
        if (full != null && (restoreOnly || full.image.coversPostImage(widthPx))) {
            commitLoaded(full, displayUrl, isProgressiveUpgrade = true)
            return@LaunchedEffect
        }

        // 点击加载的楼层被回收后，接回这次点按发出的请求，不自动重试或开启新下载。
        if (restoreOnly && requests.isLoading(displayUrl, widthPx)) {
            loadState = PostImageLoadState.Loading(userInitiated = true)
            val joined = executeLoad(displayUrl, joinOnly = true)
            if (joined != null) {
                commitLoaded(joined, displayUrl, isProgressiveUpgrade = true)
                return@LaunchedEffect
            }
        }

        // 手动点按已明确请求目标图，直接加载并保留取消入口，避免等缩略图和额外消耗流量。
        val thumbUrl = fallbackUrl?.takeIf { preferHighRes && (!manual || restoreOnly) }
        val previewUrl = thumbUrl ?: displayUrl
        val preview = if (full == null && !manual) {
            thumbUrl?.let { cached(it) } ?: cached(previewThumbMemoryKey(previewUrl), thumbnail = previewUrl == actualThumb)
        } else null

        // 先确认目标图是否还在磁盘，再决定要不要画缩略图或点击提示。长楼层不提前解码屏外原图。
        suspend fun restoreFromDisk(url: String): PostImageLoadState.Loaded? {
            if (imageLoader.cachedImageSize(url) == null) return null
            return executeLoad(url, cacheOnly = true)
        }
        // 只有原图的附件通常直接交给 Coil。下载名额用尽时也先查本地，避免磁盘命中被慢网阻塞。
        val networkBusy = if (preferHighRes) requests.hdSlots.availablePermits == 0 else requests.thumbSlots.availablePermits == 0
        if (full == null && (restoreOnly || thumbUrl != null || preview != null || networkBusy)) {
            snapshotFlow { layoutTracker.position != ImagePosition.Far && !viewerVisible }.first { it }
            val restored = restoreFromDisk(displayUrl)
            if (restored != null) {
                commitLoaded(restored, displayUrl, isProgressiveUpgrade = true)
                return@LaunchedEffect
            }
        }
        if (restoreOnly) {
            val thumb = thumbUrl?.let { cached(it) ?: restoreFromDisk(it) }
            if (thumb != null) commitLoaded(thumb, thumbUrl, isProgressiveUpgrade = true)
            else loadState = PostImageLoadState.TapToLoad
            return@LaunchedEffect
        }

        // 列表的 240px 预览只做占位，不能代替正文尺寸，也不能遮住手动加载的取消按钮。
        if (!manual) {
            val placeholder = full ?: preview
            if (placeholder != null) loadState = placeholder
        }
        if (thumbUrl != null) {
            val skipThumb = full != null || requests.isLoading(displayUrl, widthPx) ||
                (loadState as? PostImageLoadState.Loaded)?.thumbnail == true
            val ready = CompletableDeferred<Unit>()
            val thumbnailJob = launch(start = CoroutineStart.UNDISPATCHED) {
                val thumb = try {
                    if (skipThumb) null else executeLoad(thumbUrl)
                } finally {
                    ready.complete(Unit)
                }
                if (thumb != null) commitLoaded(thumb, thumbUrl)
            }
            // 非计费网络上允许已可见的高清图越过迟迟不返回的缩略图。屏外和滚动仍由 executeLoad 限制。
            if (!ready.isCompleted && imageQuality == PostImageQuality.HIGH_PROGRESSIVE &&
                !ImageLoadingPolicy.isMeteredNetwork(context)
            ) {
                withTimeoutOrNull(160L) { ready.await() }
            } else ready.await()
            val hd = if (requiresTap) null else executeLoad(displayUrl, upgrade = true)
            if (hd != null) {
                thumbnailObsolete = true
                thumbnailJob.cancelAndJoin()
                commitLoaded(hd, displayUrl, isProgressiveUpgrade = true)
                return@LaunchedEffect
            }
            thumbnailJob.join()
            val retained = loadState as? PostImageLoadState.Loaded
            if (retained != null) {
                loadState = retained.copy(retryUpgrade = retained.thumbnail && !requiresTap)
            } else {
                loadState = if (requiresTap) PostImageLoadState.TapToLoad
                else PostImageLoadState.Failed(canRetry = true, permanentGone = requests.isPermanentGone(displayUrl))
            }
            return@LaunchedEffect
        }

        val result = executeLoad(displayUrl)
        if (result == null) {
            loadToken = -abs(loadToken)
            loadState = if (requiresTap) PostImageLoadState.TapToLoad
            else PostImageLoadState.Failed(canRetry = true, permanentGone = requests.isPermanentGone(displayUrl))
            return@LaunchedEffect
        }
        commitLoaded(result, displayUrl)
    }

    val explicitFloorImageIndex = LocalFloorImageIndex.current
    val matchingGallery = remember(explicitFloorImageIndex, threadGallery, floorPostId, verifiedViewerUrl) {
        if (explicitFloorImageIndex != null || verifiedViewerUrl == null) emptyList()
        else threadGallery.filter { it.floorPostId == floorPostId && it.url == verifiedViewerUrl }
    }
    val dupGroup = if (matchingGallery.size > 1 && verifiedViewerUrl != null) "$floorPostId|$verifiedViewerUrl" else null
    var dupSlot by remember(dupGroup, boundsRegistry) { mutableIntStateOf(if (dupGroup != null && boundsRegistry != null) -1 else 0) }
    DisposableEffect(boundsRegistry, dupGroup) {
        if (boundsRegistry != null && dupGroup != null) dupSlot = boundsRegistry.registerOccurrence(dupGroup, layoutTracker)
        onDispose { if (boundsRegistry != null && dupGroup != null) boundsRegistry.unregisterOccurrence(dupGroup, layoutTracker) }
    }
    val resolvedFloorImageIndex = explicitFloorImageIndex ?: if (dupSlot >= 0) {
        (matchingGallery.getOrNull(dupSlot) ?: matchingGallery.firstOrNull())?.imageIndexInFloor
    } else null
    val boundsKey = when {
        verifiedViewerUrl == null || (dupGroup != null && boundsRegistry != null && dupSlot < 0) -> null
        resolvedFloorImageIndex != null -> imageViewerBoundsKey(floorPostId, resolvedFloorImageIndex)
        else -> "$floorPostId#$verifiedViewerUrl"
    }
    val latestBoundsKey by rememberUpdatedState(boundsKey)
    val latestMatchedIndex by rememberUpdatedState(resolvedFloorImageIndex)
    DisposableEffect(boundsRegistry, boundsKey) {
        if (boundsRegistry != null && boundsKey != null) layoutTracker.coords?.let { boundsRegistry.update(boundsKey, it) }
        onDispose { if (boundsRegistry != null && boundsKey != null) boundsRegistry.remove(boundsKey, layoutTracker.coords) }
    }

    val loaded = loadState as? PostImageLoadState.Loaded
    val sources = LocalImageViewerSources.current
    val jumpToFloor = LocalImageFloorJump.current
    DisposableEffect(sources, boundsKey, verifiedViewerUrl, loaded, jumpToFloor) {
        if (sources == null || boundsKey == null || verifiedViewerUrl == null || loaded == null) {
            onDispose { }
        } else {
            val source = ImageViewerSources.Source(verifiedViewerUrl, loaded.memoryCacheKey, jumpToFloor)
            sources.register(boundsKey, source)
            onDispose { sources.unregister(boundsKey, source) }
        }
    }
    val animatedAlpha = if (reducedMotion || loaded?.instant == true) null else animateFloatAsState(
        targetValue = if (loaded != null) 1f else 0f,
        animationSpec = HiMotion.effectsDefault(),
        label = "postImageFadeIn",
    )
    val cs = MaterialTheme.colorScheme
    val eInkMode = HiTheme.state.eInkMode
    val linkDispatcher = LocalPostLinkDispatcher.current
    val failedState = loadState as? PostImageLoadState.Failed
    if (failedState != null && failedState.permanentGone) {
        CompactGoneImageBar(
            viewerUrl = verifiedViewerUrl,
            canRetry = failedState.canRetry,
            onOpenLink = if (verifiedViewerUrl != null && linkDispatcher != null) {
                { linkDispatcher.dispatch(verifiedViewerUrl) }
            } else null,
            onRetry = {
                requests.clearPermanentGone(displayUrl)
                loadState = PostImageLoadState.Loading(userInitiated = initialMode == ImageLoadMode.ClickToLoad)
                loadToken = abs(loadToken) + 1
            },
            modifier = modifier,
        )
        return
    }
    val containerModifier = modifier
        .fillMaxWidth()
        .aspectRatio(aspectRatioAnim.value)
        .onGloballyPositioned { coords ->
            if (!coords.isAttached) return@onGloballyPositioned
            layoutTracker.update(coords, listState, floorPostId, placeholder = loaded == null)
            val w = coords.size.width
            if (w > 0 && containerWidthPx != w) containerWidthPx = w
            latestBoundsKey?.let { boundsRegistry?.update(it, coords) }
        }

    Surface(
        modifier = containerModifier,
        shape = HiShapeTokens.Medium,
        color = cs.surfaceContainerLow,
        border = if (loaded == null) {
            BorderStroke(
                if (eInkMode) 1.dp else 0.5.dp,
                if (eInkMode) HiEInkTokens.WireframeBorder else cs.outlineVariant.copy(alpha = if (HiTheme.state.darkTheme) 0.55f else 0.35f),
            )
        } else null,
    ) {
        when (val current = loadState) {
            is PostImageLoadState.Loaded -> {
                val painter = remember(current.image, context) { current.image.asPainter(context) }
                // Coil 的 DrawablePainter 挂载时会自动播放，切换墨水屏不应重发请求。
                val animation = (current.image as? DrawableImage)?.drawable as? android.graphics.drawable.Animatable
                if (animation != null) {
                    val autoplay = LocalGifAutoplay.current
                    LaunchedEffect(animation, autoplay) {
                        if (!autoplay) animation.stop() else if (!animation.isRunning) animation.start()
                    }
                }
                val interaction = remember { MutableInteractionSource() }
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .clickable(
                            interactionSource = interaction,
                            indication = LocalIndication.current,
                            role = Role.Image,
                            onClick = {
                                val url = verifiedViewerUrl ?: return@clickable
                                onOpenImageViewer(
                                    buildGalleryLaunchArgs(
                                        clickedUrl = url,
                                        floorPostId = floorPostId,
                                        gallery = latestThreadGallery,
                                        sourceBoundsInWindow = layoutTracker.boundsInWindow(),
                                        imageIndexInFloor = latestMatchedIndex,
                                        fallbackBoundsKey = latestBoundsKey,
                                        clickedFileSizeBytes = image.fileSizeBytes,
                                        clickedThumbnailUrl = actualThumb?.takeIf { it != url } ?: displayUrl,
                                    ),
                                )
                            },
                        ),
                ) {
                    Image(
                        painter = painter,
                        contentDescription = null,
                        alignment = Alignment.TopCenter,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize().then(
                            if (animatedAlpha == null) Modifier else Modifier.graphicsLayer { alpha = animatedAlpha.value },
                        ),
                    )
                    if (current.thumbnail) {
                        ThumbnailBadge(
                            modifier = Modifier.align(Alignment.BottomEnd),
                            upgradingUrl = displayUrl.takeIf {
                                loadingTarget.value && it == verifiedViewerUrl && !viewerVisible && layoutTracker.position == ImagePosition.Visible
                            },
                            retry = current.retryUpgrade,
                            onRetry = {
                                loadState = current.copy(retryUpgrade = false)
                                loadToken = abs(loadToken) + 1
                            },
                        )
                    }
                }
            }
            PostImageLoadState.TapToLoad -> TapToLoadContent(
                hintPosition = layoutTracker.hintPosition,
                fileSizeBytes = image.fileSizeBytes,
                onTapLoad = {
                    loadState = PostImageLoadState.Loading(userInitiated = true)
                    loadToken = abs(loadToken) + 1
                },
            )
            is PostImageLoadState.Loading -> if (!viewerVisible && layoutTracker.position == ImagePosition.Visible) {
                val loadingUrl = when {
                    loadingTarget.value -> displayUrl
                    loadingFallback.value -> fallbackUrl
                    else -> null
                }
                InlineImageProgress(
                    hintPosition = layoutTracker.hintPosition,
                    url = loadingUrl,
                    thumbnail = loadingUrl != null && loadingUrl == actualThumb,
                    cancellable = current.userInitiated,
                ) {
                    loadToken = -abs(loadToken).coerceAtLeast(1)
                    loadState = PostImageLoadState.TapToLoad
                }
            }
            is PostImageLoadState.Failed -> FailedImageContent(
                hintPosition = layoutTracker.hintPosition,
                canRetry = current.canRetry,
                onRetry = {
                    loadState = PostImageLoadState.Loading(userInitiated = initialMode == ImageLoadMode.ClickToLoad)
                    loadToken = abs(loadToken) + 1
                },
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TapToLoadContent(hintPosition: Modifier, fileSizeBytes: Long, onTapLoad: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val interaction = remember { MutableInteractionSource() }
    val sizeText = remember(fileSizeBytes) { ImageSizeFormatter.formatOrNull(fileSizeBytes) }
    val baseLabel = stringResource(R.string.thread_detail_image_placeholder)
    val label = if (sizeText != null) {
        stringResource(R.string.thread_media_tap_to_load_with_size, sizeText)
    } else {
        baseLabel
    }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .defaultMinSize(minHeight = 48.dp)
            .hiPressScale(interaction)
            .clickable(interactionSource = interaction, indication = LocalIndication.current, role = Role.Button, onClick = onTapLoad)
            .padding(16.dp)
            .then(hintPosition),
        contentAlignment = Alignment.Center,
    ) {
        if (sizeText != null && label.startsWith(baseLabel)) {
            val sizePart = label.removePrefix(baseLabel)
            FlowRow(
                horizontalArrangement = Arrangement.Center,
                verticalArrangement = Arrangement.Center,
                modifier = Modifier.clearAndSetSemantics { text = AnnotatedString(label) },
            ) {
                Text(text = baseLabel, style = MaterialTheme.typography.labelLarge, color = cs.onSurfaceVariant, textAlign = TextAlign.Center)
                Text(text = sizePart, style = MaterialTheme.typography.labelLarge, color = cs.onSurfaceVariant, maxLines = 1, softWrap = false)
            }
        } else {
            Text(text = label, style = MaterialTheme.typography.labelLarge, color = cs.onSurfaceVariant, textAlign = TextAlign.Center)
        }
    }
}

@Composable
private fun ThumbnailBadge(modifier: Modifier, upgradingUrl: String?, retry: Boolean, onRetry: () -> Unit) {
    val label = stringResource(R.string.image_thumbnail)
    val bytes = imageBytes(upgradingUrl)
    val text = when {
        retry -> stringResource(R.string.image_thumbnail_retry)
        bytes != null -> "$label · ${imageProgressLabel(bytes.fraction, bytes.read)}"
        upgradingUrl != null && HiTheme.state.eInkMode -> "$label · ${stringResource(R.string.image_loading)}"
        else -> label
    }
    val interaction = if (retry) remember { MutableInteractionSource() } else null
    Box(modifier.then(if (interaction != null) Modifier.defaultMinSize(minHeight = 48.dp)
        .clickable(interaction, indication = null, role = Role.Button, onClick = onRetry) else Modifier)
        .padding(8.dp), contentAlignment = Alignment.Center) {
        Surface(shape = HiShapeTokens.Full, color = Color.Black.copy(alpha = if (HiTheme.state.eInkMode) 1f else 0.58f)) {
            Row(Modifier.then(if (interaction != null) Modifier.indication(interaction, LocalIndication.current) else Modifier)
                .padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                if (upgradingUrl != null && bytes?.fraction == null && !HiTheme.state.eInkMode) {
                    HiLoadingSpinner(Modifier.size(12.dp), 1.5.dp, Color.White, Color.Gray)
                }
                Text(text, style = MaterialTheme.typography.labelSmall, color = Color.White)
            }
        }
    }
}

@Composable
private fun InlineImageProgress(
    hintPosition: Modifier,
    url: String?,
    thumbnail: Boolean,
    cancellable: Boolean,
    onCancel: () -> Unit,
) {
    // 自动加载仅在可见且未快速命中缓存时提示。手动点按后立即提供取消入口。
    var visible by remember { mutableStateOf(false) }
    if (!cancellable && !visible) {
        LaunchedEffect(Unit) {
            delay(HiMotion.loadingShowDelay)
            visible = true
        }
        return
    }
    val bytes = imageBytes(url)
    val fraction = bytes?.fraction
    val label = imageProgressLabel(fraction, bytes?.read ?: 0L)
    val cs = MaterialTheme.colorScheme
    val eInk = HiTheme.state.eInkMode
    val modifier = Modifier.fillMaxSize()
    val target = if (!cancellable) modifier else {
        val cancelDesc = stringResource(R.string.thread_media_loading_cancel)
        val interaction = remember { MutableInteractionSource() }
        modifier.semantics(mergeDescendants = true) { contentDescription = cancelDesc }
            .hiPressScale(interaction)
            .clickable(interactionSource = interaction, indication = LocalIndication.current, role = Role.Button, onClick = onCancel)
    }
    Box(target, contentAlignment = Alignment.Center) {
        Row(
            modifier = hintPosition,
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (!eInk || cancellable) {
                Box(Modifier.size(if (!cancellable) 20.dp else 28.dp), contentAlignment = Alignment.Center) {
                    if (!eInk) {
                        if (fraction == null) HiLoadingSpinner(Modifier.fillMaxSize(), strokeWidth = 2.dp)
                        else CircularProgressIndicator({ fraction }, Modifier.fillMaxSize(), strokeWidth = 2.dp)
                    }
                    if (cancellable) Icon(Icons.Filled.Close, null, Modifier.size(16.dp), tint = cs.onSurfaceVariant)
                }
            }
            Text(
                if (thumbnail) "${stringResource(R.string.image_thumbnail)} · $label" else label,
                style = MaterialTheme.typography.labelMedium,
                color = cs.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun FailedImageContent(hintPosition: Modifier, canRetry: Boolean, onRetry: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Column(
        modifier = Modifier.fillMaxSize().padding(16.dp).then(hintPosition),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            text = stringResource(R.string.thread_media_load_failed),
            style = MaterialTheme.typography.bodyMedium,
            color = cs.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        if (canRetry) {
            val retryInteraction = remember { MutableInteractionSource() }
            Spacer(Modifier.height(12.dp))
            FilledTonalButton(
                onClick = onRetry,
                interactionSource = retryInteraction,
                shape = HiShapeTokens.Small,
                border = hiTonalButtonBorder(HiTheme.state.eInkMode),
                modifier = Modifier.defaultMinSize(minWidth = 88.dp, minHeight = 48.dp).hiPressScale(retryInteraction),
            ) {
                Text(stringResource(R.string.common_action_retry))
            }
        }
    }
}

@Composable
private fun CompactGoneImageBar(
    viewerUrl: String?,
    canRetry: Boolean,
    onOpenLink: (() -> Unit)?,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val eInkMode = HiTheme.state.eInkMode
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = HiShapeTokens.Small,
        color = if (eInkMode) HiEInkTokens.PaperWhite else cs.surfaceContainerLow.copy(alpha = 0.72f),
        border = BorderStroke(
            if (eInkMode) 1.dp else 0.5.dp,
            if (eInkMode) HiEInkTokens.WireframeBorder else cs.outlineVariant.copy(alpha = 0.45f),
        ),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 36.dp).padding(start = 12.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = stringResource(R.string.thread_media_image_gone),
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            if (onOpenLink != null && viewerUrl != null) {
                androidx.compose.material3.TextButton(
                    onClick = onOpenLink,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                    modifier = Modifier.defaultMinSize(minHeight = 36.dp),
                ) {
                    Text(stringResource(R.string.thread_media_open_url), style = MaterialTheme.typography.labelMedium)
                }
            }
            if (canRetry) {
                androidx.compose.material3.TextButton(
                    onClick = onRetry,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                    modifier = Modifier.defaultMinSize(minHeight = 36.dp),
                ) {
                    Text(stringResource(R.string.common_action_retry), style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
}
