package net.jejer.hipda.feature.threaddetail

import net.jejer.hipda.feature.threaddetail.interact.extractFloorPlainText
import android.os.SystemClock
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.List
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlin.math.abs
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import net.jejer.hipda.R
import net.jejer.hipda.data.favorite.FavoriteKind
import net.jejer.hipda.data.network.access.ChallengeState
import net.jejer.hipda.data.readlater.ReadLaterEntry
import net.jejer.hipda.data.readlater.ReadLaterStore
import net.jejer.hipda.data.settings.ThreadTopBarAction
import net.jejer.hipda.feature.app.FeatureTip
import net.jejer.hipda.feature.app.LocalReadLater
import net.jejer.hipda.feature.app.ReadLaterFinishPromptCard
import net.jejer.hipda.ui.shell.ForumMetadataRegistry
import net.jejer.hipda.data.threaddetail.ThreadDetailFloorItem
import net.jejer.hipda.feature.common.*
import net.jejer.hipda.feature.compose.*
import net.jejer.hipda.feature.routing.DefaultPostLinkDispatcher
import net.jejer.hipda.feature.threaddetail.body.LocalReplyPreviewLoader
import net.jejer.hipda.feature.threaddetail.chrome.*
import net.jejer.hipda.feature.threaddetail.interact.FloorContextMenuOverlay
import net.jejer.hipda.feature.threaddetail.interact.FloorDeleteConfirmDialog
import net.jejer.hipda.feature.threaddetail.interact.FloorTextSelectionDialog
import net.jejer.hipda.feature.threaddetail.interact.FloorWarningDialog
import net.jejer.hipda.feature.threaddetail.interact.ThreadPollCard
import net.jejer.hipda.feature.threaddetail.interact.buildSafePostUrl
import net.jejer.hipda.feature.threaddetail.interact.copyFloorPlainTextToClipboard
import net.jejer.hipda.feature.threaddetail.interact.shareFloorPlainText
import net.jejer.hipda.feature.threaddetail.export.ThreadExportSheet
import net.jejer.hipda.feature.threaddetail.media.AboveViewportHeightCompensationAuthority
import net.jejer.hipda.feature.threaddetail.media.ActiveInlineVideoController
import net.jejer.hipda.feature.threaddetail.media.LocalAboveViewportHeightCompensationAuthority
import net.jejer.hipda.feature.threaddetail.media.LocalActiveInlineVideoController
import net.jejer.hipda.feature.imageviewer.LocalImageFloorJump
import net.jejer.hipda.feature.threaddetail.media.LocalThreadImageGallery
import net.jejer.hipda.feature.threaddetail.media.LocalThreadImageRequests
import net.jejer.hipda.feature.threaddetail.media.rememberThreadImageRequests
import net.jejer.hipda.feature.threaddetail.media.extractThreadGalleryItems
import net.jejer.hipda.parser.common.DiscuzUrlHelper
import net.jejer.hipda.parser.threaddetail.PostFloor
import net.jejer.hipda.ui.challenge.ChallengeStatusView
import net.jejer.hipda.ui.designsystem.HiEInkTokens
import net.jejer.hipda.ui.designsystem.HiShapeTokens
import net.jejer.hipda.ui.designsystem.HiTheme
import net.jejer.hipda.ui.designsystem.copyPlainTextToClipboard
import net.jejer.hipda.ui.designsystem.findComponentActivity
import net.jejer.hipda.ui.designsystem.hiFloatingBorderColor
import net.jejer.hipda.ui.designsystem.hiTopSafeBar
import net.jejer.hipda.ui.designsystem.glass.hiGlassSource
import net.jejer.hipda.ui.designsystem.glass.rememberHiGlassState
import net.jejer.hipda.ui.designsystem.motion.HiAnimatedContent
import net.jejer.hipda.ui.designsystem.motion.HiMotion
import net.jejer.hipda.ui.designsystem.motion.hiFadeIn
import net.jejer.hipda.ui.designsystem.motion.hiFadeOut
import net.jejer.hipda.ui.designsystem.motion.hiSlideInVertically
import net.jejer.hipda.ui.designsystem.motion.hiSlideOutVertically
import net.jejer.hipda.ui.designsystem.state.*
import net.jejer.hipda.ui.designsystem.topbar.rememberHiScrollToTopAction
import net.jejer.hipda.ui.shell.rememberScrollHideBarController

private enum class DetailBodySlot { CHALLENGE, PENDING, SKELETON, ERROR, EMPTY, CONTENT }

private const val FLOOR_KEY_PREFIX = "floor:"
private const val KEY_PREPEND_HEADER = "thread_prepend_header"
private const val KEY_TITLE_HEADER = "thread_title_header"
private const val KEY_THREAD_TIP = "thread_feature_tip"
private val TitleBottomPadding = 6.dp
private const val KEY_APPEND_FOOTER = "thread_append_footer"
private const val PREFETCH_FLOOR_THRESHOLD = 5
private const val LANDING_ANCHOR_WINDOW_MS = 5_000L

@Composable
private fun ThreadTitleDialog(title: String, onDismiss: () -> Unit, onCopied: () -> Unit) {
    val context = LocalContext.current
    val copyLabel = stringResource(R.string.later_copy_title)
    var copyFailed by remember(title) { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    title,
                    modifier = Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    stringResource(R.string.thread_detail_title_tip),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (copyFailed) {
                    Text(stringResource(R.string.thread_detail_title_copy_failed), color = MaterialTheme.colorScheme.error)
                }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.thread_detail_action_close)) } },
        confirmButton = {
            TextButton(onClick = {
                if (copyPlainTextToClipboard(context, copyLabel, title)) {
                    onDismiss()
                    onCopied()
                } else copyFailed = true
            }) { Text(copyLabel) }
        },
    )
}

private fun hasTitleHeader(uiState: ThreadDetailUiState, resolvedTitle: String): Boolean =
    !uiState.showPrependHeader &&
        uiState.floors.firstOrNull()?.floor?.floor == 1 &&
        resolvedTitle.isNotBlank()

private fun leadingItemCount(
    uiState: ThreadDetailUiState,
    resolvedTitle: String,
    hasTipBanner: Boolean = false,
): Int = (if (uiState.showPrependHeader || hasTitleHeader(uiState, resolvedTitle)) 1 else 0) +
    (if (hasTipBanner) 1 else 0)

private fun firstVisibleFloor(listState: LazyListState): LazyListItemInfo? {
    val visible = listState.layoutInfo.visibleItemsInfo
    return visible.firstOrNull { it.offset + it.size > 0 && (it.key as? String)?.startsWith(FLOOR_KEY_PREFIX) == true }
        ?: visible.firstOrNull { (it.key as? String)?.startsWith(FLOOR_KEY_PREFIX) == true }
}

/** 只在本次追更页面保留分界所需的行距和末屏实际欠缺的高度。 */
private data class ReplySpacing(val postId: String, val tail: Dp)

private fun LazyListItemInfo.inReadingArea(layout: LazyListLayoutInfo): Boolean =
    offset + size > 0 && offset < layout.viewportEndOffset - layout.afterContentPadding

/**
 * 详情列表同帧单一滚动权威控制器（闭合 `R-BATCH5 B4-E2a ①`、`V-E2b`、`R-E2b S3`、`R-E2d S2-R2` 与 `V-E2c F1/F2/F3`）：
 * - 全文件唯一持有 `LazyListState` 滚动写入权限（向上插页锚定、首楼越顶图片高度补偿、`PendingScrollTarget` 首帧同步跳楼/回原楼、
 *   跳楼落定窗口目标锚定补偿、头部失败行露出）；
 * - 以不可变 `LazyListLayoutInfo` 引用作为未重测帧纪元，同一帧内统一仲裁向上插页与越顶图片高度变化，绝不跨帧重复叠加；
 * - 跨会话（`!sameSession`）同步清空帧纪元状态、`pendingFloorKey` 与跳楼落定锚点；
 * - 跳楼与退出过滤回原楼严格按稳定键 `floor:$targetPid` 在 `LazyColumn` 首帧测量前同步落位（不依赖滞后一帧的 `LaunchedEffect`）。
 */
private class PrependAnchorController(initialGeneration: Long, initialLeadingCount: Int, initialEpoch: Long) {
    private var handledGeneration: Long = initialGeneration
    private var lastLeadingCount: Int = initialLeadingCount
    private var lastResetEpoch: Long = initialEpoch
    private var handledPendingScrollId: Long = -1L
    private var pendingFloorKey: String? = null
    private var pendingTargetOffsetPx: Int = 0
    private var activeLayoutInfo: LazyListLayoutInfo? = null
    private var activeAnchorKey: String? = null
    private var activeTargetIndex: Int = -1
    private var activeTargetScrollOffset: Int = 0
    private var activeImageDeltaFloorKey: String? = null
    private var activeImageDeltaPx: Int = 0

    // F3：跳楼落定窗口锚点——在用户手动滚动/外部滚位改变/5s 超时/新导航之前，把目标楼层当作锚点，
    // 当上方视口内图片变高推挤目标楼层时，由本单一权威同步补偿偏移，使目标楼层保持在原位。
    private var landingAnchorKey: String? = null
    private var landingTargetOffsetPx: Int? = null
    private var landingDeadlineUptimeMs: Long = 0L
    private var lastSettledFirstIndex: Int = -1
    private var lastSettledFirstOffset: Int = -1
    private var isApplyingLandingDelta: Boolean = false

    private fun clearPending() {
        pendingFloorKey = null
        pendingTargetOffsetPx = 0
    }

    private fun clearFrameAuthorityState() {
        activeAnchorKey = null
        activeTargetIndex = -1
        activeTargetScrollOffset = 0
        activeImageDeltaFloorKey = null
        activeImageDeltaPx = 0
    }

    private fun armLandingAnchor(floorKey: String) {
        landingAnchorKey = floorKey
        landingTargetOffsetPx = null
        landingDeadlineUptimeMs = SystemClock.uptimeMillis() + LANDING_ANCHOR_WINDOW_MS
        lastSettledFirstIndex = -1
        lastSettledFirstOffset = -1
    }

    fun clearLandingAnchor() {
        landingAnchorKey = null
        landingTargetOffsetPx = null
        landingDeadlineUptimeMs = 0L
        lastSettledFirstIndex = -1
        lastSettledFirstOffset = -1
    }

    /** 每次 `measureAndLayout` 产生新的 `LazyListLayoutInfo` 实例后自动失效上一帧增量，彻底杜绝跨帧重复补偿。 */
    private fun ensureLayoutEpoch(layoutInfo: LazyListLayoutInfo) {
        if (activeLayoutInfo !== layoutInfo) {
            activeLayoutInfo = layoutInfo
            clearFrameAuthorityState()
        }
    }

    fun onAboveViewportImageHeightDelta(floorPostId: String, deltaPx: Int, listState: LazyListState) {
        val layoutInfo = listState.layoutInfo
        ensureLayoutEpoch(layoutInfo)
        val floorKey = "$FLOOR_KEY_PREFIX$floorPostId"
        val floorItem = layoutInfo.visibleItemsInfo.firstOrNull { it.key == floorKey } ?: return

        val baseIndex: Int
        val baseOffset: Int
        if (activeAnchorKey != null) {
            if (activeAnchorKey != floorKey) return
            baseIndex = activeTargetIndex
            baseOffset = activeTargetScrollOffset
        } else {
            if (listState.firstVisibleItemIndex != floorItem.index) return
            baseIndex = floorItem.index
            baseOffset = listState.firstVisibleItemScrollOffset
        }

        if (activeImageDeltaFloorKey == floorKey) {
            activeImageDeltaPx += deltaPx
        } else {
            activeImageDeltaFloorKey = floorKey
            activeImageDeltaPx = deltaPx
        }
        val nextOffset = (baseOffset + deltaPx).coerceAtLeast(0)
        if (activeAnchorKey != null) activeTargetScrollOffset = nextOffset
        if (landingAnchorKey != null) {
            lastSettledFirstIndex = baseIndex
            lastSettledFirstOffset = nextOffset
        }
        listState.requestScrollToItem(index = baseIndex, scrollOffset = nextOffset)
    }

    fun syncBeforeMeasure(
        uiState: ThreadDetailUiState,
        resolvedTitle: String,
        listState: LazyListState,
        onConsumePendingScroll: (Long) -> Unit,
        hasTipBanner: Boolean,
        readingHeight: Int,
    ) {
        val layoutInfo = listState.layoutInfo
        ensureLayoutEpoch(layoutInfo)
        val genChanged = uiState.prependGeneration != handledGeneration
        val sameSession = uiState.resetEpoch == lastResetEpoch
        val leadingCount = leadingItemCount(uiState, resolvedTitle, hasTipBanner)
        val headerChanged = sameSession && leadingCount != lastLeadingCount && uiState.prependError == null && uiState.pendingScroll == null
        handledGeneration = uiState.prependGeneration
        lastLeadingCount = leadingCount
        lastResetEpoch = uiState.resetEpoch
        if (!sameSession) {
            clearFrameAuthorityState()
            clearPending()
            clearLandingAnchor()
        }

        // F1/F2：在 LazyColumn 首次测量之前同步落地非平滑 PendingScrollTarget（跨页/本页跳楼、退出只看回原楼、翻页/切 tid），
        // 彻底消除首帧先闪第 0 项/原过滤首项/offset=0 再跳动的 1 帧闪烁。
        val pending = uiState.pendingScroll
        if (pending != null && !pending.smooth && !uiState.isLoading && uiState.floors.isNotEmpty() && pending.id != handledPendingScrollId) {
            handledPendingScrollId = pending.id
            clearPending()
            clearFrameAuthorityState()
            if (pending.alignToEnd) {
                // 对齐末楼下方的页脚，即使末楼超过一屏也能看到结尾。
                clearLandingAnchor()
                listState.requestScrollToItem(leadingCount + uiState.floors.size)
                onConsumePendingScroll(pending.id)
                return
            }
            val idx = pending.startOfPage?.let { page ->
                if (uiState.latestFirst) {
                    uiState.floors.indexOfFirst { it.floor.page == page && it.floor.floor != 1 }.takeIf { it >= 0 }
                        ?: run { onConsumePendingScroll(pending.id); return }
                } else uiState.floors.indexOfFirst { it.floor.page >= page }.takeIf { it >= 0 } ?: uiState.floors.lastIndex
            } ?: pending.postId?.let { pid -> uiState.floors.indexOfFirst { it.postId == pid }.takeIf { it >= 0 } } ?: 0
            val matched = pending.postId == null || uiState.floors.getOrNull(idx)?.postId == pending.postId
            val resolvedOffset = if (matched) pending.scrollOffset.coerceAtLeast(0) else 0
            val landOnTitleHeader = hasTitleHeader(uiState, resolvedTitle) &&
                idx == 0 && resolvedOffset == 0 && pending.highlightPostId == null
            val targetIndex = if (landOnTitleHeader) 0 else leadingCount + idx
            val targetOffset = when {
                landOnTitleHeader -> 0
                matched && pending.postId != null && pending.postId == uiState.landingPid -> -readingHeight / 2
                else -> resolvedOffset
            }
            if (pending.highlightPostId != null && matched) {
                armLandingAnchor("$FLOOR_KEY_PREFIX${pending.highlightPostId}")
            } else {
                clearLandingAnchor()
            }
            listState.requestScrollToItem(index = targetIndex, scrollOffset = targetOffset)
            onConsumePendingScroll(pending.id)
            return
        }

        if (!genChanged && !headerChanged) return
        if (!genChanged && headerChanged && hasTitleHeader(uiState, resolvedTitle) && listState.firstVisibleItemIndex == 0) {
            return
        }
        if (uiState.floors.isEmpty()) { clearPending(); return }
        val visibleItems = layoutInfo.visibleItemsInfo
        val anchorItem = firstVisibleFloor(listState) ?: return
        val anchorKey = anchorItem.key as String
        val newFloorIndex = uiState.floors.indexOfFirst { it.postId == anchorKey.removePrefix(FLOOR_KEY_PREFIX) }
        if (newFloorIndex < 0) return

        val newListIndex = leadingCount + newFloorIndex
        val anchorOffset = anchorItem.offset
        if (anchorOffset <= 0) {
            clearPending()
            val sameFrameImageDelta = if (activeImageDeltaFloorKey == anchorKey) activeImageDeltaPx else 0
            // R-E2b S3：当 anchorItem 恰为当前首可见项时优先读取 listState.firstVisibleItemScrollOffset
            // （已含同帧越顶图片增量或直接偏移更新，避免重复叠加两份 sameFrameImageDelta）。
            val sameItemScrollOffset = anchorItem.index == listState.firstVisibleItemIndex
            val targetScrollOffset = if (sameItemScrollOffset) {
                listState.firstVisibleItemScrollOffset
            } else {
                (-anchorOffset + sameFrameImageDelta).coerceAtLeast(0)
            }
            activeAnchorKey = anchorKey
            activeTargetIndex = newListIndex
            activeTargetScrollOffset = targetScrollOffset
            val primaryKey = visibleItems.firstOrNull { it.offset + it.size > 0 }?.key
            val hasPendingScrollDelta = sameFrameImageDelta != 0 || (sameItemScrollOffset && targetScrollOffset != -anchorOffset)
            if (hasPendingScrollDelta || !(primaryKey == anchorKey && listState.isScrollInProgress)) {
                if (landingAnchorKey != null) {
                    lastSettledFirstIndex = newListIndex
                    lastSettledFirstOffset = targetScrollOffset
                }
                listState.requestScrollToItem(index = newListIndex, scrollOffset = targetScrollOffset)
            }
        } else {
            pendingFloorKey = anchorKey
            pendingTargetOffsetPx = anchorOffset
            activeAnchorKey = anchorKey
            activeTargetIndex = newListIndex
            activeTargetScrollOffset = 0
            if (landingAnchorKey != null) {
                lastSettledFirstIndex = newListIndex
                lastSettledFirstOffset = 0
            }
            listState.requestScrollToItem(index = newListIndex, scrollOffset = 0)
        }
    }

    fun onFloorLayoutPositioned(
        uiState: ThreadDetailUiState,
        resolvedTitle: String,
        listState: LazyListState,
        hasTipBanner: Boolean = false,
    ) {
        applyPendingPositiveOffset(listState)
        stabilizeLandingAnchor(uiState, resolvedTitle, listState, hasTipBanner)
    }

    private fun applyPendingPositiveOffset(listState: LazyListState) {
        val floorKey = pendingFloorKey ?: return
        val targetOffset = pendingTargetOffsetPx
        if (targetOffset <= 0) { clearPending(); return }
        val currentItem = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.key == floorKey } ?: return
        val delta = targetOffset - currentItem.offset
        clearPending()
        if (delta > 0 && listState.canScrollBackward) listState.dispatchRawDelta(-delta.toFloat())
    }

    private fun stabilizeLandingAnchor(
        uiState: ThreadDetailUiState,
        resolvedTitle: String,
        listState: LazyListState,
        hasTipBanner: Boolean = false,
    ) {
        val anchorKey = landingAnchorKey ?: return
        if (isApplyingLandingDelta) return
        val pending = uiState.pendingScroll
        if (uiState.isLoading || (pending != null && pending.id != handledPendingScrollId) || uiState.floors.isEmpty()) return
        if (SystemClock.uptimeMillis() > landingDeadlineUptimeMs) {
            clearLandingAnchor()
            return
        }
        val targetPostId = anchorKey.removePrefix(FLOOR_KEY_PREFIX)
        val targetFloorIdx = uiState.floors.indexOfFirst { it.postId == targetPostId }
        if (targetFloorIdx < 0) {
            clearLandingAnchor()
            return
        }
        val targetListIdx = leadingItemCount(uiState, resolvedTitle, hasTipBanner) + targetFloorIdx
        val visible = listState.layoutInfo.visibleItemsInfo
        if (visible.isEmpty()) return

        val currentItem = visible.firstOrNull { it.key == anchorKey }
        val baselineOffset = landingTargetOffsetPx
        if (baselineOffset == null) {
            if (currentItem != null) {
                landingTargetOffsetPx = currentItem.offset
                lastSettledFirstIndex = listState.firstVisibleItemIndex
                lastSettledFirstOffset = listState.firstVisibleItemScrollOffset
            }
            return
        }

        if (currentItem != null && currentItem.offset == baselineOffset) {
            lastSettledFirstIndex = listState.firstVisibleItemIndex
            lastSettledFirstOffset = listState.firstVisibleItemScrollOffset
            return
        }

        // 若 (firstVisibleItemIndex, firstVisibleItemScrollOffset) 已在非本控制器驱动下独立改变，说明发生了外部/用户滚动，立即退出落定窗口。
        if (lastSettledFirstIndex >= 0 &&
            (listState.firstVisibleItemIndex != lastSettledFirstIndex || listState.firstVisibleItemScrollOffset != lastSettledFirstOffset)
        ) {
            clearLandingAnchor()
            return
        }

        isApplyingLandingDelta = true
        try {
            repeat(6) {
                val curVisible = listState.layoutInfo.visibleItemsInfo
                if (curVisible.isEmpty()) return
                val item = curVisible.firstOrNull { it.key == anchorKey }
                if (item != null) {
                    val drift = item.offset - baselineOffset
                    if (drift == 0) return
                    val canMove = if (drift > 0) listState.canScrollForward else listState.canScrollBackward
                    if (!canMove) return
                    val consumed = listState.dispatchRawDelta(drift.toFloat())
                    if (abs(consumed) < 0.5f) return
                } else {
                    val last = curVisible.last()
                    val first = curVisible.first()
                    if (last.index < targetListIdx && listState.canScrollForward) {
                        val step = (last.offset + last.size - baselineOffset).coerceAtLeast(120)
                        val consumed = listState.dispatchRawDelta(step.toFloat())
                        if (abs(consumed) < 0.5f) return
                    } else if (first.index > targetListIdx && listState.canScrollBackward) {
                        val step = (baselineOffset - first.offset).coerceAtLeast(120)
                        val consumed = listState.dispatchRawDelta(-step.toFloat())
                        if (abs(consumed) < 0.5f) return
                    } else {
                        return
                    }
                }
            }
        } finally {
            isApplyingLandingDelta = false
            lastSettledFirstIndex = listState.firstVisibleItemIndex
            lastSettledFirstOffset = listState.firstVisibleItemScrollOffset
        }
    }

    /** 统一经由单一滚动权威露出顶部失败重试行。 */
    suspend fun revealPrependErrorHeader(listState: LazyListState) {
        clearPending()
        clearFrameAuthorityState()
        clearLandingAnchor()
        listState.scrollToItem(0, 0)
    }

    /** 统一经由单一滚动权威平滑滚至末页新增回复楼层（减动效 0ms 一步到位）。 */
    suspend fun smoothScrollPendingTarget(
        uiState: ThreadDetailUiState,
        resolvedTitle: String,
        listState: LazyListState,
        reducedMotion: Boolean,
        onConsumePendingScroll: (Long) -> Unit,
        hasTipBanner: Boolean = false,
    ) {
        val pending = uiState.pendingScroll ?: return
        if (!pending.smooth || uiState.isLoading || uiState.floors.isEmpty() || pending.id == handledPendingScrollId) return
        handledPendingScrollId = pending.id
        clearPending()
        clearFrameAuthorityState()
        clearLandingAnchor()
        val idx = pending.postId?.let { pid -> uiState.floors.indexOfFirst { it.postId == pid }.takeIf { it >= 0 } }
            ?: uiState.floors.lastIndex
        val targetIndex = leadingItemCount(uiState, resolvedTitle, hasTipBanner) + idx
        if (reducedMotion) {
            listState.scrollToItem(targetIndex, 0)
        } else {
            listState.animateScrollToItem(targetIndex, 0)
        }
        onConsumePendingScroll(pending.id)
    }

    /** 常规窗口唤起快速回复面板时按需微调滚动，使正在阅读或被引用的目标楼层露出于面板上方。 */
    suspend fun keepFloorVisibleAboveSheet(
        targetPostId: String?,
        occupiedBottomPx: Float,
        topClearancePx: Float,
        listState: LazyListState,
        reducedMotion: Boolean,
    ) {
        if (occupiedBottomPx <= 0f) return
        val layoutInfo = listState.layoutInfo
        val viewportHeight = (layoutInfo.viewportEndOffset - layoutInfo.viewportStartOffset).toFloat()
        val safeBottom = viewportHeight - occupiedBottomPx
        if (safeBottom <= topClearancePx + 24f) return
        val visibleFloors = layoutInfo.visibleItemsInfo.filter { (it.key as? String)?.startsWith(FLOOR_KEY_PREFIX) == true }
        val targetItem = targetPostId?.let { pid -> visibleFloors.firstOrNull { it.key == "$FLOOR_KEY_PREFIX$pid" } }
            ?: firstVisibleFloor(listState)
            ?: return
        val itemTop = (layoutInfo.beforeContentPadding + targetItem.offset).toFloat()
        val itemBottom = itemTop + targetItem.size
        if (itemBottom <= safeBottom) return
        val maxLiftKeepingTopVisible = (itemTop - topClearancePx).coerceAtLeast(0f)
        val delta = minOf(itemBottom - safeBottom, maxLiftKeepingTopVisible)
        if (delta <= 1f || !listState.canScrollForward) return
        clearLandingAnchor()
        if (reducedMotion) {
            listState.scrollBy(delta)
        } else {
            listState.animateScrollBy(delta, HiMotion.spatialDefault())
        }
    }
}

private fun resolveFloorIndex(item: LazyListItemInfo?, floors: List<ThreadDetailFloorItem>, headerCount: Int): Int {
    val key = item?.key as? String ?: return -1
    if (!key.startsWith(FLOOR_KEY_PREFIX)) return -1
    val postId = key.removePrefix(FLOOR_KEY_PREFIX)
    val guessed = item.index - headerCount
    return if (floors.getOrNull(guessed)?.postId == postId) guessed else floors.indexOfFirst { it.postId == postId }
}

private data class ScrollWindow(
    val resetEpoch: Long,
    val prependGeneration: Long,
    val firstFloorIndex: Int,
    val firstOffset: Int,
    val lastFloorIndex: Int,
    val totalFloors: Int,
    val hasPrev: Boolean,
    val hasNext: Boolean,
    val ready: Boolean,
    val hasPendingScroll: Boolean,
)

/** 帖子详情核心完整面板（M5 `E2a`/`E2d`/`E2c`/`E4`/`E5`，严格保持 `E0` 锁定顶层签名、`floor:$postId` 主键与 `PrependAnchorController` 单一滚动权威）。 */
@Composable
fun ThreadDetailPane(
    args: ThreadNavArgs,
    chromeSpec: DetailChromeSpec,
    onBack: () -> Unit,
    onOpenLogin: () -> Unit,
    modifier: Modifier = Modifier,
    listState: LazyListState = rememberLazyListState(),
    contentPadding: PaddingValues = PaddingValues(0.dp),
    onOpenImageViewer: (ImageViewerLaunchArgs) -> Unit = {},
    onOpenReply: ((ReplyRequest) -> Unit)? = null,
    onOpenUserProfile: (uid: String, username: String) -> Unit = { _, _ -> },
    viewModel: ThreadDetailViewModel = viewModel(key = "thread:${args.tid}"),
    quickReplyViewModel: QuickReplyViewModel? = null,
    onExpandToFullEditor: ((FullEditorHandoff) -> Unit)? = null,
    emojiPanelSlot: (@Composable (QuickReplyEmojiPanelHost) -> Unit)? = null,
    onThreadDeleted: (() -> Unit)? = null,
    quickReplyMaxWidthDp: Dp = Dp.Unspecified,
    quickReplyAlignment: Alignment = Alignment.BottomCenter,
    onInlineOverlayStateChanged: ((tid: String, hasInlineOverlay: Boolean) -> Unit)? = null,
    onToolbarClearanceProviderChanged: ((tid: String, provider: (() -> Dp)?) -> Unit)? = null,
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val latestUiState by rememberUpdatedState(uiState)
    val resolvedTitle = if (uiState.tid == args.tid) uiState.title.ifBlank { args.title } else args.title
    val latestResolvedTitle by rememberUpdatedState(resolvedTitle)
    LaunchedEffect(args.tid, args.targetPid, args.openLastPage, args.navSeq) {
        viewModel.bindArgs(args)
    }
    val context = LocalContext.current
    val resources = LocalResources.current
    val density = LocalDensity.current
    val reducedMotion = HiTheme.isReducedMotion
    val eInkMode = HiTheme.state.eInkMode
    val snackbarController = LocalPaneSnackbarController.current
    val coroutineScope = rememberCoroutineScope()
    val detailGlassState = rememberHiGlassState()
    val activeMenuFloorState = remember(args.tid, uiState.tid) { mutableStateOf<PostFloor?>(null) }
    var activeMenuFloor by activeMenuFloorState
    val activeSelectionFloorState = remember(args.tid, uiState.tid) { mutableStateOf<PostFloor?>(null) }
    var activeSelectionFloor by activeSelectionFloorState
    val activeWarningFloorState = remember(args.tid, uiState.tid) { mutableStateOf<PostFloor?>(null) }
    var activeWarningFloor by activeWarningFloorState
    val isJumpBarExpandedState = remember(args.tid) { mutableStateOf(false) }
    var isJumpBarExpanded by isJumpBarExpandedState
    val touchExplorationState = rememberTouchExplorationEnabledState()
    val toolbarForceVisibleState = remember(args.tid, listState, isJumpBarExpandedState, touchExplorationState) {
        derivedStateOf {
            val s = latestUiState
            isJumpBarExpandedState.value || touchExplorationState.value ||
                s.isLoading || s.pendingScroll != null || isThreadListAtEndOrShort(listState)
        }
    }
    val toolbarScrollController = rememberScrollHideBarController(args.tid, snapByDirectionOnReducedMotion = true) { !toolbarForceVisibleState.value }
    val autoHideTopBar = effectiveAutoHideTopBarOnScroll()
    var isTopBarMoreMenuExpanded by remember(args.tid) { mutableStateOf(false) }
    val topBarForceVisibleState = remember(args.tid, listState, touchExplorationState) {
        derivedStateOf {
            val s = latestUiState
            touchExplorationState.value ||
                s.isLoading || s.pendingScroll != null ||
                isTopBarMoreMenuExpanded ||
                !listState.canScrollBackward ||
                isThreadListAtEndOrShort(listState)
        }
    }
    val topBarScrollController = rememberScrollHideBarController(args.tid, snapByDirectionOnReducedMotion = true) {
        autoHideTopBar && !topBarForceVisibleState.value
    }
    // 切到固定顶栏的当帧就忽略旧偏移，随后由 syncMaxOffset(0f) 取消吸附并清零。
    val topBarCollapseOffsetPx = { if (autoHideTopBar) topBarScrollController.hiddenOffsetPx else 0f }
    var activeReplyTarget by rememberSaveable(args.tid, stateSaver = QuickReplyTargetSaver) { mutableStateOf<QuickReplyTarget?>(null) }
    var quickReplyOccupiedBottomDp by remember(args.tid) { mutableStateOf(0.dp) }
    var shouldLiftListForQuickReply by remember(args.tid) { mutableStateOf(false) }
    var showTypographySheet by remember(args.tid) { mutableStateOf(false) }
    var showFullTitle by remember(args.tid) { mutableStateOf(false) }
    val search = remember(args.tid, uiState.currentUserUid, uiState.forumServer) { ThreadSearch() }
    var showExportSheet by remember(args.tid) { mutableStateOf(false) }
    val inlineVideoController = remember(args.tid) { ActiveInlineVideoController() }
    val readingTypographyController = LocalReadingTypographyController.current
    val isQuickReplyOpen = activeReplyTarget != null
    val hasInlineOverlay = isQuickReplyOpen || isJumpBarExpanded || showTypographySheet || showFullTitle || showExportSheet || search.open ||
        activeMenuFloor != null || activeSelectionFloor != null || activeWarningFloor != null || uiState.deleteDialog != null
    DisposableEffect(onInlineOverlayStateChanged, args.tid, hasInlineOverlay) {
        onInlineOverlayStateChanged?.invoke(args.tid, hasInlineOverlay)
        onDispose { onInlineOverlayStateChanged?.invoke(args.tid, false) }
    }
    val effectiveSuppressBottomGlass = chromeSpec.suppressBottomGlass || isQuickReplyOpen

    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle, viewModel, args.tid) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            viewModel.prefetchWhileReading(args.tid) { context.findComponentActivity()?.isChangingConfigurations == true }
        }
    }
    DisposableEffect(args.tid, viewModel) {
        onDispose { viewModel.flushReadingPosition() }
    }

    val isScrolledState = remember(listState) {
        derivedStateOf { listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 0 }
    }
    val tipController = LocalFeatureTipController.current
    val pinnedTopBarActions by viewModel.threadTopBarPinnedActions.collectAsStateWithLifecycle()
    val showThreadTip = tipController?.shouldShow(FeatureTip.THREAD_DETAIL) == true &&
        chromeSpec.showTypographyAction && readingTypographyController != null && hasTitleHeader(uiState, resolvedTitle)
    val latestShowThreadTip by rememberUpdatedState(showThreadTip)
    val titlePaddingPx = with(density) { TitleBottomPadding.roundToPx() }
    val topBarTitleVisibleState = remember(listState, topBarScrollController, autoHideTopBar, titlePaddingPx) {
        derivedStateOf {
            val s = latestUiState
            if (!hasTitleHeader(s, latestResolvedTitle)) return@derivedStateOf true
            val visible = listState.layoutInfo.visibleItemsInfo
            if (visible.isEmpty()) return@derivedStateOf listState.firstVisibleItemIndex > 0
            val titleItem = visible.firstOrNull { it.key == KEY_TITLE_HEADER }
            // 列表偏移以展开时的顶栏下沿为零点，顶栏收起的部分仍能看到正文。
            titleItem == null || titleItem.offset + titleItem.size - titlePaddingPx <= -topBarCollapseOffsetPx()
        }
    }
    val visiblePage by remember(listState) {
        derivedStateOf {
            val s = latestUiState
            if (s.latestFirst) {
                if (!listState.canScrollForward && listState.canScrollBackward && s.firstLoadedPage == 1) {
                    return@derivedStateOf 1
                }
                val visible = listState.layoutInfo.visibleItemsInfo
                val header = leadingItemCount(s, latestResolvedTitle, latestShowThreadTip)
                val reply = visible.firstNotNullOfOrNull { info ->
                    s.floors.getOrNull(info.index - header)?.floor?.takeIf { it.floor != 1 && info.offset + info.size > 0 }
                }
                return@derivedStateOf (reply?.page ?: s.lastLoadedPage).coerceIn(1, s.lastPage.coerceAtLeast(1))
            }
            // 末页只有几楼时上一页仍占着屏幕上部，到底后页码和上翻键应指向末页。
            if (!listState.canScrollForward && listState.canScrollBackward &&
                s.lastLoadedPage == s.lastPage && listState.layoutInfo.visibleItemsInfo.lastOrNull()?.key == KEY_APPEND_FOOTER
            ) return@derivedStateOf s.lastPage
            val floorIdx = resolveFloorIndex(firstVisibleFloor(listState), s.floors, leadingItemCount(s, latestResolvedTitle, latestShowThreadTip))
            (s.floors.getOrNull(floorIdx)?.floor?.page?.takeIf { it > 0 } ?: s.page).coerceIn(1, s.lastPage.coerceAtLeast(1))
        }
    }
    LaunchedEffect(visiblePage) { viewModel.onVisiblePageChanged(visiblePage) }

    val anchorController = remember(listState, uiState.tid) {
        PrependAnchorController(uiState.prependGeneration, leadingItemCount(uiState, resolvedTitle, showThreadTip), uiState.resetEpoch)
    }
    val scrollCompensationAuthority = remember(anchorController, listState) {
        AboveViewportHeightCompensationAuthority { floorPostId, deltaPx ->
            anchorController.onAboveViewportImageHeightDelta(floorPostId, deltaPx, listState)
        }
    }
    val onOpenFloorMenu = remember(activeMenuFloorState) {
        { floor: PostFloor ->
            activeMenuFloorState.value = floor
        }
    }
    val onOpenFloorWarning = remember(activeWarningFloorState) { { floor: PostFloor -> activeWarningFloorState.value = floor } }
    val isAuthorOnly = uiState.filter is ThreadDetailFilterUi.AuthorOnly
    val hasFloors = uiState.floors.isNotEmpty()
    // 切最新会恢复全帖，不能伪装成只看某位用户时的排序。列表的 0 回复也可能已被新楼层更新。
    val canChooseOrder = hasFloors && uiState.filter !is ThreadDetailFilterUi.UserOnly &&
        (uiState.replyTotal != 0 || uiState.lastPage > 1 || uiState.floors.size > 1)
    val showAuthorOnlyAction = canChooseOrder || isAuthorOnly
    // 两个入口都以首个可见楼层为锚点，点下方的楼主回帖也能回到原来的阅读位置。
    val onToggleAuthorOnly = remember(viewModel, listState) {
        {
            val anchor = resolveViewportAnchor(latestUiState, latestResolvedTitle, listState, fallbackToFirst = true, hasTipBanner = latestShowThreadTip)
            viewModel.toggleAuthorOnly(anchor?.postId, anchor?.scrollOffsetPx ?: listState.firstVisibleItemScrollOffset)
        }
    }
    val selectOrder = remember(viewModel, listState) {
        { order: ReadingOrder ->
            val anchor = resolveViewportAnchor(latestUiState, latestResolvedTitle, listState, true, latestShowThreadTip)
            viewModel.switchOrder(order, anchor)
        }
    }
    val scrollToTop = rememberHiScrollToTopAction(listState) {
        if (listState.canScrollBackward) viewModel.finishReplyBoundary()
        anchorController.clearLandingAnchor()
        toolbarScrollController.show()
    }
    val floorPositionedModifier = remember(anchorController, listState) {
        Modifier.onGloballyPositioned { anchorController.onFloorLayoutPositioned(latestUiState, latestResolvedTitle, listState, latestShowThreadTip) }
    }
    val pagingNestedScroll = remember(viewModel, anchorController, listState) {
        object : NestedScrollConnection {
            private var boundaryToken: Long? = null
            private var beforeIndex = 0
            private var beforeOffset = 0
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (source == NestedScrollSource.UserInput && available.y != 0f) {
                    boundaryToken = latestUiState.highlightedFloor?.takeIf { it.isNewReplyBoundary }?.tokenId
                    if (boundaryToken != null) {
                        beforeIndex = listState.firstVisibleItemIndex
                        beforeOffset = listState.firstVisibleItemScrollOffset
                    }
                    anchorController.clearLandingAnchor()
                }
                return Offset.Zero
            }

            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                val s = latestUiState
                val token = boundaryToken
                boundaryToken = null
                if (token != null && source == NestedScrollSource.UserInput && consumed.y != 0f &&
                    (beforeIndex != listState.firstVisibleItemIndex || beforeOffset != listState.firstVisibleItemScrollOffset)
                ) viewModel.onHighlightFinished(token)
                if (!s.isLoading && s.pendingScroll == null && s.floors.isNotEmpty()) {
                    if (available.y > 0f && s.hasPreviousPage) viewModel.loadPreviousPage()
                    else if (available.y < 0f && s.hasNextPage) viewModel.loadNextPage()
                }
                return Offset.Zero
            }
        }
    }

    LaunchedEffect(listState, anchorController) {
        listState.interactionSource.interactions.collect { interaction ->
            if (interaction is DragInteraction.Start) anchorController.clearLandingAnchor()
        }
    }

    LaunchedEffect(listState, viewModel) {
        var seenHighlightToken = -1L
        snapshotFlow {
            val s = latestUiState
            val hl = s.highlightedFloor
            if (hl == null || hl.isNewReplyBoundary || s.isLoading || s.pendingScroll != null) return@snapshotFlow null
            val layout = listState.layoutInfo
            val visible = layout.visibleItemsInfo.any {
                it.key == "$FLOOR_KEY_PREFIX${hl.postId}"
            }
            hl to visible
        }.collect { result ->
            if (result == null) {
                seenHighlightToken = -1L
                return@collect
            }
            val (highlight, visible) = result
            if (visible) seenHighlightToken = highlight.tokenId
            else if (seenHighlightToken == highlight.tokenId) {
                seenHighlightToken = -1L
                viewModel.onHighlightFinished(highlight.tokenId)
            }
        }
    }

    LaunchedEffect(uiState.prependError) {
        if (uiState.prependError != null && uiState.showPrependHeader && listState.firstVisibleItemIndex <= 1 && listState.firstVisibleItemScrollOffset == 0) {
            anchorController.revealPrependErrorHeader(listState)
        }
    }

    val refreshCurrentPageAnchored: () -> Unit = {
        viewModel.refreshCurrentPage(
            resolveViewportAnchor(latestUiState, latestResolvedTitle, listState, fallbackToFirst = true, hasTipBanner = latestShowThreadTip),
        )
    }

    val activeNotice = uiState.notice
    val retryLabel = stringResource(R.string.common_action_retry)
    val activeNoticeMessage = activeNotice?.let { stringResource(it.error.messageRes) }
    val loginActionLabel = stringResource(R.string.common_action_login)
    LaunchedEffect(activeNotice?.id) {
        if (activeNotice == null || activeNoticeMessage == null) return@LaunchedEffect
        val isLoginAction = activeNotice.error.action == UiErrorAction.Login
        val failedOrder = uiState.failedOrder
        val canRetry = failedOrder != null || activeNotice.retryRefresh
        try {
            snackbarController.show(
                message = activeNoticeMessage,
                target = PaneSnackbarTarget.DetailPane,
                actionLabel = when {
                    isLoginAction -> loginActionLabel
                    canRetry -> retryLabel
                    else -> null
                },
                onAction = when {
                    isLoginAction -> onOpenLogin
                    canRetry -> ({
                        if (latestUiState.notice?.id == activeNotice.id) {
                            if (failedOrder != null) selectOrder(failedOrder) else refreshCurrentPageAnchored()
                        }
                    })
                    else -> null
                },
            )
        } finally {
            viewModel.consumeNotice(activeNotice.id)
        }
    }

    val activeSnackbarEvent = uiState.snackbarEvent
    val undoActionLabel = stringResource(R.string.thread_detail_action_undo)
    val favoritedMsg = stringResource(R.string.thread_detail_snackbar_favorited)
    val unfavoritedMsg = stringResource(R.string.thread_detail_snackbar_unfavorited)
    val attentionAddedMsg = stringResource(R.string.thread_detail_snackbar_attention_added)
    val attentionRemovedMsg = stringResource(R.string.thread_detail_snackbar_attention_removed)
    val activeUndoSnackbarJob = remember { mutableStateOf<Job?>(null) }
    LaunchedEffect(uiState.snackbarResetSeq) {
        activeUndoSnackbarJob.value?.cancel()
        activeUndoSnackbarJob.value = null
    }
    LaunchedEffect(activeSnackbarEvent?.id) {
        val event = activeSnackbarEvent ?: return@LaunchedEffect
        viewModel.consumeSnackbarEvent(event.id)
        activeUndoSnackbarJob.value?.cancel()
        activeUndoSnackbarJob.value = coroutineScope.launch {
            when (event) {
                is ThreadDetailSnackbarEvent.FavoriteUndoable -> {
                    val message = when (event.kind) {
                        FavoriteKind.FAVORITE -> if (event.added) favoritedMsg else unfavoritedMsg
                        FavoriteKind.ATTENTION -> if (event.added) attentionAddedMsg else attentionRemovedMsg
                    }
                    try {
                        snackbarController.show(
                            message = message,
                            target = PaneSnackbarTarget.DetailPane,
                            actionLabel = undoActionLabel,
                            onAction = { viewModel.undoFavoriteMutation(event.tokenId) },
                        )
                    } finally {
                        viewModel.expireFavoriteUndo(event.tokenId)
                    }
                }
            }
        }
    }

    LaunchedEffect(listState, viewModel) {
        snapshotFlow {
            val s = latestUiState
            if (s.latestFirst || s.landingPid != null || s.isLoading || s.pendingScroll != null || s.floors.isEmpty()) return@snapshotFlow null
            resolveViewportAnchor(s, latestResolvedTitle, listState, fallbackToFirst = false, hasTipBanner = latestShowThreadTip)
        }.distinctUntilChanged().collect { anchor ->
            anchor?.postId?.let { pid -> viewModel.onReadingPositionChanged(anchor.page, pid, anchor.scrollOffsetPx) }
        }
    }

    LaunchedEffect(listState) {
        var prevEpoch = -1L; var prevPrependGen = -1L; var prevHadPending = false; var prevPos: Pair<Int, Int>? = null
        snapshotFlow {
            val s = latestUiState
            val visible = listState.layoutInfo.visibleItemsInfo
            val header = leadingItemCount(s, latestResolvedTitle, latestShowThreadTip)
            val firstFloor = firstVisibleFloor(listState)
            val lastFloor = visible.lastOrNull { (it.key as? String)?.startsWith(FLOOR_KEY_PREFIX) == true }
            val firstIdx = resolveFloorIndex(firstFloor, s.floors, header)
            ScrollWindow(
                resetEpoch = s.resetEpoch, prependGeneration = s.prependGeneration,
                firstFloorIndex = firstIdx, firstOffset = firstFloor?.let { (-it.offset).coerceAtLeast(0) } ?: 0,
                lastFloorIndex = resolveFloorIndex(lastFloor, s.floors, header), totalFloors = s.floors.size,
                hasPrev = s.hasPreviousPage, hasNext = s.hasNextPage,
                ready = !s.isLoading && s.pendingScroll == null && s.floors.isNotEmpty() && firstIdx >= 0,
                hasPendingScroll = s.pendingScroll != null,
            )
        }.collect { w ->
            if (!w.ready) { if (w.hasPendingScroll) prevHadPending = true; return@collect }
            val curPos = w.firstFloorIndex to w.firstOffset
            if (w.resetEpoch != prevEpoch || prevHadPending || w.prependGeneration != prevPrependGen) {
                prevEpoch = w.resetEpoch; prevPrependGen = w.prependGeneration; prevHadPending = false; prevPos = curPos
                return@collect
            }
            val prev = prevPos; prevPos = curPos
            val movedDown = prev != null && (curPos.first > prev.first || (curPos.first == prev.first && curPos.second > prev.second))
            val movedUp = prev != null && (curPos.first < prev.first || (curPos.first == prev.first && curPos.second < prev.second))
            // 键盘与无障碍翻屏可绕过触摸嵌套滚动。仅在真实滚动期间消费分界，排除重排和定位。
            if ((movedDown || movedUp) && listState.isScrollInProgress) {
                latestUiState.highlightedFloor?.takeIf { it.isNewReplyBoundary }?.let { viewModel.onHighlightFinished(it.tokenId) }
            }
            if (movedDown && w.hasNext && w.lastFloorIndex >= 0) {
                when (w.totalFloors - 1 - w.lastFloorIndex) {
                    0 -> viewModel.loadNextPage()
                    in 1..PREFETCH_FLOOR_THRESHOLD -> viewModel.prefetchReadingPages()
                }
            }
            if (movedUp && w.hasPrev && w.firstFloorIndex <= PREFETCH_FLOOR_THRESHOLD) viewModel.loadPreviousPage()
        }
    }

    val cs = MaterialTheme.colorScheme
    val statusBarTop = WindowInsets.hiTopSafeBar.asPaddingValues().calculateTopPadding()
    val hasActiveFilter = uiState.filter !is ThreadDetailFilterUi.All
    val topClearance = statusBarTop + ThreadDetailTopBarHeight + if (hasActiveFilter) FilterCapsuleBarHeight else 0.dp
    val showChallenge = uiState.floors.isEmpty() && (uiState.challengeState !is ChallengeState.Idle || uiState.challengeFailure != null)
    val argsBound = uiState.tid == args.tid && uiState.tid.isNotBlank()
    val bodySlot = when {
        !argsBound -> DetailBodySlot.PENDING
        showChallenge -> DetailBodySlot.CHALLENGE
        uiState.isLoading && uiState.floors.isEmpty() -> DetailBodySlot.SKELETON
        uiState.error != null && uiState.floors.isEmpty() -> DetailBodySlot.ERROR
        !uiState.isLoading && uiState.floors.isEmpty() -> DetailBodySlot.EMPTY
        else -> DetailBodySlot.CONTENT
    }
    val copiedLabel = stringResource(R.string.thread_detail_menu_copy)
    val copiedSnackbarMessage = stringResource(R.string.thread_detail_snackbar_copied)
    val showCopied: () -> Unit = {
        coroutineScope.launch { snackbarController.show(copiedSnackbarMessage, target = PaneSnackbarTarget.DetailPane) }
    }
    val titleActions = if (resolvedTitle.isBlank()) Modifier else Modifier.combinedClickable(
        onClickLabel = stringResource(R.string.later_full_title),
        onClick = { showFullTitle = true },
        onLongClickLabel = stringResource(R.string.later_scroll_top),
        onLongClick = { if (bodySlot == DetailBodySlot.CONTENT && isScrolledState.value) scrollToTop() },
    )
    if (showFullTitle && resolvedTitle.isNotBlank()) {
        ThreadTitleDialog(resolvedTitle, onDismiss = { showFullTitle = false }, onCopied = showCopied)
    }
    val copyLinkLabel = stringResource(R.string.thread_detail_more_copy_link)
    val linkCopiedSnackbarMessage = stringResource(R.string.thread_detail_snackbar_link_copied)
    val noBrowserSnackbarMessage = stringResource(R.string.routing_error_no_browser)
    val linkDispatcher = LocalPostLinkDispatcher.current
    val externalLinkOpener = (linkDispatcher as? DefaultPostLinkDispatcher)?.externalLinkOpener
    val openReferencedFloor: (String, String?) -> Unit = { pid, tid ->
        val current = latestUiState
        val targetTid = tid?.trim()
        if (targetTid.isNullOrEmpty() || targetTid == current.tid) {
            viewModel.jumpToFloor(pid, targetTid)
        } else {
            // 跨帖引用沿用站内链接导航，不能让本帖的分页和已读位置被目标帖子覆盖。
            val url = buildSafePostUrl(current.forumServer, targetTid, pid)
            if (url == null || linkDispatcher?.dispatch(url) != true) {
                coroutineScope.launch {
                    snackbarController.show(resources.getString(R.string.thread_detail_floor_unavailable), PaneSnackbarTarget.DetailPane)
                }
            }
        }
    }
    val shareChooserTitle = stringResource(R.string.thread_detail_more_share)
    val shareTopicPrefix = stringResource(R.string.thread_detail_share_topic_prefix)
    val shareReplyPrefix = stringResource(R.string.thread_detail_share_reply_prefix)
    val bottomInset = contentPadding.calculateBottomPadding()
    val buttons = readingTypographyController?.floatingStyle ?: ReaderButtons()
    val toolbarExtent = buttons.toolbarExtent
    val fixedBottomClearance = bottomInset + toolbarExtent + ThreadBottomToolbarContentGap
    val effectiveListBottomClearance = if (isQuickReplyOpen && shouldLiftListForQuickReply) {
        maxOf(fixedBottomClearance, quickReplyOccupiedBottomDp)
    } else {
        fixedBottomClearance
    }

    val toolbarMounted = !effectiveSuppressBottomGlass && bodySlot == DetailBodySlot.CONTENT
    val floatingShadowElevation = HiTheme.glass.floatingShadowElevation
    SideEffect {
        toolbarScrollController.syncMaxOffset(
            if (toolbarMounted && !eInkMode) with(density) { (toolbarExtent + bottomInset + floatingShadowElevation).roundToPx().toFloat() } else 0f,
        )
    }
    LaunchedEffect(toolbarScrollController, toolbarForceVisibleState, eInkMode) {
        if (eInkMode) return@LaunchedEffect
        snapshotFlow { toolbarForceVisibleState.value }.distinctUntilChanged().collect { if (it) toolbarScrollController.show() }
    }
    LaunchedEffect(toolbarScrollController, args.tid, args.navSeq, uiState.filter, uiState.resetEpoch, toolbarMounted) {
        if (toolbarMounted) toolbarScrollController.show()
    }
    SideEffect {
        topBarScrollController.syncMaxOffset(
            if (autoHideTopBar && bodySlot == DetailBodySlot.CONTENT) with(density) { ThreadDetailTopBarHeight.toPx() } else 0f,
        )
    }
    LaunchedEffect(topBarScrollController, topBarForceVisibleState, autoHideTopBar) {
        if (!autoHideTopBar) {
            topBarScrollController.show()
            return@LaunchedEffect
        }
        snapshotFlow { topBarForceVisibleState.value }.distinctUntilChanged().collect { if (it) topBarScrollController.show() }
    }
    LaunchedEffect(topBarScrollController, chromeSpec.showBack, args.tid, args.navSeq, uiState.filter, uiState.resetEpoch) {
        topBarScrollController.show()
    }
    val latestDensity by rememberUpdatedState(density)
    val latestBottomInset by rememberUpdatedState(bottomInset)
    DisposableEffect(onToolbarClearanceProviderChanged, args.tid, toolbarScrollController, toolbarExtent) {
        onToolbarClearanceProviderChanged?.invoke(args.tid) {
            if (quickReplyOccupiedBottomDp > 0.dp) {
                // 提示层另计系统底边，回复区上报值已包含键盘和系统底边。
                (quickReplyOccupiedBottomDp - latestBottomInset).coerceAtLeast(0.dp)
            } else {
                toolbarScrollController.visibleToolbarClearanceDp(latestDensity, toolbarExtent)
            }
        }
        onDispose { onToolbarClearanceProviderChanged?.invoke(args.tid, null) }
    }

    LaunchedEffect(bodySlot, effectiveSuppressBottomGlass) {
        if (bodySlot != DetailBodySlot.CONTENT || effectiveSuppressBottomGlass || uiState.lastPage <= 1) isJumpBarExpanded = false
        if (bodySlot != DetailBodySlot.CONTENT) inlineVideoController.stopAll()
    }

    val floatingConfig = LocalFloatingRefreshConfig.current
    // 最近回复分界会随首次翻屏一起收起，保留同一接读标记，避免第一屏漏画。
    val highlightingFloor = uiState.highlightedFloor?.let { !it.isNewReplyBoundary } == true
    val readingGuide = rememberInkReadingGuide(
        listState,
        enabled = eInkMode && floatingConfig.eInkReadingGuide && bodySlot == DetailBodySlot.CONTENT &&
            uiState.pendingScroll == null && !highlightingFloor,
        tid = args.tid,
        epoch = uiState.resetEpoch,
    )
    val latestInstantPaging by rememberUpdatedState(reducedMotion)
    fun pageByScreen(down: Boolean, instant: Boolean = latestInstantPaging) {
        anchorController.clearLandingAnchor()
        readingGuide?.clear()
        val state = latestUiState
        when {
            down && !listState.canScrollForward && state.hasNextPage -> viewModel.loadNextPage()
            !down && !listState.canScrollBackward && state.hasPreviousPage -> viewModel.loadPreviousPage()
            else -> coroutineScope.launch {
                val moved = listState.pageByViewport(down = down, instant = instant)
                if (moved != 0f) state.highlightedFloor?.takeIf { it.isNewReplyBoundary }?.let {
                    viewModel.onHighlightFinished(it.tokenId)
                }
                readingGuide?.show(listState.layoutInfo, moved)
            }
        }
    }
    val swipePagingActive = floatingConfig.isSwipePagingActive(eInkMode) &&
        bodySlot == DetailBodySlot.CONTENT &&
        !hasInlineOverlay &&
        !inlineVideoController.hasActiveVideo
    val currentTid = uiState.tid.ifBlank { args.tid }
    val later = LocalReadLater.current
    val savedThreads by ReadLaterStore.entries.collectAsStateWithLifecycle()
    val saved = savedThreads.any { it.tid == currentTid }
    val autoRemoveReadLater by ReadLaterStore.autoRemoveOnOpen.collectAsStateWithLifecycle()
    var dismissedReadLaterTailKey by rememberSaveable(currentTid) { mutableStateOf<String?>(null) }
    val readLaterTailKey = "${currentTid}:${uiState.lastPage}:${uiState.floors.lastOrNull()?.postId.orEmpty()}"
    // 播放时保留优先级并交还系统，避免同窗口的列表接管音量键。
    BindVolumeKeyPaging(
        enabled = floatingConfig.volumeKeyPagingEnabled &&
            bodySlot == DetailBodySlot.CONTENT &&
            !hasInlineOverlay,
        priority = VOLUME_PAGING_PRIORITY_DETAIL,
    ) { down ->
        if (inlineVideoController.hasActiveVideo) return@BindVolumeKeyPaging false
        pageByScreen(down)
        true
    }

    LaunchedEffect(uiState.pendingScroll?.id, uiState.isLoading, uiState.floors.size, reducedMotion) {
        if (uiState.pendingScroll?.smooth == true && !uiState.isLoading && uiState.floors.isNotEmpty()) {
            anchorController.smoothScrollPendingTarget(uiState, resolvedTitle, listState, reducedMotion, viewModel::consumePendingScroll, latestShowThreadTip)
        }
    }

    LaunchedEffect(activeReplyTarget, quickReplyOccupiedBottomDp, shouldLiftListForQuickReply, topClearance, reducedMotion) {
        val target = activeReplyTarget
        if (target != null && shouldLiftListForQuickReply && quickReplyOccupiedBottomDp > 0.dp) {
            anchorController.keepFloorVisibleAboveSheet(
                targetPostId = target.targetPid,
                occupiedBottomPx = with(density) { quickReplyOccupiedBottomDp.toPx() },
                topClearancePx = with(density) { topClearance.toPx() },
                listState = listState,
                reducedMotion = reducedMotion,
            )
        }
    }

    val fullEditorReplyResults = LocalFullEditorReplyResults.current
    val resolvedComposeSlots = rememberResolvedComposeSlots(onExpandToFullEditor, emojiPanelSlot)
    val latestOnBack by rememberUpdatedState(onBack)
    val latestOnThreadDeleted by rememberUpdatedState(onThreadDeleted)
    val latestFullScreenState by rememberUpdatedState(chromeSpec.fullScreenState)
    LaunchedEffect(fullEditorReplyResults, args.tid) {
        fullEditorReplyResults?.collect { submitted ->
            if (submitted.tid == latestUiState.tid || submitted.tid == args.tid) {
                if (!submitted.editedPid.isNullOrBlank()) {
                    viewModel.onPostEdited(submitted.editedPid, submitted.editedPage, submitted.redirectedPage)
                } else {
                    val snap = latestUiState
                    viewModel.jumpToNewReply(
                        targetPid = submitted.targetPid,
                        targetPage = submitted.targetPage,
                        authorUid = submitted.replyAuthorUid,
                        atTail = isNearLastPageTail(snap, latestResolvedTitle, listState, latestShowThreadTip),
                    )
                }
            }
        }
    }
    LaunchedEffect(uiState.tid, uiState.isThreadDeleted) {
        if (uiState.isThreadDeleted && uiState.tid.isNotBlank()) {
            val customHandler = latestOnThreadDeleted
            if (customHandler != null) {
                customHandler()
            } else {
                (fullEditorReplyResults as? FullEditorHostChannel)?.notifyThreadDeleted()
                if (latestFullScreenState?.isFullScreen == true) latestFullScreenState?.onToggle()
                latestOnBack()
            }
        }
    }

    val openQuickReplyOrCallback: (QuickReplyTarget, ReplyRequest) -> Unit = { target, legacyRequest ->
        if (onOpenReply != null) {
            onOpenReply(legacyRequest)
        } else {
            isJumpBarExpanded = false
            activeReplyTarget = target
        }
    }
    val openReplyForFloor: (PostFloor) -> Unit = { floor ->
        val snap = latestUiState
        openQuickReplyOrCallback(
            QuickReplyTarget(
                tid = snap.tid.ifBlank { args.tid },
                fid = snap.fid.takeIf { it > 0 } ?: args.fid,
                mode = QuickReplyMode.ReplyPost,
                targetPid = floor.postId,
                targetAuthor = floor.author,
                targetExcerpt = extractFloorPlainText(floor).take(120),
                targetFloor = floor.floor,
                threadAuthor = snap.threadAuthorName ?: args.author,
            ),
            ReplyRequest(tid = snap.tid, quotePid = null, quoteAuthor = floor.author, quoteFloor = floor.floor),
        )
    }
    Surface(modifier = modifier.fillMaxSize(), color = cs.background, contentColor = cs.onBackground) {
        var paneHeight by remember { mutableIntStateOf(0) }
        Box(modifier = Modifier.fillMaxSize().onSizeChanged { paneHeight = it.height }) {
            // 仅追更时读取宿主尺寸。首个数据帧可能早于 LazyColumn 的第一次测量。
            val readingHeight = if (uiState.landingPid == null) 0 else with(density) {
                val height = paneHeight.takeIf { it > 0 } ?: LocalWindowInfo.current.containerSize.height
                (height - topClearance.roundToPx() - effectiveListBottomClearance.roundToPx()).coerceAtLeast(0)
            }
            var replySpacing by remember(listState, currentTid) { mutableStateOf<ReplySpacing?>(null) }
            val boundary = uiState.highlightedFloor?.takeIf { it.isNewReplyBoundary }
            val replyStart = uiState.landingPid ?: boundary?.postId ?: replySpacing?.postId
            // 只在分界收起后等楼层离屏再撤掉占位，避免正文突然跳动。
            LaunchedEffect(replySpacing, boundary, uiState.landingPid, uiState.pendingScroll?.id) {
                val spacing = replySpacing ?: return@LaunchedEffect
                if (uiState.landingPid != null || uiState.pendingScroll != null) {
                    replySpacing = null
                } else if (boundary == null) {
                    snapshotFlow {
                        listState.layoutInfo.visibleItemsInfo.none { it.key == "$FLOOR_KEY_PREFIX${spacing.postId}" }
                    }.first { it }
                    replySpacing = null
                }
            }
            // 首次落位预留半屏，测得真实的末楼、待读卡和页脚后只留下不足的部分。
            val replyTail = if (uiState.landingPid != null) with(density) { (readingHeight / 2).toDp() }
                else replySpacing?.tail ?: 0.dp
            // 严格兄弟节点 1：正文内容区（仅 LazyColumn 挂载 detailGlassState，底部固定预留工具条高度不随展开/IME 跳动）
            HiAnimatedContent(
                targetState = bodySlot,
                modifier = Modifier.fillMaxSize(),
                transitionSpec = {
                    if (initialState == DetailBodySlot.PENDING) {
                        (EnterTransition.None togetherWith ExitTransition.None).using(null)
                    } else {
                        (hiFadeIn() togetherWith hiFadeOut()).using(null)
                    }
                },
                contentAlignment = Alignment.TopCenter,
                label = "ThreadDetailBodySlot",
            ) { slot ->
                when (slot) {
                    DetailBodySlot.CHALLENGE -> Box(Modifier.fillMaxSize().padding(top = topClearance), Alignment.Center) {
                        ChallengeStatusView(uiState.challengeState, viewModel::retry, failure = uiState.challengeFailure, errorDetails = uiState.error?.details)
                    }
                    DetailBodySlot.PENDING -> Box(Modifier.fillMaxSize())
                    DetailBodySlot.SKELETON -> ThreadDetailSkeleton(topClearance)
                    DetailBodySlot.ERROR -> Box(Modifier.fillMaxSize().padding(top = topClearance), Alignment.Center) {
                        uiState.error?.let { err ->
                            HiErrorState(stringResource(err.messageRes), details = err.displayDetails, action = err.toStateAction(viewModel::retry, onOpenLogin))
                        }
                    }
                    DetailBodySlot.EMPTY -> Box(Modifier.fillMaxSize().padding(top = topClearance), Alignment.Center) {
                        val action = if (hasActiveFilter) {
                            HiStateAction(stringResource(R.string.thread_detail_action_view_all), viewModel::clearFilter)
                        } else {
                            HiStateAction(stringResource(R.string.common_action_refresh)) { viewModel.retry() }
                        }
                        HiEmptyState(
                            message = stringResource(R.string.common_empty_floors),
                            action = action,
                            icon = if (hasActiveFilter) Icons.Outlined.Search else Icons.AutoMirrored.Outlined.List,
                        )
                    }
                    DetailBodySlot.CONTENT -> {
                        SideEffect { anchorController.syncBeforeMeasure(uiState, resolvedTitle, listState, viewModel::consumePendingScroll, showThreadTip, readingHeight) }
                        val threadImageGallery = remember(uiState.floors) { extractThreadGalleryItems(uiState.floors) }
                        val imageRequests = rememberThreadImageRequests(args.tid, listState, uiState.floors, threadImageGallery)
                        val jumpToImageFloor = remember(viewModel) { viewModel::jumpToFloorNumber }
                        val highlightKeywords = remember(args.highlightQuery, search.query) {
                            if (search.query.isNotEmpty()) listOf(search.query) else parseSearchHighlightKeywords(args.highlightQuery)
                        }
                        CompositionLocalProvider(
                            LocalAboveViewportHeightCompensationAuthority provides scrollCompensationAuthority,
                            LocalThreadImageGallery provides threadImageGallery,
                            LocalThreadImageRequests provides imageRequests,
                            LocalImageFloorJump provides jumpToImageFloor,
                            LocalReplyPreviewLoader provides viewModel::loadReplyPreview,
                            LocalActiveInlineVideoController provides inlineVideoController,
                            LocalSearchHighlightKeywords provides highlightKeywords,
                        ) {
                            val swipePagingModifier = Modifier.hiSwipePaging(
                                enabled = swipePagingActive,
                                listState = listState,
                                pagingConnection = pagingNestedScroll,
                                canScrollBackward = { listState.canScrollBackward || latestUiState.hasPreviousPage },
                                onPageUp = { pageByScreen(down = false, instant = true) },
                                onPageDown = { pageByScreen(down = true, instant = true) },
                                onPullRefresh = refreshCurrentPageAnchored,
                            )
                            LazyColumn(
                                state = listState,
                                userScrollEnabled = !swipePagingActive,
                                modifier = Modifier.fillMaxSize()
                                    .then(swipePagingModifier)
                                    .nestedScroll(toolbarScrollController.nestedScrollConnection)
                                    .nestedScroll(topBarScrollController.nestedScrollConnection)
                                    .nestedScroll(pagingNestedScroll).hiGlassSource(detailGlassState).background(cs.background)
                                    .then(readingGuide?.modifier ?: Modifier),
                                contentPadding = PaddingValues(top = topClearance, bottom = effectiveListBottomClearance),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                if (uiState.showPrependHeader) {
                                    item(key = KEY_PREPEND_HEADER) {
                                        val headState = if (uiState.isPrepending) HiFooterState.Loading else HiFooterState.Failed { viewModel.retryPrepend() }
                                        HiListFooter(headState, modifier = Modifier.widthIn(max = PostMaxContentWidth))
                                    }
                                } else if (hasTitleHeader(uiState, resolvedTitle)) {
                                    item(key = KEY_TITLE_HEADER) {
                                        val headerActions = if (topBarTitleVisibleState.value) {
                                            Modifier.clearAndSetSemantics {}
                                        } else {
                                            titleActions.semantics { heading() }
                                        }
                                        Text(
                                            text = resolvedTitle,
                                            style = HiTheme.typography.threadTitle,
                                            fontWeight = if (HiTheme.state.eInkBoldText) FontWeight.Bold else FontWeight.SemiBold,
                                            color = rememberThreadDetailTitleColor(args.titleColor, cs.background),
                                            modifier = Modifier
                                                .widthIn(max = PostMaxContentWidth)
                                                .fillMaxWidth()
                                                .padding(start = PostHorizontalPadding, end = PostHorizontalPadding, top = 4.dp, bottom = TitleBottomPadding)
                                                .then(headerActions),
                                        )
                                    }
                                    if (showThreadTip) {
                                        item(key = KEY_THREAD_TIP, contentType = "feature_tip") {
                                            FeatureTipBanner(
                                                text = stringResource(
                                                    if (ThreadTopBarAction.TYPOGRAPHY in pinnedTopBarActions) R.string.thread_detail_feature_tip
                                                    else R.string.thread_detail_feature_tip_more,
                                                ),
                                                onDismiss = { tipController.markSeen(FeatureTip.THREAD_DETAIL) },
                                                modifier = Modifier
                                                    .widthIn(max = PostMaxContentWidth)
                                                    .padding(start = PostHorizontalPadding, end = PostHorizontalPadding, bottom = 8.dp),
                                            )
                                        }
                                    }
                                }
                                items(
                                    items = uiState.floors,
                                    key = { "$FLOOR_KEY_PREFIX${it.postId}" },
                                    contentType = { "post_floor" },
                                ) { item ->
                                    val isOp = item.floor.floor == 1 ||
                                        (item.floor.uid == uiState.threadAuthorId && DiscuzUrlHelper.isValidId(item.floor.uid))
                                    val highlight = uiState.highlightedFloor?.takeIf { it.postId == item.postId }
                                    val floorPollSlot: (@Composable (net.jejer.hipda.parser.threaddetail.ThreadPoll) -> Unit)? =
                                        if (item.floor.floor == 1 && item.floor.poll != null) {
                                            { poll ->
                                                ThreadPollCard(
                                                    poll = poll,
                                                    isLoggedIn = uiState.isLoggedIn,
                                                    isSubmitting = uiState.isPollSubmitting,
                                                    error = uiState.pollError,
                                                    onSubmitVote = { ids -> viewModel.submitPollVote(poll, ids) },
                                                    onOpenLogin = onOpenLogin,
                                                    onClearError = viewModel::clearPollError,
                                                )
                                            }
                                        } else {
                                            null
                                        }
                                    PostFloorCard(
                                        item = item,
                                        isOp = isOp,
                                        listState = listState,
                                        onOpenImageViewer = onOpenImageViewer,
                                        onAuthorClick = onOpenUserProfile,
                                        modifier = floorPositionedModifier,
                                        onJumpToFloor = openReferencedFloor,
                                        onReplyClick = openReplyForFloor,
                                        onOpenMenu = onOpenFloorMenu,
                                        isAuthorOnly = isAuthorOnly,
                                        onToggleAuthorOnly = onToggleAuthorOnly.takeIf { showAuthorOnlyAction },
                                        highlight = highlight,
                                        reserveReplyBoundary = item.postId == replyStart,
                                        onHighlightFinished = viewModel::onHighlightFinished,
                                        pollSlot = floorPollSlot,
                                        blacklistDisplayMode = uiState.blacklistDisplayMode,
                                        isNewReply = item.postId in uiState.newReplyPostIds,
                                    )
                                    val themeState = HiTheme.state
                                    if (item.floor.floor == 1 && canChooseOrder) {
                                        ReadingOrderBar(
                                            uiState, Modifier.widthIn(max = PostMaxContentWidth).fillMaxWidth(),
                                            selectOrder, viewModel::openNewReplies,
                                        )
                                    } else ReadingDivider(
                                        modifier = Modifier.widthIn(max = PostMaxContentWidth).fillMaxWidth()
                                            .padding(horizontal = if (themeState.isNgClassic) 0.dp else PostHorizontalPadding),
                                    )
                                }
                                val tailFooter = when {
                                    uiState.isAppending -> HiFooterState.Loading
                                    uiState.appendError != null -> HiFooterState.Failed { viewModel.retryAppend() }
                                    else -> null
                                }
                                if (tailFooter != null) {
                                    item(key = KEY_APPEND_FOOTER, contentType = "footer") { HiListFooter(tailFooter, modifier = Modifier.widthIn(max = PostMaxContentWidth)) }
                                } else if (uiState.latestFirst && uiState.firstLoadedPage == 1) {
                                    // 倒序没有检查回复行，保留零高度的列表末端定位点。
                                    item(key = KEY_APPEND_FOOTER, contentType = "footer") { Spacer(Modifier.height(0.dp)) }
                                } else if (!uiState.latestFirst && uiState.lastLoadedPage == uiState.lastPage && !uiState.isLoading &&
                                    !uiState.showPrependHeader && uiState.error == null && uiState.floors.isNotEmpty()
                                ) {
                                    item(key = KEY_APPEND_FOOTER, contentType = "footer") {
                                        Column(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                        ) {
                                            if (saved && !autoRemoveReadLater && later != null &&
                                                uiState.filter is ThreadDetailFilterUi.All &&
                                                dismissedReadLaterTailKey != readLaterTailKey
                                            ) {
                                                ReadLaterFinishPromptCard(
                                                    onRemove = {
                                                        dismissedReadLaterTailKey = readLaterTailKey
                                                        later.remove(currentTid, region = PaneSnackbarTarget.DetailPane)
                                                    },
                                                    onKeep = {
                                                        dismissedReadLaterTailKey = readLaterTailKey
                                                    },
                                                )
                                            }
                                            CheckRepliesFooter(uiState.replyCheck, viewModel::checkNewReplies)
                                        if (replyTail > 0.dp) Spacer(Modifier.height(replyTail))
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            val isAtTop by remember(listState) {
                derivedStateOf {
                    val state = latestUiState
                    !isScrolledState.value && (!state.hasPreviousPage || (state.latestFirst && state.floors.firstOrNull()?.floor?.floor == 1))
                }
            }
            val isAtBottom by remember(listState) {
                derivedStateOf {
                    val s = latestUiState
                    !s.hasNextPage && !listState.canScrollForward
                }
            }
            var noticePending by remember(args.navSeq) { mutableStateOf(args.onNoticeDisplayed != null) }
            if (argsBound && (uiState.awaitingContent || noticePending) && uiState.pendingScroll == null && bodySlot == DetailBodySlot.CONTENT) {
                LaunchedEffect(currentTid, args.navSeq, uiState.resetEpoch, lifecycle) {
                    lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                        snapshotFlow {
                            val layout = listState.layoutInfo
                            val current = latestUiState
                            if (current.isLoading || current.pendingScroll != null) return@snapshotFlow null
                            val landing = current.landingPid
                            if (landing != null && current.floors.none { it.postId == landing && !it.isAuthorBlocked }) {
                                return@snapshotFlow null
                            }
                            var topVisible = false
                            val visible = layout.visibleItemsInfo.mapNotNull { item ->
                                val key = item.key as? String
                                if (key == null || !key.startsWith(FLOOR_KEY_PREFIX) || !item.inReadingArea(layout)) return@mapNotNull null
                                val pid = key.removePrefix(FLOOR_KEY_PREFIX)
                                if (pid == landing) topVisible = item.offset >= -topBarCollapseOffsetPx()
                                pid
                            }.toSet()
                            visible to topVisible
                        }.collect { result ->
                            if (result == null) return@collect
                            val landing = latestUiState.landingPid
                            if (landing != null && landing in result.first && replySpacing == null) {
                                val layout = listState.layoutInfo
                                val footer = layout.visibleItemsInfo.lastOrNull { it.key == KEY_APPEND_FOOTER }
                                val missing = if (footer == null) 0 else {
                                    val height = layout.viewportEndOffset - layout.afterContentPadding
                                    (height - footer.offset - footer.size + height / 2).coerceIn(0, height / 2)
                                }
                                replySpacing = ReplySpacing(landing, with(density) { missing.toDp() })
                            }
                            viewModel.confirmVisible(currentTid, uiState.resetEpoch, result.first, result.second)
                            if (noticePending && !latestUiState.isLoading && latestUiState.pendingScroll == null &&
                                latestUiState.floors.any { floor ->
                                    !floor.isAuthorBlocked && floor.postId in result.first &&
                                        (args.targetPid == null || args.targetPid == floor.postId)
                                }
                            ) {
                                args.onNoticeDisplayed?.invoke()
                                noticePending = false
                            }
                        }
                    }
                }
            }
            val resolvedFid = uiState.fid.takeIf { it > 0 } ?: args.fid
            val resolvedForumName = uiState.forumName?.takeIf { it.isNotBlank() }
                ?: args.forumName?.takeIf { it.isNotBlank() && (args.fid <= 0 || args.fid == resolvedFid) }
                ?: resolvedFid.takeIf { it > 0 }?.let { ForumMetadataRegistry.resolve(it).fullName }
            val entry = ReadLaterEntry(currentTid, resolvedTitle, resolvedFid, resolvedForumName, uiState.threadAuthorName ?: args.author)

            val latestVisiblePage by rememberUpdatedState(visiblePage)
            val readingActions = buildList<Pair<String, () -> Unit>> {
                if (uiState.latestFirst) {
                    add(stringResource(R.string.reading_order_default) to { selectOrder(ReadingOrder.Default) })
                } else if (canChooseOrder) {
                    add(stringResource(uiState.latestOrderLabel) to { selectOrder(ReadingOrder.Latest) })
                }
                if (uiState.canOpenNewReplies) add(stringResource(R.string.reading_new_count, uiState.replyDelta) to viewModel::openNewReplies)
                if (uiState.canReturn) add(stringResource(R.string.reading_previous) to viewModel::returnToPreviousReading)
            }
            val topBarMenu = remember(
                readingActions,
                isAuthorOnly,
                hasFloors,
                showAuthorOnlyAction,
                uiState.isFavorited,
                uiState.isAttention,
                uiState.isLoading, uiState.modeLoading,
                later, entry, saved, search,
                readingTypographyController,
                currentTid,
                resolvedTitle,
                resolvedFid,
                resolvedForumName,
                args.author,
                viewModel,
                listState,
                context,
                snackbarController,
                coroutineScope,
                externalLinkOpener,
            ) {
                ThreadDetailTopBarMenu(
                    readingActions = readingActions,
                    isAuthorOnly = isAuthorOnly,
                    showAuthorOnlyAction = showAuthorOnlyAction,
                    isFavorited = uiState.isFavorited,
                    isAttention = uiState.isAttention,
                    inReadLater = saved,
                    isRefreshing = uiState.isLoading && !uiState.modeLoading,
                    refreshEnabled = !uiState.isLoading,
                    onToggleAuthorOnly = onToggleAuthorOnly,
                    onToggleFavorite = viewModel::toggleFavorite,
                    onSaveAndExit = later?.takeIf { hasFloors || saved }?.let { actions ->
                        {
                            if (saved) {
                                actions.remove(currentTid, region = PaneSnackbarTarget.DetailPane)
                            } else if (actions.save(entry, failureTarget = PaneSnackbarTarget.DetailPane)) {
                                viewModel.flushReadingPosition()
                                latestOnBack()
                            }
                        }
                    },
                    onSearchThread = if (hasFloors) ({ search.open = true }) else null,
                    onExportThread = if (hasFloors) {
                        {
                            isJumpBarExpanded = false
                            showExportSheet = true
                        }
                    } else {
                        null
                    },
                    onRefresh = refreshCurrentPageAnchored,
                    onToggleAttention = viewModel::toggleAttention,
                    onCopyLink = {
                        val snap = latestUiState
                        val url = buildSafeThreadUrl(snap.forumServer, snap.tid, latestVisiblePage)
                        if (copyThreadLinkPlainText(context, copyLinkLabel, url)) {
                            coroutineScope.launch { snackbarController.show(linkCopiedSnackbarMessage, target = PaneSnackbarTarget.DetailPane) }
                        }
                    },
                    onOpenInBrowser = {
                        val snap = latestUiState
                        val url = buildSafeThreadUrl(snap.forumServer, snap.tid, latestVisiblePage)
                        if (url != null && !openExternalHttpUrl(context, url, externalLinkOpener)) {
                            coroutineScope.launch { snackbarController.show(noBrowserSnackbarMessage, target = PaneSnackbarTarget.DetailPane) }
                        }
                    },
                    onShare = {
                        val snap = latestUiState
                        shareExternalHttpUrl(context, snap.title.ifBlank { args.title }, buildSafeThreadUrl(snap.forumServer, snap.tid, latestVisiblePage), shareChooserTitle)
                    },
                )
            }

            // 严格兄弟节点 2：透明液态玻璃顶栏（HiGlassMarker == 1，右上角收拢「更多」菜单）+ 过滤胶囊 + 刷新反馈胶囊
            Column(Modifier.align(Alignment.TopCenter).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                ThreadDetailTopBar(
                    title = resolvedTitle,
                    titleColor = args.titleColor,
                    chromeSpec = chromeSpec,
                    isScrolledState = isScrolledState,
                    glassState = detailGlassState,
                    onBack = onBack,
                    titleActions = titleActions,
                    titleVisible = { topBarTitleVisibleState.value },
                    onOpenTypography = readingTypographyController?.let {
                        {
                            tipController?.markSeen(FeatureTip.THREAD_DETAIL)
                            isJumpBarExpanded = false
                            showTypographySheet = true
                        }
                    },
                    moreMenu = topBarMenu,
                    pinnedActions = pinnedTopBarActions,
                    onTogglePinAction = viewModel::toggleThreadTopBarPinnedAction,
                    collapseOffsetPxProvider = topBarCollapseOffsetPx,
                    onMoreMenuExpandedChange = { isTopBarMoreMenuExpanded = it },
                )
                Box(Modifier.graphicsLayer { translationY = -topBarCollapseOffsetPx() }) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        FilterCapsuleBar(uiState.filter, viewModel::clearFilter)
                        ThreadRefreshFeedbackPill(
                            feedback = uiState.refreshFeedback,
                            onJumpToLatest = {
                                val firstNewPid = uiState.refreshFeedback?.firstNewReplyPostId
                                viewModel.dismissRefreshFeedback()
                                if (firstNewPid != null && !uiState.latestFirst) {
                                    viewModel.jumpToFloor(firstNewPid, uiState.tid)
                                } else {
                                    viewModel.jumpToLastPage()
                                }
                            },
                            onDismiss = viewModel::dismissRefreshFeedback,
                            modifier = Modifier.padding(top = 8.dp),
                        )
                    }
                }
            }

            // 严格兄弟节点 3：底部高透楼层导航胶囊 + 圆形快捷回复按钮（快速回复面板展开或 suppressBottomGlass == true 时整块卸载 HiGlassRegion）
            if (!effectiveSuppressBottomGlass && bodySlot == DetailBodySlot.CONTENT) {
                ThreadBottomToolbar(
                    buttons = buttons,
                    page = visiblePage,
                    latestFirst = uiState.latestFirst,
                    lastPage = uiState.lastPage,
                    glassState = detailGlassState,
                    suppressBottomGlass = effectiveSuppressBottomGlass,
                    isJumpBarExpanded = isJumpBarExpanded,
                    onExpandedChange = { isJumpBarExpanded = it },
                    onReplyClick = {
                        openQuickReplyOrCallback(
                            QuickReplyTarget(
                                tid = uiState.tid.ifBlank { args.tid },
                                fid = uiState.fid.takeIf { it > 0 } ?: args.fid,
                                mode = QuickReplyMode.ReplyThread,
                                threadAuthor = uiState.threadAuthorName ?: args.author,
                            ),
                            ReplyRequest(tid = uiState.tid),
                        )
                    },
                    onJumpToPage = viewModel::jumpToPage,
                    bottomInset = bottomInset,
                    pageLoading = uiState.lastPage > 1 && (uiState.isLoading || uiState.isAppending || uiState.isPrepending),
                    isAtTop = isAtTop,
                    isAtBottom = isAtBottom,
                    onJumpToFirstFloor = viewModel::jumpToFirstFloor,
                    onJumpToLatestReply = viewModel::jumpToLastPage,
                    onJumpToReadingEnd = viewModel::jumpToReadingEnd,
                    scrollController = if (eInkMode) null else toolbarScrollController,
                )
            }

            val autoHideRefresh = floatingConfig.enabled && !floatingConfig.pagingEnabled && !eInkMode
            val refreshVisible by remember(toolbarScrollController) {
                derivedStateOf { toolbarScrollController.hiddenFraction < 0.5f }
            }
            HiFloatingRefreshButton(
                buttons = buttons,
                bottomInset = fixedBottomClearance,
                isRefreshing = uiState.isLoading && !uiState.modeLoading,
                refreshEnabled = !uiState.isLoading,
                onRefresh = refreshCurrentPageAnchored,
                visible = !autoHideRefresh || refreshVisible,
                suppressForOverlay = bodySlot != DetailBodySlot.CONTENT || hasInlineOverlay,
                onPageUp = { pageByScreen(down = false) },
                onPageDown = { pageByScreen(down = true) },
                canPageUp = floatingConfig.pagingEnabled && (listState.canScrollBackward || uiState.hasPreviousPage),
                canPageDown = floatingConfig.pagingEnabled && (listState.canScrollForward || uiState.hasNextPage),
            )

            // 严格兄弟节点 4：楼号点按与正文长按共用的楼层菜单
            FloorContextMenuOverlay(
                floor = activeMenuFloor,
                isLoggedIn = uiState.isLoggedIn,
                currentUserUid = uiState.currentUserUid,
                onQuoteReply = { floor ->
                    openQuickReplyOrCallback(
                        QuickReplyTarget(
                            tid = uiState.tid.ifBlank { args.tid },
                            fid = uiState.fid.takeIf { it > 0 } ?: args.fid,
                            mode = QuickReplyMode.QuotePost,
                            targetPid = floor.postId,
                            targetAuthor = floor.author,
                            targetExcerpt = extractFloorPlainText(floor).take(120),
                            targetFloor = floor.floor,
                            threadAuthor = uiState.threadAuthorName ?: args.author,
                        ),
                        ReplyRequest(tid = uiState.tid, quotePid = floor.postId, quoteAuthor = floor.author, quoteFloor = floor.floor),
                    )
                },
                onReply = openReplyForFloor,
                onViewWarning = onOpenFloorWarning,
                onFilterByUser = if (!canChooseOrder || isAuthorOnly) null else { floor ->
                    val itemInfo = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.key == "$FLOOR_KEY_PREFIX${floor.postId}" }
                    val anchorOffset = itemInfo?.let { (-it.offset).coerceAtLeast(0) } ?: 0
                    viewModel.filterByUser(floor.uid, floor.author, anchorPostId = floor.postId, anchorScrollOffset = anchorOffset)
                },
                onCopy = { floor ->
                    if (copyFloorPlainTextToClipboard(context, copiedLabel, floor)) showCopied()
                },
                onSelectText = { floor -> activeSelectionFloor = floor },
                onShare = { floor ->
                    val floorHeader = resources.getString(R.string.thread_detail_floor_title, floor.floor, floor.author)
                    shareFloorPlainText(
                        context = context,
                        forumServer = latestUiState.forumServer,
                        tid = latestUiState.tid.ifBlank { args.tid },
                        threadTitle = latestUiState.title.ifBlank { args.title },
                        floor = floor,
                        topicPrefix = shareTopicPrefix,
                        replyPrefix = shareReplyPrefix,
                        floorHeader = floorHeader,
                        chooserTitle = shareChooserTitle,
                    )
                },
                onEdit = { floor ->
                    isJumpBarExpanded = false
                    resolvedComposeSlots.onExpandToFullEditor?.invoke(
                        FullEditorHandoff(
                            tid = latestUiState.tid.ifBlank { args.tid },
                            fid = latestUiState.fid.takeIf { it > 0 } ?: args.fid,
                            text = "",
                            selectionStart = 0,
                            selectionEnd = 0,
                            quoteAuthor = floor.author,
                            quoteFloor = floor.floor,
                            editPid = floor.postId,
                            editImageSources = floor.editImageSources(),
                            editPage = floor.page.takeIf { it > 0 } ?: latestUiState.page,
                            isFirstFloor = floor.floor == 1,
                        ),
                    )
                },
                onDelete = { floor ->
                    isJumpBarExpanded = false
                    viewModel.requestDeleteFloor(floor)
                },
                onOpenLogin = onOpenLogin,
                onDismiss = { activeMenuFloor = null },
            )

            // 严格兄弟节点 5（详情容器最顶层）：毛玻璃快速回复面板（复用 detailGlassState，与底部工具条互斥守 ≤ 3 玻璃预算）
            QuickReplyHost(
                target = activeReplyTarget,
                onClose = { activeReplyTarget = null },
                injectedViewModel = quickReplyViewModel,
                resolveFloorInfo = { pid ->
                    latestUiState.floors.firstOrNull { it.postId == pid }?.let { it.floor.floor to it.floor.author }
                },
            ) { resolvedQuickReplyVm ->
                QuickReplySheet(
                    viewModel = resolvedQuickReplyVm,
                    glassState = detailGlassState,
                    onDismissFinished = { activeReplyTarget = null },
                    onOpenLogin = onOpenLogin,
                    bottomInset = bottomInset,
                    onExpandToFullEditor = onExpandToFullEditor,
                    emojiPanelSlot = emojiPanelSlot,
                    onOccupiedBottomChanged = { occupied, shouldLift ->
                        quickReplyOccupiedBottomDp = occupied
                        shouldLiftListForQuickReply = shouldLift
                    },
                    maxSheetWidthDp = quickReplyMaxWidthDp,
                    sheetAlignment = quickReplyAlignment,
                )
            }

            // 严格兄弟节点 6/7/8：单楼文字选择、警告记录与删除确认弹窗（仅打开时挂载，纯色零玻璃，BackHandler 置顶于 LIFO 栈顶）
            FloorTextSelectionDialog(
                floor = activeSelectionFloor,
                onDismiss = { activeSelectionFloor = null },
            )
            FloorWarningDialog(
                floor = activeWarningFloor,
                onLoadWarning = viewModel::loadFloorWarning,
                onDismiss = { activeWarningFloor = null },
            )
            FloorDeleteConfirmDialog(
                state = uiState.deleteDialog,
                onConfirm = viewModel::confirmDeleteFloor,
                onDismiss = viewModel::dismissDeleteFloorDialog,
                onOpenLogin = {
                    viewModel.dismissDeleteFloorDialog()
                    onOpenLogin()
                },
            )
            if (showTypographySheet && readingTypographyController != null) {
                ReadingTypographySheet(
                    controller = readingTypographyController,
                    onDismiss = { showTypographySheet = false },
                )
            }
            ThreadSearchOverlay(search, viewModel, maxOf(bottomInset + 76.dp, fixedBottomClearance), hasInlineOverlay && !search.open)
            if (showExportSheet) {
                val loadedRawFloors = remember(uiState.floors, uiState.latestFirst) {
                    val displayed = uiState.floors.map { it.floor }
                    if (uiState.latestFirst) displayed.sortedBy { it.floor } else displayed
                }
                ThreadExportSheet(
                    tid = currentTid,
                    title = resolvedTitle,
                    forumServer = uiState.forumServer,
                    lastPage = uiState.lastPage,
                    loadedFloors = loadedRawFloors,
                    filtered = uiState.filter !is ThreadDetailFilterUi.All,
                    onSaved = {
                        coroutineScope.launch {
                            snackbarController.show(resources.getString(R.string.thread_export_saved), PaneSnackbarTarget.DetailPane)
                        }
                    },
                    fetchAllFloors = viewModel::fetchAllPagesForExport,
                    onDismiss = { showExportSheet = false },
                )
            }
        }
    }
}

private fun isNearLastPageTail(
    s: ThreadDetailUiState,
    resolvedTitle: String,
    listState: LazyListState,
    hasTipBanner: Boolean = false,
): Boolean {
    if (s.latestFirst || s.filter !is ThreadDetailFilterUi.All) return false
    if (s.floors.isEmpty() || s.lastLoadedPage < s.lastPage) return false
    if (!listState.canScrollForward) return true
    val header = leadingItemCount(s, resolvedTitle, hasTipBanner)
    val lastVisibleFloor = listState.layoutInfo.visibleItemsInfo
        .lastOrNull { (it.key as? String)?.startsWith(FLOOR_KEY_PREFIX) == true }
    val lastVisibleIdx = resolveFloorIndex(lastVisibleFloor, s.floors, header)
    return lastVisibleIdx >= (s.floors.lastIndex - 2).coerceAtLeast(0)
}

private fun resolveViewportAnchor(
    s: ThreadDetailUiState,
    resolvedTitle: String,
    listState: LazyListState,
    fallbackToFirst: Boolean,
    hasTipBanner: Boolean = false,
): ReadingPositionAnchor? {
    val header = leadingItemCount(s, resolvedTitle, hasTipBanner)
    val firstFloor = firstVisibleFloor(listState)
    val floorIdx = resolveFloorIndex(firstFloor, s.floors, header)
    val item = s.floors.getOrNull(floorIdx) ?: if (fallbackToFirst) s.floors.firstOrNull() else null
    return item?.let {
        ReadingPositionAnchor(
            page = it.floor.page.takeIf { p -> p > 0 } ?: s.page,
            postId = it.postId,
            scrollOffsetPx = firstFloor?.let { f -> (-f.offset).coerceAtLeast(0) } ?: 0,
            filter = s.filter,
        )
    }
}

@Composable
private fun ThreadDetailSkeleton(topPadding: Dp) {
    if (HiTheme.state.eInkMode) return HiEInkPageLoading(Modifier.padding(top = topPadding))
    val pulse = rememberSkeletonAlpha()
    val loading = stringResource(R.string.state_loading)
    Box(Modifier.fillMaxSize().padding(top = topPadding).semantics { contentDescription = loading }, Alignment.TopCenter) {
        Column(Modifier.widthIn(max = PostMaxContentWidth).fillMaxWidth().padding(horizontal = PostHorizontalPadding, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(22.dp)) {
            repeat(4) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        HiSkeletonBlock(36.dp, 36.dp, shape = HiShapeTokens.Full, alphaState = pulse)
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            HiSkeletonBlock(110.dp, 14.dp, alphaState = pulse)
                            HiSkeletonBlock(84.dp, 12.dp, alphaState = pulse)
                        }
                    }
                    HiSkeletonBlock(Dp.Unspecified, 16.dp, alphaState = pulse, modifier = Modifier.fillMaxWidth())
                    HiSkeletonBlock(Dp.Unspecified, 16.dp, alphaState = pulse, modifier = Modifier.fillMaxWidth(0.82f))
                    HiSkeletonBlock(Dp.Unspecified, 16.dp, alphaState = pulse, modifier = Modifier.fillMaxWidth(0.55f))
                }
            }
        }
    }
}

@Composable
private fun CheckRepliesFooter(state: ReplyCheckState, onCheck: () -> Unit) {
    val checking = state == ReplyCheckState.Checking
    Row(
        modifier = Modifier.widthIn(max = PostMaxContentWidth).fillMaxWidth()
            .clickable(enabled = state == ReplyCheckState.Idle, role = Role.Button, onClick = onCheck)
            .heightIn(min = 48.dp).padding(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (checking && !HiTheme.isReducedMotion) {
            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
        }
        Text(
            text = stringResource(if (checking) R.string.thread_detail_checking_replies else R.string.thread_detail_check_replies),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.run { if (state == ReplyCheckState.Idle) textAccentOn(background) else onSurfaceVariant },
        )
    }
}

@Composable
private fun ThreadRefreshFeedbackPill(
    feedback: ThreadRefreshFeedback?,
    onJumpToLatest: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val hasNew = feedback != null && (feedback.newRepliesCount > 0 || feedback.hasLaterPages)
    LaunchedEffect(feedback?.id) {
        if (feedback != null) {
            delay(if (hasNew) 3_500L else 1_800L)
            onDismiss()
        }
    }
    AnimatedVisibility(
        visible = feedback != null,
        modifier = modifier,
        enter = hiFadeIn(HiMotion.effectsDefault()) + hiSlideInVertically(HiMotion.spatialDefault()) { -it },
        exit = hiFadeOut(HiMotion.exit(HiMotion.effectsDefault())) + hiSlideOutVertically(HiMotion.exit(HiMotion.spatialDefault())) { -it },
        label = "ThreadRefreshFeedbackPill",
    ) {
        val current = feedback ?: return@AnimatedVisibility
        val cs = MaterialTheme.colorScheme
        val darkTheme = HiTheme.state.darkTheme
        val label = when {
            !current.countKnown -> stringResource(R.string.reading_refreshed)
            current.newRepliesCount > 0 -> stringResource(R.string.thread_detail_refresh_new_replies, current.newRepliesCount)
            current.hasLaterPages -> stringResource(R.string.thread_detail_refresh_has_later_pages)
            else -> stringResource(R.string.thread_detail_refresh_no_new_replies)
        }
        if (hasNew) {
            val eInkMode = HiTheme.state.eInkMode
            Surface(
                onClick = onJumpToLatest,
                shape = HiShapeTokens.Full,
                color = if (eInkMode) HiEInkTokens.PaperWhite else cs.surfaceContainerLowest,
                contentColor = if (eInkMode) HiEInkTokens.InkBlack else cs.onSurface,
                border = BorderStroke(
                    if (eInkMode) 1.dp else 0.75.dp,
                    if (eInkMode) HiEInkTokens.WireframeBorder else cs.primary.copy(alpha = if (darkTheme) 0.55f else 0.35f),
                ),
                shadowElevation = if (eInkMode) 0.dp else 3.dp,
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.size(7.dp).background(if (eInkMode) HiEInkTokens.InkBlack else cs.primary, HiShapeTokens.Full))
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 1,
                    )
                }
            }
        } else {
            val themeState = HiTheme.state
            val eInkMode = themeState.eInkMode
            val pillBg = when {
                eInkMode -> HiEInkTokens.PaperWhite
                darkTheme -> cs.surfaceContainerHigh.copy(alpha = if (themeState.pureBlack) 0.92f else 0.86f)
                else -> cs.surfaceContainerLowest.copy(alpha = 0.90f)
            }
            val pillBorder = BorderStroke(
                if (eInkMode) 1.dp else 0.75.dp,
                if (eInkMode) HiEInkTokens.WireframeBorder else hiFloatingBorderColor(cs, themeState),
            )
            Surface(
                shape = HiShapeTokens.Full,
                color = pillBg,
                contentColor = if (eInkMode) HiEInkTokens.InkBlack else cs.onSurfaceVariant,
                border = pillBorder,
                shadowElevation = if (eInkMode) 0.dp else 2.dp,
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelMedium,
                    maxLines = 1,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                )
            }
        }
    }
}

/** 按原楼明确的附件编号交接，不能靠图片顺序或 CDN 文件名猜测。 */
internal fun PostFloor.editImageSources(): Map<String, String> = buildMap {
    for (image in images) {
        val url = image.fullUrl
        val id = image.attachmentId ?: DiscuzUrlHelper.extractQueryParam(url, "aid")
            ?.takeIf { it.isNotEmpty() && it.all { ch -> ch in '0'..'9' } && url.substringBefore('?').endsWith("/attachment.php") }
            ?: continue
        put(id, image.thumbUrl ?: url)
    }
}
